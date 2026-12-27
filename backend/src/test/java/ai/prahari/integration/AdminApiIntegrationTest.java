package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import ai.prahari.common.Ids;
import ai.prahari.tenancy.TenantBootstrap;

class AdminApiIntegrationTest extends IntegrationTestBase {

    @Autowired
    PasswordEncoder passwords;

    /**
     * A browser-like session: cookie jar plus the CSRF token from the XSRF-TOKEN cookie. Each
     * session comes from its own client IP (as the platform proxy reports it in X-Forwarded-For),
     * so per-IP login limits do not leak between tests.
     */
    final class Session {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        String forwardedFor = randomIp();

        HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(url(path))).header("X-Forwarded-For", forwardedFor).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String json, boolean withCsrf) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url(path)))
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-For", forwardedFor)
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (withCsrf) {
                b.header("X-XSRF-TOKEN", csrf());
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> put(String path, String json) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-For", forwardedFor)
                    .header("X-XSRF-TOKEN", csrf())
                    .PUT(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        }

        String csrf() throws Exception {
            get("/api/v1/auth/csrf");
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue();
        }

        HttpResponse<String> attemptLogin(String email, String password) throws Exception {
            return post("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}", true);
        }

        Session login(String email, String password) throws Exception {
            var r = attemptLogin(email, password);
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            return this;
        }

        String sessionCookie() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("prahari_session")).findFirst().orElseThrow().getValue();
        }
    }

    static String randomIp() {
        var r = ThreadLocalRandom.current();
        return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
    }

    private String createKeyBody() {
        UUID policyId = policies.findAll(tenantId()).getFirst().id();
        return "{\"name\":\"ci-key\",\"policyId\":\"" + policyId + "\",\"dailyLimitInr\":5}";
    }

    /** A fresh tenant with one OWNER, so tests that change tenant or user state stay isolated. */
    private String newOwner(UUID tenantId, String password) {
        String email = "owner-" + UUID.randomUUID() + "@test.local";
        jdbc.sql("INSERT INTO tenants (id, name, slug) VALUES (?, 'Other', ?)").params(tenantId, "t-" + tenantId).update();
        jdbc.sql("INSERT INTO users (id, tenant_id, email, password_hash, role) VALUES (?, ?, ?, ?, 'OWNER')")
                .params(Ids.newId(), tenantId, email, passwords.encode(password)).update();
        return email;
    }

    @Test
    void networkCheckShowsTheAdminTheirForwardedChainAndResolvedIp() throws Exception {
        Session admin = new Session().login(newOwner(Ids.newId(), "correct-horse-1"), "correct-horse-1");
        admin.forwardedFor = "198.51.100.7, 10.0.0.1";
        var r = admin.get("/api/v1/network-check");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(r.body())
                .contains("\"X-Forwarded-For\":\"198.51.100.7, 10.0.0.1\"")
                .contains("\"resolvedClientIp\":\"10.0.0.1\"") // tests run with one trusted hop
                .contains("\"trustedProxyHops\":1");
    }

    @Test
    void networkCheckIsForAdminsOnly() throws Exception {
        assertThat(new Session().get("/api/v1/network-check").statusCode()).isEqualTo(401);
        Session viewer = new Session();
        assertThat(viewer.post("/api/v1/auth/demo", "{}", true).statusCode()).isEqualTo(200);
        assertThat(viewer.get("/api/v1/network-check").statusCode()).isEqualTo(403);
    }

    @Test
    void unauthenticatedAdminCallsAre401() throws Exception {
        assertThat(new Session().get("/api/v1/keys").statusCode()).isEqualTo(401);
    }

    @Test
    void wrongPasswordIs401ProblemDetail() throws Exception {
        var r = new Session().attemptLogin("nobody-" + UUID.randomUUID() + "@test.local", "wrong-password-123");
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.headers().firstValue("Content-Type").orElseThrow()).contains("application/problem+json");
        assertThat(json(r).get("detail").stringValue()).isEqualTo("Invalid email or password.");
    }

    @Test
    void loginAndDemoSignInRequireCsrfToken() throws Exception {
        Session s = new Session();
        var login = s.post("/api/v1/auth/login",
                "{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}", false);
        assertThat(login.statusCode()).isEqualTo(403);
        assertThat(s.post("/api/v1/auth/demo", "{}", false).statusCode()).isEqualTo(403);
    }

    @Test
    void spoofedForwardedForDoesNotEvadeThePerIpLoginLimit() throws Exception {
        Session s = new Session();
        String realIp = s.forwardedFor;
        int lastStatus = 0;
        for (int i = 0; i < 11; i++) {
            // The client prepends a different fake address each time; the proxy appends the real one.
            s.forwardedFor = randomIp() + ", " + realIp;
            lastStatus = s.attemptLogin("nobody-" + UUID.randomUUID() + "@test.local", "wrong-password-123").statusCode();
        }
        assertThat(lastStatus).isEqualTo(429);
    }

    @Test
    void repeatedFailuresLockTheAccountAcrossIpAddresses() throws Exception {
        String email = newOwner(Ids.newId(), "right-password-123");
        for (int i = 0; i < 5; i++) {
            assertThat(new Session().attemptLogin(email, "wrong-password-123").statusCode()).isEqualTo(401);
        }
        // Even the right password, from a new address, waits until the bucket refills.
        var locked = new Session().attemptLogin(email, "right-password-123");
        assertThat(locked.statusCode()).isEqualTo(429);
        assertThat(locked.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void successfulLoginsDoNotCountTowardTheAccountLock() throws Exception {
        String email = newOwner(Ids.newId(), "right-password-123");
        for (int i = 0; i < 7; i++) {
            new Session().login(email, "right-password-123");
        }
    }

    @Test
    void logoutRevokesCopiesOfTheSessionCookie() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String stolen = s.sessionCookie();
        assertThat(s.post("/api/v1/auth/logout", "{}", true).statusCode()).isEqualTo(204);

        var replay = http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/auth/me")))
                .header("Cookie", "prahari_session=" + stolen).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(replay.statusCode()).isEqualTo(401);
    }

    @Test
    void suspendedTenantCannotSignInOrUseKeys() throws Exception {
        UUID tenant = Ids.newId();
        String email = newOwner(tenant, "right-password-123");
        UUID policyId = policies.insert(new ai.prahari.tenancy.Policy(null, tenant, "p", ai.prahari.tenancy.Policy.PiiMode.REDACT,
                java.util.EnumSet.allOf(ai.prahari.pii.PiiType.class), true, true, 0.9, 3600, java.util.Set.of(), 100,
                1_000_000, false, java.util.List.of())).id();
        String key = apiKeys.issue(tenant, policyId, "k").plaintext();

        jdbc.sql("UPDATE tenants SET status = 'SUSPENDED' WHERE id = ?").param(tenant).update();

        assertThat(new Session().attemptLogin(email, "right-password-123").statusCode()).isEqualTo(401);
        assertThat(chat(key, userMessage("hello " + uniqueText(), false)).statusCode()).isEqualTo(401);
    }

    @Test
    void adminCanCreateKeyOnlyWithCsrfToken() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(s.get("/api/v1/auth/me").body()).contains("\"role\":\"OWNER\"");

        assertThat(s.post("/api/v1/keys", createKeyBody(), false).statusCode()).isEqualTo(403);

        var created = s.post("/api/v1/keys", createKeyBody(), true);
        assertThat(created.statusCode()).isEqualTo(201);
        String plaintext = json(created).get("plaintext").stringValue();
        assertThat(plaintext).startsWith("pk_live_");
        assertThat(chat(plaintext, userMessage("hello " + uniqueText(), false)).statusCode()).isEqualTo(200);

        // The plaintext is never returned again.
        assertThat(s.get("/api/v1/keys").body()).doesNotContain(plaintext);
        assertThat(s.get("/api/v1/audit-events").body()).contains("key.created");
    }

    @Test
    void revokedKeyStopsWorkingImmediately() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        var created = json(s.post("/api/v1/keys", createKeyBody(), true));
        String plaintext = created.get("plaintext").stringValue();
        String id = created.at("/key/id").stringValue();
        assertThat(chat(plaintext, userMessage("warm " + uniqueText(), false)).statusCode()).isEqualTo(200);

        assertThat(s.post("/api/v1/keys/" + id + "/revoke", "{}", true).statusCode()).isEqualTo(200);
        assertThat(chat(plaintext, userMessage("after " + uniqueText(), false)).statusCode()).isEqualTo(401);
    }

    @Test
    void rotationKeepsTodaysSpendAndRevokedKeysCannotBeRotated() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        var created = json(s.post("/api/v1/keys", createKeyBody(), true));
        UUID oldId = UUID.fromString(created.at("/key/id").stringValue());
        budgets.settle(budgets.reserve(tenantId(), oldId, new BigDecimal("1")), new BigDecimal("1.5"));

        var rotated = s.post("/api/v1/keys/" + oldId + "/rotate", "{}", true);
        assertThat(rotated.statusCode()).isEqualTo(200);
        UUID newId = UUID.fromString(json(rotated).at("/key/id").stringValue());
        assertThat(budgets.usage(tenantId(), newId))
                .anySatisfy(u -> {
                    assertThat(u.periodType()).isEqualTo("DAY");
                    assertThat(u.spentInr()).isEqualByComparingTo("1.5");
                });

        var again = s.post("/api/v1/keys/" + oldId + "/rotate", "{}", true);
        assertThat(again.statusCode()).isEqualTo(409);
    }

    @Test
    void adminInputErrorsAreProblemDetailsNot500() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        // Unparseable cursor timestamp.
        String badCursor = java.util.Base64.getUrlEncoder().encodeToString(("not-a-time|" + UUID.randomUUID()).getBytes());
        assertThat(s.get("/api/v1/requests?cursor=" + badCursor).statusCode()).isEqualTo(400);

        // A budget that would overflow the database column.
        UUID keyId = UUID.fromString(json(s.post("/api/v1/keys", createKeyBody(), true)).at("/key/id").stringValue());
        assertThat(s.put("/api/v1/keys/" + keyId + "/budget", "{\"dailyLimitInr\":1e12}").statusCode()).isEqualTo(400);

        // A duplicate policy name.
        String policy = """
                {"name":"dup-%s","piiMode":"REDACT","piiTypes":["PAN"],"cacheEnabled":true,"semanticCacheEnabled":true,
                 "similarityThreshold":0.9,"cacheTtlSeconds":3600,"allowedModels":[],"rpmLimit":60,"tpmLimit":100000,
                 "storeContent":false}""".formatted(UUID.randomUUID());
        assertThat(s.post("/api/v1/policies", policy, true).statusCode()).isEqualTo(201);
        var duplicate = s.post("/api/v1/policies", policy, true);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).doesNotContain("SQL").doesNotContain("duplicate key");
    }

    @Test
    void policyDenyListIsSavedAndValidated() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String body = """
                {"name":"terms-%s","piiMode":"REDACT","piiTypes":["CUSTOM","ADDRESS"],"cacheEnabled":true,
                 "semanticCacheEnabled":true,"similarityThreshold":0.9,"cacheTtlSeconds":3600,"allowedModels":[],
                 "rpmLimit":60,"tpmLimit":100000,"storeContent":false,"customTerms":[" Project Orion ","Acme","Acme"]}"""
                .formatted(UUID.randomUUID());
        var created = s.post("/api/v1/policies", body, true);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(json(created).at("/customTerms").toString()).isEqualTo("[\"Project Orion\",\"Acme\"]");

        String oneLetter = body.replace("terms-", "short-").replace("\" Project Orion \"", "\"x\"");
        assertThat(s.post("/api/v1/policies", oneLetter, true).statusCode()).isEqualTo(400);
    }

    @Test
    void policiesStoreAndValidateTheOutputGuard() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        String body = """
                {"name":"guard-%s","piiMode":"REDACT","piiTypes":["EMAIL"],"cacheEnabled":true,
                 "semanticCacheEnabled":true,"similarityThreshold":0.9,"cacheTtlSeconds":3600,"allowedModels":[],
                 "rpmLimit":60,"tpmLimit":100000,"storeContent":false,
                 "outputRules":{"bannedTerms":[" guaranteed returns ","RivalPay","RivalPay"],"action":"REPLACE",
                 "replacement":"Please speak to an advisor."}}"""
                .formatted(UUID.randomUUID());
        var created = s.post("/api/v1/policies", body, true);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(json(created).at("/outputRules/bannedTerms").toString()).isEqualTo("[\"guaranteed returns\",\"RivalPay\"]");
        assertThat(json(created).at("/outputRules/action").stringValue()).isEqualTo("REPLACE");
        assertThat(json(created).at("/outputRules/replacement").stringValue()).isEqualTo("Please speak to an advisor.");

        // Older clients that do not send the new fields get a policy without an output guard.
        String plain = body.replaceAll("(?s),\\s*\"outputRules\".*\\}\\}$", "}").replace("guard-", "plain-");
        var defaults = s.post("/api/v1/policies", plain, true);
        assertThat(defaults.statusCode()).isEqualTo(201);
        assertThat(json(defaults).at("/outputRules/bannedTerms").size()).isZero();
        assertThat(json(defaults).at("/outputRules/action").stringValue()).isEqualTo("MASK");

        String tooLong = body.replace("guard-", "long-").replace("Please speak to an advisor.", "x".repeat(501));
        assertThat(s.post("/api/v1/policies", tooLong, true).statusCode()).isEqualTo(400);
        String badAction = body.replace("guard-", "bad-").replace("\"REPLACE\"", "\"DELETE\"");
        assertThat(s.post("/api/v1/policies", badAction, true).statusCode()).isEqualTo(400);
    }

    @Test
    void personNamesCannotBeTurnedOnWhileNameDetectionIsOff() throws Exception {
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(json(s.get("/api/v1/pii/status")).at("/names").stringValue()).isEqualTo("OFF");

        String body = """
                {"name":"names-%s","piiMode":"REDACT","piiTypes":["PERSON","EMAIL"],"cacheEnabled":true,
                 "semanticCacheEnabled":true,"similarityThreshold":0.9,"cacheTtlSeconds":3600,"allowedModels":[],
                 "rpmLimit":60,"tpmLimit":100000,"storeContent":false}""".formatted(UUID.randomUUID());
        var refused = s.post("/api/v1/policies", body, true);
        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(json(refused).at("/detail").stringValue()).contains("PRAHARI_PII_NAMES_ENABLED");

        var created = s.post("/api/v1/policies", body.replace("\"PERSON\",", ""), true);
        assertThat(created.statusCode()).isEqualTo(201);
        String id = json(created).at("/id").stringValue();
        assertThat(s.put("/api/v1/policies/" + id, body).statusCode()).isEqualTo(400);
    }

    @Test
    void demoViewerCanReadButNotWrite() throws Exception {
        Session s = new Session();
        assertThat(s.post("/api/v1/auth/demo", "{}", true).statusCode()).isEqualTo(200);
        assertThat(s.get("/api/v1/keys").statusCode()).isEqualTo(200);
        assertThat(s.get("/api/v1/metrics/summary?range=24h").statusCode()).isEqualTo(200);
        var write = s.post("/api/v1/keys", createKeyBody(), true);
        assertThat(write.statusCode()).isEqualTo(403);
        assertThat(write.body()).contains("read-only");
        assertThat(s.post("/api/v1/policies", "{}", true).statusCode()).isIn(400, 403);
        assertThat(s.put("/api/v1/keys/" + UUID.randomUUID() + "/budget", "{\"dailyLimitInr\":1}").statusCode()).isEqualTo(403);

        // Logging out the shared demo viewer must not sign out every other visitor.
        Session other = new Session();
        other.post("/api/v1/auth/demo", "{}", true);
        assertThat(s.post("/api/v1/auth/logout", "{}", true).statusCode()).isEqualTo(204);
        assertThat(other.get("/api/v1/keys").statusCode()).isEqualTo(200);
    }

    @Test
    void tenantsCannotSeeEachOthersRequests() throws Exception {
        // A request in the demo tenant.
        var r = chat(key().plaintext(), userMessage("tenant isolation " + uniqueText(), false));
        logWriter.drainAll();
        UUID logId = jdbc.sql("SELECT id FROM request_logs WHERE request_id = ?")
                .param(r.headers().firstValue("x-prahari-request-id").orElseThrow()).query(UUID.class).single();

        // A second tenant with its own admin.
        String email = newOwner(Ids.newId(), "other-password-123");

        Session other = new Session().login(email, "other-password-123");
        assertThat(other.get("/api/v1/requests/" + logId).statusCode()).isEqualTo(404);
        assertThat(other.get("/api/v1/requests").body()).doesNotContain(logId.toString());
        assertThat(other.get("/api/v1/keys").body()).isEqualTo("[]");

        Session admin = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(admin.get("/api/v1/requests/" + logId).statusCode()).isEqualTo(200);

        // The public request id from x-prahari-request-id resolves too (deep links from client apps),
        // with the same tenant isolation.
        String publicId = r.headers().firstValue("x-prahari-request-id").orElseThrow();
        var byPublicId = admin.get("/api/v1/requests/" + publicId);
        assertThat(byPublicId.statusCode()).isEqualTo(200);
        assertThat(json(byPublicId).at("/summary/id").stringValue()).isEqualTo(logId.toString());
        assertThat(other.get("/api/v1/requests/" + publicId).statusCode()).isEqualTo(404);
        assertThat(admin.get("/api/v1/requests/not-an-id").statusCode()).isEqualTo(400);
    }

    @Test
    void requestListPaginatesWithCursor() throws Exception {
        String key = key().plaintext();
        for (int i = 0; i < 3; i++) {
            chat(key, userMessage("page " + i + " " + uniqueText(), false));
        }
        logWriter.drainAll();
        Session s = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        var page1 = json(s.get("/api/v1/requests?limit=2"));
        assertThat(page1.get("items").size()).isEqualTo(2);
        String cursor = page1.get("nextCursor").stringValue();
        var page2 = json(s.get("/api/v1/requests?limit=2&cursor=" + cursor));
        assertThat(page2.get("items").get(0).get("id").stringValue())
                .isNotEqualTo(page1.get("items").get(1).get("id").stringValue());
    }

    @Test
    void demoScenariosRunEndToEnd() throws Exception {
        Session s = new Session();
        var cache = json(s.post("/api/v1/demo/scenarios/cache/run", "{}", false));
        assertThat(cache.get("steps").get(1).get("cacheOutcome").stringValue()).isEqualTo("exact");
        var outage = json(s.post("/api/v1/demo/scenarios/outage/run", "{}", false));
        assertThat(outage.get("steps").get(5).get("attempts").get(0).get("outcome").stringValue()).isEqualTo("skipped");
        var pii = json(s.post("/api/v1/demo/scenarios/pii/run", "{}", false));
        assertThat(pii.at("/steps/0/providerSaw").stringValue()).contains("[AADHAAR_1]").doesNotContain("2345");
    }

    @Test
    void builtInKeyNamesAreReserved() throws Exception {
        Session admin = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        for (String name : new String[] {"docs-bot", "demo-support-bot", " Docs-Bot "}) {
            var r = admin.post("/api/v1/keys", createKeyBody().replace("ci-key", name), true);
            assertThat(r.statusCode()).as(name).isEqualTo(409);
            assertThat(json(r).get("detail").stringValue()).contains("Choose another name");
        }
    }

    @Test
    void startUpSurvivesDuplicateBuiltInNamesAndKeepsTheOldestKey() {
        // Earlier versions let an admin create such a key; the next start then failed.
        UUID policyId = policies.findAll(tenantId()).getFirst().id();
        UUID docs = bootstrap.demo().docsKeyId();
        UUID demo = bootstrap.demo().keyId();
        var docsCopy = apiKeys.issue(tenantId(), policyId, TenantBootstrap.DOCS_KEY_NAME);
        var demoCopy = apiKeys.issue(tenantId(), policyId, TenantBootstrap.DEMO_KEY_NAME);
        try {
            bootstrap.run(null);
            assertThat(bootstrap.demo().docsKeyId()).isEqualTo(docs);
            assertThat(bootstrap.demo().keyId()).isEqualTo(demo);
        } finally {
            apiKeys.revoke(tenantId(), docsCopy.id());
            apiKeys.revoke(tenantId(), demoCopy.id());
        }
    }

    @Test
    void aBuiltInKeyCannotBeRevokedButAKeyThatSharesItsNameCan() throws Exception {
        Session admin = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        for (UUID id : new UUID[] {bootstrap.demo().keyId(), bootstrap.demo().docsKeyId()}) {
            var r = admin.post("/api/v1/keys/" + id + "/revoke", "{}", true);
            assertThat(r.statusCode()).isEqualTo(409);
            assertThat(json(r).get("detail").stringValue()).contains("Rotate it instead");
        }
        UUID policyId = policies.findAll(tenantId()).getFirst().id();
        for (String name : new String[] {"docs-bot", "Docs-Bot", "demo-support-bot"}) {
            var copy = apiKeys.issue(tenantId(), policyId, name);
            // While a copy exists, Prahari's own key stays protected.
            assertThat(admin.post("/api/v1/keys/" + bootstrap.demo().docsKeyId() + "/revoke", "{}", true).statusCode()).isEqualTo(409);
            assertThat(admin.post("/api/v1/keys/" + copy.id() + "/revoke", "{}", true).statusCode()).as(name).isEqualTo(200);
        }
    }

    @Test
    void thePlaygroundWorksAfterItsKeyIsRotated() throws Exception {
        UUID original = bootstrap.demo().keyId();
        Session admin = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        var rotated = admin.post("/api/v1/keys/" + original + "/rotate", "{}", true);
        assertThat(rotated.statusCode()).as(rotated.body()).isEqualTo(200);
        UUID replacement = UUID.fromString(json(rotated).get("key").get("id").stringValue());
        try {
            var r = admin.post("/api/v1/demo/playground", "{\"message\":\"hello " + uniqueText()
                    + "\",\"model\":\"prahari/fast\",\"bypassCache\":true}", false);
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            logWriter.drainAll();
            assertThat(jdbc.sql("SELECT api_key_id FROM request_logs WHERE request_id = ?")
                    .param(json(r).get("requestId").stringValue()).query(UUID.class).single()).isEqualTo(replacement);
            assertThat(admin.post("/api/v1/demo/scenarios/pii/run", "{}", false).statusCode()).isEqualTo(200);
        } finally {
            jdbc.sql("UPDATE api_keys SET status = 'ACTIVE' WHERE id = ?").param(original).update();
            apiKeys.revoke(tenantId(), replacement);
        }
    }

    @Test
    void theSignInPageLearnsThatTheDemoIsOn() throws Exception {
        assertThat(json(new Session().get("/api/v1/auth/options")).get("demoEnabled").booleanValue()).isTrue();
    }
}
