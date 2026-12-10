package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import ai.prahari.common.Ids;

class AdminApiIntegrationTest extends IntegrationTestBase {

    @Autowired
    PasswordEncoder passwords;

    /** A browser-like session: cookie jar plus the CSRF token from the XSRF-TOKEN cookie. */
    final class Session {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(url(path))).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String json, boolean withCsrf) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url(path)))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (withCsrf) {
                b.header("X-XSRF-TOKEN", csrf());
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        String csrf() throws Exception {
            get("/api/v1/auth/csrf");
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue();
        }

        Session login(String email, String password) throws Exception {
            var r = post("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}", false);
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            return this;
        }
    }

    private String createKeyBody() {
        UUID policyId = policies.findAll(tenantId()).getFirst().id();
        return "{\"name\":\"ci-key\",\"policyId\":\"" + policyId + "\",\"dailyLimitInr\":5}";
    }

    @Test
    void unauthenticatedAdminCallsAre401() throws Exception {
        assertThat(new Session().get("/api/v1/keys").statusCode()).isEqualTo(401);
    }

    @Test
    void wrongPasswordIs401() throws Exception {
        var r = new Session().post("/api/v1/auth/login",
                "{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"wrong-password-123\"}", false);
        assertThat(r.statusCode()).isEqualTo(401);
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
        assertThat(chat(plaintext, userMessage("hello " + UUID.randomUUID(), false)).statusCode()).isEqualTo(200);

        // The plaintext is never returned again.
        assertThat(s.get("/api/v1/keys").body()).doesNotContain(plaintext);
        assertThat(s.get("/api/v1/audit-events").body()).contains("key.created");
    }

    @Test
    void demoViewerCanReadButNotWrite() throws Exception {
        Session s = new Session();
        assertThat(s.post("/api/v1/auth/demo", "{}", false).statusCode()).isEqualTo(200);
        assertThat(s.get("/api/v1/keys").statusCode()).isEqualTo(200);
        assertThat(s.get("/api/v1/metrics/summary?range=24h").statusCode()).isEqualTo(200);
        var write = s.post("/api/v1/keys", createKeyBody(), true);
        assertThat(write.statusCode()).isEqualTo(403);
        assertThat(write.body()).contains("read-only");
    }

    @Test
    void tenantsCannotSeeEachOthersRequests() throws Exception {
        // A request in the demo tenant.
        var r = chat(key().plaintext(), userMessage("tenant isolation " + UUID.randomUUID(), false));
        logWriter.drainAll();
        UUID logId = jdbc.sql("SELECT id FROM request_logs WHERE request_id = ?")
                .param(r.headers().firstValue("x-prahari-request-id").orElseThrow()).query(UUID.class).single();

        // A second tenant with its own admin.
        UUID otherTenant = Ids.newId();
        String email = "other-" + UUID.randomUUID() + "@test.local";
        jdbc.sql("INSERT INTO tenants (id, name, slug) VALUES (?, 'Other', ?)").params(otherTenant, "other-" + otherTenant).update();
        jdbc.sql("INSERT INTO users (id, tenant_id, email, password_hash, role) VALUES (?, ?, ?, ?, 'OWNER')")
                .params(Ids.newId(), otherTenant, email, passwords.encode("other-password-123")).update();

        Session other = new Session().login(email, "other-password-123");
        assertThat(other.get("/api/v1/requests/" + logId).statusCode()).isEqualTo(404);
        assertThat(other.get("/api/v1/requests").body()).doesNotContain(logId.toString());
        assertThat(other.get("/api/v1/keys").body()).isEqualTo("[]");

        Session admin = new Session().login(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(admin.get("/api/v1/requests/" + logId).statusCode()).isEqualTo(200);
    }

    @Test
    void requestListPaginatesWithCursor() throws Exception {
        String key = key().plaintext();
        for (int i = 0; i < 3; i++) {
            chat(key, userMessage("page " + i + " " + UUID.randomUUID(), false));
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
}
