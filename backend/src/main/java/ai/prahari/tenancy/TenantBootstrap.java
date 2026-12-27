package ai.prahari.tenancy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import ai.prahari.budget.BudgetService;
import ai.prahari.common.Ids;
import ai.prahari.common.PrahariProperties;
import ai.prahari.pii.PiiType;

/**
 * Makes sure the demo tenant, its policy, its API key and budget exist, and creates the admin
 * user from environment variables if configured. Idempotent: safe on every start.
 */
@Component
public class TenantBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TenantBootstrap.class);

    public static final String DEMO_SLUG = "demo";
    public static final String DEMO_KEY_NAME = "demo-support-bot";
    /** The key Ask Prahari uses to call the gateway, so its answers show up in the demo dashboard. */
    public static final String DOCS_KEY_NAME = "docs-bot";
    public static final String DEMO_VIEWER_EMAIL = "viewer@demo.prahari";

    private final JdbcClient jdbc;
    private final PolicyRepository policies;
    private final ApiKeyService apiKeys;
    private final BudgetService budgets;
    private final PasswordEncoder passwords;
    private final PrahariProperties props;
    private final TransactionTemplate tx;

    private volatile DemoTenant demo;

    public record DemoTenant(UUID tenantId, UUID policyId, UUID keyId, UUID docsKeyId, UUID viewerUserId) {
    }

    public TenantBootstrap(JdbcClient jdbc, PolicyRepository policies, ApiKeyService apiKeys, BudgetService budgets,
                           PasswordEncoder passwords, PrahariProperties props, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.policies = policies;
        this.apiKeys = apiKeys;
        this.budgets = budgets;
        this.passwords = passwords;
        this.props = props;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        demo = tx.execute(status -> ensureDemoTenant());
        ensureAdmin(demo.tenantId());
    }

    public DemoTenant demo() {
        return demo;
    }

    /** The demo tenant's active key with this name, if any: finds a key again after it was rotated. */
    private java.util.Optional<UUID> activeDemoKey(String name) {
        return jdbc.sql("SELECT id FROM api_keys WHERE tenant_id = ? AND name = ? AND status = 'ACTIVE' ORDER BY created_at DESC LIMIT 1")
                .params(demo.tenantId(), name).query(UUID.class).optional();
    }

    /**
     * The key Prahari uses now for the Playground and the live demo ({@link #DEMO_KEY_NAME}) or the
     * docs assistant ({@link #DOCS_KEY_NAME}): the one from start-up, or its replacement after a rotation.
     */
    public java.util.Optional<UUID> builtInKeyId(String name) {
        UUID atStart = DEMO_KEY_NAME.equals(name) ? demo.keyId() : demo.docsKeyId();
        return jdbc.sql("SELECT id FROM api_keys WHERE id = ? AND status = 'ACTIVE'").param(atStart)
                .query(UUID.class).optional().or(() -> activeDemoKey(name));
    }

    /** Names of the keys Prahari uses itself. An admin cannot give them to another key. */
    public static boolean isBuiltInKeyName(String name) {
        String n = name.strip();
        return DEMO_KEY_NAME.equalsIgnoreCase(n) || DOCS_KEY_NAME.equalsIgnoreCase(n);
    }

    /**
     * Names were not reserved in earlier versions, so several active keys can share a built-in
     * name. Start-up must not fail on that: the oldest one is Prahari's own.
     */
    private java.util.Optional<UUID> oldestActiveKey(UUID tenantId, String name) {
        return jdbc.sql("SELECT id FROM api_keys WHERE tenant_id = ? AND name = ? AND status = 'ACTIVE' ORDER BY created_at, id LIMIT 1")
                .params(tenantId, name).query(UUID.class).optional();
    }

    private DemoTenant ensureDemoTenant() {
        UUID tenantId = jdbc.sql("SELECT id FROM tenants WHERE slug = ?").param(DEMO_SLUG).query(UUID.class).optional()
                .orElseGet(() -> {
                    UUID id = Ids.newId();
                    jdbc.sql("INSERT INTO tenants (id, name, slug) VALUES (?, ?, ?)").params(id, "Demo Fintech Co.", DEMO_SLUG).update();
                    return id;
                });

        Policy policy = policies.findAll(tenantId).stream().filter(p -> p.name().equals("default")).findFirst()
                .orElseGet(() -> policies.insert(new Policy(null, tenantId, "default", Policy.PiiMode.REDACT,
                        // storeContent=false: visitors type into the public demo, and anything the
                        // detector misses must not be stored or shown to other anonymous viewers.
                        PiiType.RULE_BASED, true, true, 0.90, 86_400, Set.of(), 120, 200_000, false, List.of())));

        UUID keyId = oldestActiveKey(tenantId, DEMO_KEY_NAME)
                .orElseGet(() -> {
                    var issued = apiKeys.issue(tenantId, policy.id(), DEMO_KEY_NAME);
                    budgets.setLimits(tenantId, issued.id(), new BigDecimal("50"), new BigDecimal("500"));
                    if (props.bootstrap().printDevKey()) {
                        log.info("Created demo API key (shown once, dev only): {}", issued.plaintext());
                    }
                    return issued.id();
                });

        UUID docsKeyId = oldestActiveKey(tenantId, DOCS_KEY_NAME)
                .orElseGet(() -> {
                    var issued = apiKeys.issue(tenantId, policy.id(), DOCS_KEY_NAME);
                    budgets.setLimits(tenantId, issued.id(), new BigDecimal("20"), new BigDecimal("200"));
                    return issued.id();
                });

        UUID viewerId = jdbc.sql("SELECT id FROM users WHERE email = ?").param(DEMO_VIEWER_EMAIL).query(UUID.class).optional()
                .orElseGet(() -> {
                    UUID id = Ids.newId();
                    // The viewer never logs in with a password; the demo endpoint issues its session.
                    jdbc.sql("INSERT INTO users (id, tenant_id, email, password_hash, role) VALUES (?, ?, ?, ?, 'VIEWER')")
                            .params(id, tenantId, DEMO_VIEWER_EMAIL, "!disabled").update();
                    return id;
                });
        return new DemoTenant(tenantId, policy.id(), keyId, docsKeyId, viewerId);
    }

    private void ensureAdmin(UUID tenantId) {
        String email = props.bootstrap().adminEmail();
        String password = props.bootstrap().adminPassword();
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            return;
        }
        if (password.length() < 12) {
            log.warn("PRAHARI_ADMIN_PASSWORD is shorter than 12 characters; admin user not created");
            return;
        }
        String normalized = email.toLowerCase(Locale.ROOT);
        var existingHash = jdbc.sql("SELECT password_hash FROM users WHERE email = ?").param(normalized)
                .query(String.class).optional();
        if (existingHash.isEmpty()) {
            jdbc.sql("INSERT INTO users (id, tenant_id, email, password_hash, role) VALUES (?, ?, ?, ?, 'OWNER')")
                    .params(Ids.newId(), tenantId, normalized, passwords.encode(password)).update();
            log.info("Created admin user {}", maskEmail(normalized));
        } else if (!passwords.matches(password, existingHash.get())) {
            // A new password revokes every session signed in with the old one.
            jdbc.sql("UPDATE users SET password_hash = ?, token_version = token_version + 1, updated_at = now() WHERE email = ?")
                    .params(passwords.encode(password), normalized).update();
            log.info("Updated the admin password and signed out existing sessions");
        }
    }

    /** {@code owner@example.com} becomes {@code o***@example.com}: enough to recognise, not to harvest from logs. */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
