package ai.prahari.admin.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

import ai.prahari.common.PrahariProperties;

import jakarta.servlet.DispatcherType;

/**
 * Two kinds of callers:
 * <ul>
 *   <li>{@code /v1/**}: applications with API keys. Spring Security lets them through; the gateway
 *       verifies the key itself. No cookies, so CSRF does not apply.</li>
 *   <li>{@code /api/v1/**}: the dashboard, authenticated by an httpOnly session cookie, with
 *       CSRF protection (SPA pattern: token in a readable cookie, echoed in a header).</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwt, UserSessions sessions,
                                           PrahariProperties props) throws Exception {
        boolean demo = props.demo().enabled();
        http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Login and demo sign-in need the token too: otherwise another site could post a
                // form that silently replaces the visitor's session (login CSRF). The SPA already
                // sends the header on every POST. The public demo endpoints carry no session.
                .csrf(c -> c.spa()
                        .csrfTokenRepository(csrfTokens(props))
                        .ignoringRequestMatchers("/v1/**", demo ? "/api/v1/demo/**" : "/api/v1/demo/scenarios/**",
                                "/api/v1/ask/**"))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .headers(h -> h
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new SessionCookieFilter(jwt, sessions, demo), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        // The end of an event stream is dispatched again without the session. The request
                        // that opened the stream was already authorised.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/v1/**").permitAll()
                        .requestMatchers("/livez", "/readyz").permitAll()
                        // Only reachable on the internal management port (MANAGEMENT_PORT), never publicly.
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/demo", "/api/v1/auth/csrf",
                                "/api/v1/auth/options").permitAll()
                        // Without the public demo, the model list and the Playground are for signed-in users.
                        .requestMatchers(demo ? "/api/v1/demo/**" : "/api/v1/demo/scenarios/**", "/api/v1/ask/**").permitAll()
                        .requestMatchers("/api/v1/docs/**", "/api/v1/openapi/**", "/api/v1/swagger-ui/**", "/swagger-ui/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }

    /**
     * Forwarded headers are not trusted (see ClientIpResolver), so behind the platform's TLS proxy
     * every request looks like plain HTTP. The cookie's Secure flag therefore follows configuration.
     */
    private static CookieCsrfTokenRepository csrfTokens(PrahariProperties props) {
        CookieCsrfTokenRepository repo = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repo.setCookieCustomizer(cookie -> cookie.secure(props.security().secureCookies()).sameSite("Strict"));
        return repo;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }
}
