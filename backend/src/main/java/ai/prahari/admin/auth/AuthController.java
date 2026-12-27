package ai.prahari.admin.auth;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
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

import ai.prahari.common.ClientIpResolver;
import ai.prahari.common.PrahariProperties;
import ai.prahari.ratelimit.RateLimiter;
import ai.prahari.tenancy.TenantBootstrap;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    /** BCrypt only reads the first 72 bytes of a password, so longer ones are refused. */
    public record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {
    }

    static final int LOGIN_PER_IP_PER_MINUTE = 10;
    static final int LOGIN_FAILURES_PER_MINUTE = 5;

    public record Me(UUID userId, UUID tenantId, String email, String role, boolean canWrite) {
        static Me of(AdminPrincipal p) {
            return new Me(p.userId(), p.tenantId(), p.email(), p.role().name(), p.canWrite());
        }
    }

    private record UserRow(UUID id, UUID tenantId, String email, String passwordHash, String role, int tokenVersion,
                           boolean tenantActive) {
    }

    /** A valid BCrypt hash used to keep timing equal when the email does not exist. */
    private static final String DUMMY_HASH = "$2a$12$C6UzMDM.H6dfI/f/IKcEeO5x1L1N9P8mM0ZB0vC0rO3w5S5Qy3Q6e";

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    private final TenantBootstrap bootstrap;
    private final PrahariProperties props;
    private final UserSessions sessions;
    private final ClientIpResolver clientIp;

    public AuthController(JdbcClient jdbc, PasswordEncoder passwords, JwtService jwt, RateLimiter rateLimiter,
                          TenantBootstrap bootstrap, PrahariProperties props, UserSessions sessions,
                          ClientIpResolver clientIp) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.bootstrap = bootstrap;
        this.props = props;
        this.sessions = sessions;
        this.clientIp = clientIp;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        // Two limits: per client IP (any account), and per account (failures only, from any IP),
        // so rotating IP addresses does not allow unlimited guesses against one account.
        var wait = rateLimiter.tryAcquire("login:" + clientIp.resolve(request), LOGIN_PER_IP_PER_MINUTE, 1);
        String email = body.email().toLowerCase(Locale.ROOT);
        String accountBucket = "login-fail:" + email;
        if (wait.isEmpty()) {
            wait = rateLimiter.peek(accountBucket, LOGIN_FAILURES_PER_MINUTE);
        }
        if (wait.isPresent()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, wait.get().toSeconds())))
                    .body(problemBody(HttpStatus.TOO_MANY_REQUESTS, "Too many login attempts",
                            "Too many sign-in attempts. Try again in a minute."));
        }
        var user = jdbc.sql("""
                SELECT u.id, u.tenant_id, u.email, u.password_hash, u.role, u.token_version, t.status = 'ACTIVE'
                FROM users u JOIN tenants t ON t.id = u.tenant_id WHERE u.email = ?""")
                .param(email)
                .query((rs, i) -> new UserRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getBoolean(7)))
                .optional();
        boolean ok = passwords.matches(body.password(), user.map(UserRow::passwordHash).filter(h -> h.startsWith("$2"))
                .orElse(DUMMY_HASH)) && user.isPresent() && user.get().passwordHash().startsWith("$2")
                && user.get().tenantActive();
        if (!ok) {
            rateLimiter.tryAcquire(accountBucket, LOGIN_FAILURES_PER_MINUTE, 1);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problemBody(HttpStatus.UNAUTHORIZED, "Sign-in failed", "Invalid email or password."));
        }
        UserRow u = user.get();
        AdminPrincipal principal = new AdminPrincipal(u.id(), u.tenantId(), u.email(), AdminPrincipal.Role.valueOf(u.role()));
        return withSession(principal, u.tokenVersion());
    }

    /** What the sign-in page may offer. Public. */
    public record Options(boolean demoEnabled) {
    }

    @GetMapping("/options")
    public Options options() {
        return new Options(props.demo().enabled());
    }

    /** One-click read-only access to the demo tenant for visitors. */
    @PostMapping("/demo")
    public ResponseEntity<?> demo() {
        if (!props.demo().enabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problemBody(HttpStatus.NOT_FOUND, "Demo sign-in is off",
                            "The demo viewer is turned off on this server."));
        }
        var demo = bootstrap.demo();
        AdminPrincipal principal = new AdminPrincipal(demo.viewerUserId(), demo.tenantId(),
                TenantBootstrap.DEMO_VIEWER_EMAIL, AdminPrincipal.Role.VIEWER);
        int version = sessions.current(demo.viewerUserId()).map(UserSessions.UserState::tokenVersion).orElse(0);
        return withSession(principal, version);
    }

    /**
     * Signs out and revokes every session of this user, so a copied cookie stops working too. The
     * shared demo viewer is the exception: revoking it would sign out every visitor.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AdminPrincipal principal) {
        if (principal != null && !principal.userId().equals(bootstrap.demo().viewerUserId())) {
            sessions.revokeAll(principal.userId());
        }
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

    private ResponseEntity<Me> withSession(AdminPrincipal principal, int tokenVersion) {
        String token = jwt.issue(principal, tokenVersion);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(token, props.security().jwtTtl()).toString())
                .body(Me.of(principal));
    }

    private static ProblemDetail problemBody(HttpStatus status, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(title);
        return p;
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
