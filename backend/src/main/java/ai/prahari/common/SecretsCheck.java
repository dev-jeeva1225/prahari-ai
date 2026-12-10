package ai.prahari.common;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a production instance with missing or publicly known secrets.
 *
 * <p>The JWT secret signs dashboard sessions and the pepper protects API-key hashes. The repository
 * ships development defaults so the app runs out of the box; anyone who has read the repository
 * knows them, so a production instance using them would let anyone forge an owner session.
 * {@code prahari.security.secure-cookies=true} (set on Render) marks a production instance: there,
 * weak secrets stop startup. Locally they only log a warning.
 */
@Component
public class SecretsCheck {

    private static final Logger log = LoggerFactory.getLogger(SecretsCheck.class);
    static final int MIN_BYTES = 32;

    /** Development defaults shipped in application.yml, docker-compose and .env.example. */
    private static final Set<String> KNOWN_DEFAULTS = Set.of(
            "local-dev-pepper-change-me",
            "local-dev-jwt-secret-change-me-at-least-32-bytes",
            "change-me-to-a-long-random-string",
            "change-me-to-at-least-32-random-bytes");

    public SecretsCheck(PrahariProperties props) {
        List<String> problems = problems(props.security());
        if (problems.isEmpty()) {
            return;
        }
        if (props.security().secureCookies()) {
            throw new IllegalStateException("Refusing to start with weak secrets: " + String.join("; ", problems)
                    + ". Set PRAHARI_SECURITY_JWT_SECRET and PRAHARI_SECURITY_KEY_PEPPER to different random"
                    + " values of at least 32 bytes (e.g. `openssl rand -base64 48`).");
        }
        log.warn("Development secrets in use ({}). Never deploy with these values.", String.join("; ", problems));
    }

    static List<String> problems(PrahariProperties.Security security) {
        List<String> problems = new ArrayList<>();
        check("jwt-secret", security.jwtSecret(), problems);
        check("key-pepper", security.keyPepper(), problems);
        if (security.jwtSecret() != null && security.jwtSecret().equals(security.keyPepper())) {
            problems.add("jwt-secret and key-pepper are the same value");
        }
        return problems;
    }

    private static void check(String name, String value, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add(name + " is not set");
        } else if (KNOWN_DEFAULTS.contains(value) || value.toLowerCase(Locale.ROOT).contains("change-me")) {
            problems.add(name + " is a published development default");
        } else if (value.getBytes(StandardCharsets.UTF_8).length < MIN_BYTES) {
            problems.add(name + " is shorter than " + MIN_BYTES + " bytes");
        }
    }
}
