package ai.prahari.admin.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import ai.prahari.common.PrahariProperties;

/** Issues and verifies the short-lived session token stored in an httpOnly cookie. */
@Service
public class JwtService {

    private static final String ISSUER = "prahari";

    private final SecretKey key;
    private final PrahariProperties props;
    private final Clock clock;

    public JwtService(PrahariProperties props, Clock clock) {
        byte[] secret = props.security().jwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("prahari.security.jwt-secret must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.props = props;
        this.clock = clock;
    }

    /** A verified token: who it was issued to and the session version it carries. */
    public record Session(AdminPrincipal principal, int tokenVersion) {
    }

    public String issue(AdminPrincipal p, int tokenVersion) {
        var now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(p.userId().toString())
                .claim("tid", p.tenantId().toString())
                .claim("email", p.email())
                .claim("role", p.role().name())
                .claim("tv", tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(props.security().jwtTtl())))
                .signWith(key)
                .compact();
    }

    public Optional<Session> verify(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token).getPayload();
            Integer version = c.get("tv", Integer.class);
            if (version == null) {
                return Optional.empty(); // issued before sessions were revocable
            }
            return Optional.of(new Session(new AdminPrincipal(UUID.fromString(c.getSubject()),
                    UUID.fromString(c.get("tid", String.class)), c.get("email", String.class),
                    AdminPrincipal.Role.valueOf(c.get("role", String.class))), version));
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
