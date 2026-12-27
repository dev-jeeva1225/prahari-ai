package ai.prahari.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import ai.prahari.admin.auth.AdminPrincipal;
import ai.prahari.admin.auth.JwtService;
import ai.prahari.admin.auth.UserSessions;
import ai.prahari.tenancy.TenantBootstrap;

/** {@code PRAHARI_DEMO_ENABLED=false}: nothing is open to strangers, and the dashboard still works for an admin. */
@TestPropertySource(properties = "prahari.demo.enabled=false")
class DemoDisabledIntegrationTest extends IntegrationTestBase {

    private static final String PLAYGROUND = "{\"message\":\"hello\",\"model\":\"prahari/fast\",\"bypassCache\":true}";

    @Autowired
    JwtService jwt;
    @Autowired
    UserSessions sessions;

    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies).build();

    private HttpResponse<String> get(String path, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url(path)));
        if (headers.length > 0) {
            b.headers(headers);
        }
        return browser.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body, boolean csrf) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(url(path))).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (csrf) {
            get("/api/v1/auth/csrf");
            b.header("X-XSRF-TOKEN", cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow().getValue());
        }
        return browser.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void strangersCannotSignInOrUseTheDemo() throws Exception {
        assertThat(json(get("/api/v1/auth/options")).get("demoEnabled").booleanValue()).isFalse();
        var signIn = post("/api/v1/auth/demo", "{}", true);
        assertThat(signIn.statusCode()).isEqualTo(404);
        assertThat(signIn.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(post("/api/v1/demo/scenarios/cache/run", "{}", false).statusCode()).isEqualTo(404);
        assertThat(get("/api/v1/demo/models").statusCode()).isEqualTo(401);
        assertThat(post("/api/v1/demo/playground", PLAYGROUND, true).statusCode()).isEqualTo(401);
    }

    @Test
    void aDemoSessionFromBeforeStopsWorking() throws Exception {
        var demo = bootstrap.demo();
        var viewer = new AdminPrincipal(demo.viewerUserId(), demo.tenantId(), TenantBootstrap.DEMO_VIEWER_EMAIL,
                AdminPrincipal.Role.VIEWER);
        String token = jwt.issue(viewer, sessions.current(demo.viewerUserId()).orElseThrow().tokenVersion());
        assertThat(get("/api/v1/keys", "Cookie", "prahari_session=" + token).statusCode()).isEqualTo(401);
    }

    @Test
    void anAdminKeepsTheModelListAndThePlayground() throws Exception {
        var login = post("/api/v1/auth/login",
                "{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}", true);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        assertThat(get("/api/v1/demo/models").statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/demo/playground", PLAYGROUND, false).statusCode()).as("needs CSRF").isEqualTo(403);
        assertThat(post("/api/v1/demo/playground", PLAYGROUND, true).statusCode()).isEqualTo(200);
    }
}
