package ai.prahari.admin.auth;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ai.prahari.common.PrahariProperties;
import ai.prahari.ratelimit.RateLimiter;
import ai.prahari.tenancy.TenantBootstrap;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
    }

    public record Me(UUID userId, UUID tenantId, String email, String role, boolean canWrite) {
        static Me of(AdminPrincipal p) {
            return new Me(p.userId(), p.tenantId(), p.email(), p.role().name(), p.canWrite());
        }
    }

    private record UserRow(UUID id, UUID tenantId, String email, String passwordHash, String role) {
    }

    /** A valid BCrypt hash used to keep timing equal when the email does not exist. */
    private static final String DUMMY_HASH = "$2a$12$C6UzMDM.H6dfI/f/IKcEeO5x1L1N9P8mM0ZB0vC0rO3w5S5Qy3Q6e";

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    private final TenantBootstrap bootstrap;
    private final PrahariProperties props;

    public AuthController(JdbcClient jdbc, PasswordEncoder passwords, JwtService jwt, RateLimiter rateLimiter,
                          TenantBootstrap bootstrap, PrahariProperties props) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.bootstrap = bootstrap;
        this.props = props;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        var wait = rateLimiter.tryAcquire("login:" + request.getRemoteAddr(), 10, 1);
        if (wait.isPresent()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(wait.get().toSeconds()))
                    .body(Map.of("title", "Too many login attempts"));
        }
        var user = jdbc.sql("SELECT id, tenant_id, email, password_hash, role FROM users WHERE email = ?")
                .param(body.email().toLowerCase())
                .query((rs, i) -> new UserRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getString(5)))
                .optional();
        boolean ok = passwords.matches(body.password(), user.map(UserRow::passwordHash).filter(h -> h.startsWith("$2"))
                .orElse(DUMMY_HASH)) && user.isPresent() && user.get().passwordHash().startsWith("$2");
        if (!ok) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("title", "Invalid email or password"));
        }
        UserRow u = user.get();
        AdminPrincipal principal = new AdminPrincipal(u.id(), u.tenantId(), u.email(), AdminPrincipal.Role.valueOf(u.role()));
        return withSession(principal);
    }

    /** One-click read-only access to the demo tenant for visitors. */
    @PostMapping("/demo")
    public ResponseEntity<?> demo() {
        var demo = bootstrap.demo();
        AdminPrincipal principal = new AdminPrincipal(demo.viewerUserId(), demo.tenantId(),
                TenantBootstrap.DEMO_VIEWER_EMAIL, AdminPrincipal.Role.VIEWER);
        return withSession(principal);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal AdminPrincipal principal) {
        return Me.of(principal);
    }

    /** Touching the token makes Spring Security write the XSRF-TOKEN cookie for the SPA. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    private ResponseEntity<Me> withSession(AdminPrincipal principal) {
        String token = jwt.issue(principal);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(token, props.security().jwtTtl()).toString())
                .body(Me.of(principal));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(SessionCookieFilter.COOKIE, value)
                .httpOnly(true)
                .secure(props.security().secureCookies())
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
