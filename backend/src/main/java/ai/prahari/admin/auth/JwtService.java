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

    public String issue(AdminPrincipal p) {
        var now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(p.userId().toString())
                .claim("tid", p.tenantId().toString())
                .claim("email", p.email())
                .claim("role", p.role().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(props.security().jwtTtl())))
                .signWith(key)
                .compact();
    }

    public Optional<AdminPrincipal> verify(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token).getPayload();
            return Optional.of(new AdminPrincipal(UUID.fromString(c.getSubject()),
                    UUID.fromString(c.get("tid", String.class)), c.get("email", String.class),
                    AdminPrincipal.Role.valueOf(c.get("role", String.class))));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
