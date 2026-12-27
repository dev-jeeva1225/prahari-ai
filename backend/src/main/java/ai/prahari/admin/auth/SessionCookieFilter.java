package ai.prahari.admin.auth;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import ai.prahari.tenancy.TenantBootstrap;

/**
 * Reads the session cookie and, if the token is valid and not revoked, sets the authenticated
 * dashboard user. Role and tenant come from the database, not the token, so demotions and tenant
 * suspensions apply at once.
 */
public class SessionCookieFilter extends OncePerRequestFilter {

    public static final String COOKIE = "prahari_session";

    private final JwtService jwt;
    private final UserSessions sessions;
    private final boolean demoEnabled;

    public SessionCookieFilter(JwtService jwt, UserSessions sessions, boolean demoEnabled) {
        this.jwt = jwt;
        this.sessions = sessions;
        this.demoEnabled = demoEnabled;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (COOKIE.equals(c.getName())) {
                    jwt.verify(c.getValue()).flatMap(this::currentPrincipal).ifPresent(p -> {
                        var auth = new UsernamePasswordAuthenticationToken(p, null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + p.role().name())));
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    });
                }
            }
        }
        chain.doFilter(request, response);
    }

    private Optional<AdminPrincipal> currentPrincipal(JwtService.Session session) {
        AdminPrincipal claimed = session.principal();
        return sessions.current(claimed.userId())
                // A demo session issued before the demo was turned off must stop working too.
                .filter(u -> demoEnabled || !TenantBootstrap.DEMO_VIEWER_EMAIL.equals(u.email()))
                .filter(u -> u.tenantActive()
                        && u.tokenVersion() == session.tokenVersion()
                        && u.tenantId().equals(claimed.tenantId()))
                .map(u -> new AdminPrincipal(u.userId(), u.tenantId(), u.email(), u.role()));
    }
}
