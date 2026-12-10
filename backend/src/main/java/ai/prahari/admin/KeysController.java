package ai.prahari.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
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

@RestController
@RequestMapping("/api/v1/keys")
public class KeysController {

    public record KeyView(UUID id, String name, String prefix, UUID policyId, String status, Instant lastUsedAt,
                          Instant createdAt, BigDecimal dailyLimitInr, BigDecimal monthlyLimitInr,
                          List<BudgetService.PeriodUsage> usage) {
    }

    public record CreateKey(@NotBlank @Size(max = 80) String name, @NotNull UUID policyId,
                            @DecimalMin("0") BigDecimal dailyLimitInr, @DecimalMin("0") BigDecimal monthlyLimitInr) {
    }

    /** The only response that ever contains a key's plaintext. */
    public record CreatedKey(KeyView key, String plaintext) {
    }

    public record BudgetUpdate(@DecimalMin("0") BigDecimal dailyLimitInr, @DecimalMin("0") BigDecimal monthlyLimitInr) {
    }

    public record PolicyAssignment(@NotNull UUID policyId) {
    }

    private final ApiKeyService apiKeys;
    private final ApiKeyRepository keyRepository;
    private final PolicyRepository policies;
    private final BudgetService budgets;
    private final AuditService audit;

    public KeysController(ApiKeyService apiKeys, ApiKeyRepository keyRepository, PolicyRepository policies,
                          BudgetService budgets, AuditService audit) {
        this.apiKeys = apiKeys;
        this.keyRepository = keyRepository;
        this.policies = policies;
        this.budgets = budgets;
        this.audit = audit;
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
        var limits = budgets.limits(id);
        var issued = apiKeys.issue(me.tenantId(), old.policyId(), old.name());
        budgets.setLimits(me.tenantId(), issued.id(), limits.dailyInr(), limits.monthlyInr());
        apiKeys.revoke(me.tenantId(), id);
        audit.record(me, "key.rotated", "api_key", id, Map.of("newKeyId", issued.id().toString()));
        return new CreatedKey(view(me.tenantId(), keyRepository.findById(me.tenantId(), issued.id()).orElseThrow()),
                issued.plaintext());
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public KeyView revoke(@AuthenticationPrincipal AdminPrincipal me, @PathVariable UUID id) {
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

    private void requirePolicy(AdminPrincipal me, UUID policyId) {
        policies.findById(me.tenantId(), policyId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown policy " + policyId));
    }

    private KeyView view(UUID tenantId, ApiKeyRepository.ApiKeyRow r) {
        var limits = budgets.limits(r.id());
        return new KeyView(r.id(), r.name(), r.prefix(), r.policyId(), r.status(), r.lastUsedAt(), r.createdAt(),
                limits.dailyInr(), limits.monthlyInr(), budgets.usage(tenantId, r.id()));
    }
}
