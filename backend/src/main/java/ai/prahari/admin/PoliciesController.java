package ai.prahari.admin;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ai.prahari.admin.auth.AdminPrincipal;
import ai.prahari.cache.ResponseCache;
import ai.prahari.guard.OutputRules;
import ai.prahari.pii.NameFinder;
import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.Policy;
import ai.prahari.tenancy.PolicyRepository;

@RestController
@RequestMapping("/api/v1")
public class PoliciesController {

    public record PolicyInput(
            @NotBlank @Size(max = 60) String name,
            @NotNull Policy.PiiMode piiMode,
            @NotNull Set<PiiType> piiTypes,
            boolean cacheEnabled,
            boolean semanticCacheEnabled,
            @DecimalMin("0.5") @DecimalMax("1.0") double similarityThreshold,
            @Min(60) @Max(2_592_000) int cacheTtlSeconds,
            @NotNull @Size(max = 50) Set<@NotBlank @Size(max = 100) String> allowedModels,
            @Min(1) @Max(100_000) int rpmLimit,
            @Min(100) @Max(100_000_000) int tpmLimit,
            boolean storeContent,
            @Size(max = 100) List<@NotBlank @Size(min = 2, max = 64) String> customTerms,
            @Valid OutputRulesInput outputRules) {

        Policy toPolicy(UUID id, UUID tenantId) {
            return new Policy(id, tenantId, name, piiMode, piiTypes, cacheEnabled, semanticCacheEnabled,
                    similarityThreshold, cacheTtlSeconds, allowedModels, rpmLimit, tpmLimit, storeContent,
                    cleaned(customTerms),
                    outputRules == null ? OutputRules.NONE
                            : new OutputRules(cleaned(outputRules.bannedTerms()), outputRules.action(), outputRules.replacement()));
        }

        private static List<String> cleaned(List<String> terms) {
            return terms == null ? List.of() : terms.stream().map(String::strip).distinct().toList();
        }
    }

    /** Phrases the model may not say, and MASK or REPLACE when it does. Absent means no output guard. */
    public record OutputRulesInput(
            @Size(max = 50) List<@NotBlank @Size(min = 2, max = 80) String> bannedTerms,
            OutputRules.Action action,
            @Size(max = 500) String replacement) {
    }

    /** What the dashboard needs to offer {@link PiiType#PERSON}: the name model's status. */
    public record PiiStatus(NameFinder.Status names) {
    }

    private final PolicyRepository policies;
    private final ApiKeyService apiKeys;
    private final ResponseCache cache;
    private final AuditService audit;
    private final NameFinder names;

    public PoliciesController(PolicyRepository policies, ApiKeyService apiKeys, ResponseCache cache, AuditService audit,
                              NameFinder names) {
        this.policies = policies;
        this.apiKeys = apiKeys;
        this.cache = cache;
        this.audit = audit;
        this.names = names;
    }

    @GetMapping("/pii/status")
    public PiiStatus piiStatus() {
        return new PiiStatus(names.status());
    }

    @GetMapping("/policies")
    public List<Policy> list(@AuthenticationPrincipal AdminPrincipal me) {
        return policies.findAll(me.tenantId());
    }

    @PostMapping("/policies")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Policy create(@AuthenticationPrincipal AdminPrincipal me, @Valid @RequestBody PolicyInput body) {
        requireNamesIfAsked(body);
        Policy created = policies.insert(body.toPolicy(null, me.tenantId()));
        audit.record(me, "policy.created", "policy", created.id(), Map.of("name", body.name()));
        return created;
    }

    @PutMapping("/policies/{id}")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Policy update(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id,
                         @Valid @RequestBody PolicyInput body) {
        requireNamesIfAsked(body);
        if (!policies.update(body.toPolicy(id, me.tenantId()))) {
            throw new AdminExceptionHandler.NotFoundException("Policy not found");
        }
        apiKeys.invalidateAll(); // keys pick up the change immediately
        audit.record(me, "policy.updated", "policy", id, Map.of("name", body.name(), "piiMode", body.piiMode().name(),
                "outputBannedTerms", body.outputRules() == null || body.outputRules().bannedTerms() == null ? 0
                        : body.outputRules().bannedTerms().size()));
        return policies.findById(me.tenantId(), id).orElseThrow();
    }

    /**
     * Refuses {@link PiiType#PERSON} on a server where name detection is off or broken: such a
     * policy would reject every request with a 503. While the model is still loading it is allowed.
     */
    private void requireNamesIfAsked(PolicyInput body) {
        NameFinder.Status status = names.status();
        if (body.piiTypes().contains(PiiType.PERSON)
                && (status == NameFinder.Status.OFF || status == NameFinder.Status.FAILED)) {
            throw new AdminExceptionHandler.BadRequestException(status == NameFinder.Status.OFF
                    ? "Name detection is off on this server. Set PRAHARI_PII_NAMES_ENABLED=true to use PERSON."
                    : "The name model failed to load on this server. Check the server log, then restart.");
        }
    }

    @DeleteMapping("/cache")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Map<String, Integer> purgeCache(@AuthenticationPrincipal AdminPrincipal me,
                                           @RequestParam(required = false) UUID keyId) {
        int purged = cache.purge(me.tenantId(), keyId);
        audit.record(me, "cache.purged", "cache", keyId, Map.of("entries", purged));
        return Map.of("purged", purged);
    }

    @GetMapping("/audit-events")
    public List<AuditService.AuditEvent> auditEvents(@AuthenticationPrincipal AdminPrincipal me) {
        return audit.recent(me.tenantId(), 100);
    }
}
