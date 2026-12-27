package ai.prahari.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ai.prahari.admin.auth.AdminPrincipal;
import ai.prahari.budget.BudgetService;
import ai.prahari.tenancy.ApiKeyRepository;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.PolicyRepository;
import ai.prahari.tenancy.TenantBootstrap;

@RestController
@RequestMapping("/api/v1/keys")
public class KeysController {

    public record KeyView(UUID id, String name, String prefix, UUID policyId, String status, Instant lastUsedAt,
                          Instant createdAt, BigDecimal dailyLimitInr, BigDecimal monthlyLimitInr,
                          List<BudgetService.PeriodUsage> usage) {
    }

    public record CreateKey(@NotBlank @Size(max = 80) String name, @NotNull UUID policyId,
                            @DecimalMin("0") @DecimalMax(MAX_LIMIT) @Digits(integer = 10, fraction = 6) BigDecimal dailyLimitInr,
                            @DecimalMin("0") @DecimalMax(MAX_LIMIT) @Digits(integer = 10, fraction = 6) BigDecimal monthlyLimitInr) {
    }

    /** Ten crore rupees: far above any real budget, well inside NUMERIC(16,6). */
    static final String MAX_LIMIT = "1000000000";

    /** The only response that ever contains a key's plaintext. */
    public record CreatedKey(KeyView key, String plaintext) {
    }

    public record BudgetUpdate(
            @DecimalMin("0") @DecimalMax(MAX_LIMIT) @Digits(integer = 10, fraction = 6) BigDecimal dailyLimitInr,
            @DecimalMin("0") @DecimalMax(MAX_LIMIT) @Digits(integer = 10, fraction = 6) BigDecimal monthlyLimitInr) {
    }

    public record PolicyAssignment(@NotNull UUID policyId) {
    }

    private final ApiKeyService apiKeys;
    private final ApiKeyRepository keyRepository;
    private final PolicyRepository policies;
    private final BudgetService budgets;
    private final AuditService audit;
    private final TenantBootstrap bootstrap;

    public KeysController(ApiKeyService apiKeys, ApiKeyRepository keyRepository, PolicyRepository policies,
                          BudgetService budgets, AuditService audit, TenantBootstrap bootstrap) {
        this.apiKeys = apiKeys;
        this.keyRepository = keyRepository;
        this.policies = policies;
        this.budgets = budgets;
        this.audit = audit;
        this.bootstrap = bootstrap;
    }

    @GetMapping
    public List<KeyView> list(@AuthenticationPrincipal AdminPrincipal me) {
        return apiKeys.list(me.tenantId()).stream().map(r -> view(me.tenantId(), r)).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    @Transactional
    public CreatedKey create(@AuthenticationPrincipal AdminPrincipal me, @Valid @RequestBody CreateKey body) {
        requirePolicy(me, body.policyId());
        if (TenantBootstrap.isBuiltInKeyName(body.name())) {
            throw new AdminExceptionHandler.ConflictException("Prahari uses this name for its own key. Choose another name.");
        }
        var issued = apiKeys.issue(me.tenantId(), body.policyId(), body.name());
        if (body.dailyLimitInr() != null || body.monthlyLimitInr() != null) {
            budgets.setLimits(me.tenantId(), issued.id(), body.dailyLimitInr(), body.monthlyLimitInr());
        }
        audit.record(me, "key.created", "api_key", issued.id(), Map.of("name", body.name(), "prefix", issued.prefix()));
        return new CreatedKey(view(me.tenantId(), keyRepository.findById(me.tenantId(), issued.id()).orElseThrow()),
                issued.plaintext());
    }

    /** Issues a replacement key with the same name, policy and budget, then revokes the old one. */
    @PostMapping("/{id}/rotate")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    @Transactional
    public CreatedKey rotate(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id) {
        var old = keyRepository.findById(me.tenantId(), id)
                .orElseThrow(() -> new AdminExceptionHandler.NotFoundException("API key not found"));
        if (!"ACTIVE".equals(old.status())) {
            // Rotating a revoked key would quietly bring it back to life.
            throw new AdminExceptionHandler.ConflictException("Only active keys can be rotated.");
        }
        var limits = budgets.limits(id);
        var issued = apiKeys.issue(me.tenantId(), old.policyId(), old.name());
        budgets.setLimits(me.tenantId(), issued.id(), limits.dailyInr(), limits.monthlyInr());
        // The new key continues today's and this month's spend instead of starting from zero.
        budgets.carryOverUsage(me.tenantId(), id, issued.id());
        if (!apiKeys.revoke(me.tenantId(), id)) {
            throw new AdminExceptionHandler.ConflictException("The key was revoked while rotating it.");
        }
        audit.record(me, "key.rotated", "api_key", id, Map.of("newKeyId", issued.id().toString()));
        return new CreatedKey(view(me.tenantId(), keyRepository.findById(me.tenantId(), issued.id()).orElseThrow()),
                issued.plaintext());
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public KeyView revoke(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id) {
        requireNotBuiltInKey(id);
        if (!apiKeys.revoke(me.tenantId(), id)) {
            throw new AdminExceptionHandler.NotFoundException("Active API key not found");
        }
        audit.record(me, "key.revoked", "api_key", id, Map.of());
        return view(me.tenantId(), keyRepository.findById(me.tenantId(), id).orElseThrow());
    }

    @PutMapping("/{id}/budget")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public KeyView budget(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id,
                          @Valid @RequestBody BudgetUpdate body) {
        var key = keyRepository.findById(me.tenantId(), id)
                .orElseThrow(() -> new AdminExceptionHandler.NotFoundException("API key not found"));
        budgets.setLimits(me.tenantId(), id, body.dailyLimitInr(), body.monthlyLimitInr());
        Map<String, Object> details = new HashMap<>();
        details.put("dailyLimitInr", body.dailyLimitInr());
        details.put("monthlyLimitInr", body.monthlyLimitInr());
        audit.record(me, "key.budget_changed", "api_key", id, details);
        return view(me.tenantId(), key);
    }

    @PutMapping("/{id}/policy")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public KeyView assignPolicy(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id,
                                @Valid @RequestBody PolicyAssignment body) {
        requirePolicy(me, body.policyId());
        if (!keyRepository.updatePolicy(me.tenantId(), id, body.policyId())) {
            throw new AdminExceptionHandler.NotFoundException("API key not found");
        }
        apiKeys.invalidateAll();
        audit.record(me, "key.policy_changed", "api_key", id, Map.of("policyId", body.policyId().toString()));
        return view(me.tenantId(), keyRepository.findById(me.tenantId(), id).orElseThrow());
    }

    /**
     * The Playground, the live demo and the docs assistant stop without their key, so it can only be
     * rotated. Compared by ID: another key that only shares the name can still be revoked.
     */
    private void requireNotBuiltInKey(UUID id) {
        for (String name : List.of(TenantBootstrap.DEMO_KEY_NAME, TenantBootstrap.DOCS_KEY_NAME)) {
            if (bootstrap.builtInKeyId(name).filter(id::equals).isPresent()) {
                throw new AdminExceptionHandler.ConflictException(
                        "Prahari needs this key for its own features. Rotate it instead.");
            }
        }
    }

    private void requirePolicy(AdminPrincipal me, UUID policyId) {
        policies.findById(me.tenantId(), policyId)
                .orElseThrow(() -> new AdminExceptionHandler.BadRequestException("Unknown policy."));
    }

    private KeyView view(UUID tenantId, ApiKeyRepository.ApiKeyRow r) {
        var limits = budgets.limits(r.id());
        return new KeyView(r.id(), r.name(), r.prefix(), r.policyId(), r.status(), r.lastUsedAt(), r.createdAt(),
                limits.dailyInr(), limits.monthlyInr(), budgets.usage(tenantId, r.id()));
    }
}
