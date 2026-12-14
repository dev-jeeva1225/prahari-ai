package ai.prahari.common;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All gateway configuration in one typed object, bound from the {@code prahari.*} keys.
 */
@ConfigurationProperties(prefix = "prahari")
public record PrahariProperties(
        long maxRequestBytes,
        int maxMessages,
        double inrPerUsd,
        Security security,
        Cache cache,
        Embedding embedding,
        Map<String, ProviderSettings> providers,
        Map<String, List<RouteTarget>> routes,
        Demo demo,
        Ask ask,
        Bootstrap bootstrap) {

    public PrahariProperties {
        providers = providers == null ? Map.of() : providers;
        routes = routes == null ? Map.of() : new LinkedHashMap<>(routes);
        ask = ask == null ? new Ask(false, null, 0) : ask;
    }

    public record Security(String keyPepper, String jwtSecret, Duration jwtTtl, boolean secureCookies) {
    }

    public record Cache(double eligibleMaxTemperature) {
    }

    public record Embedding(String provider, String modelDir) {
    }

    public record ProviderSettings(boolean enabled, String baseUrl, String apiKey) {
    }

    /** One hop in a model alias's fallback chain. */
    public record RouteTarget(String provider, String model) {
    }

    public record Demo(boolean enabled, int realCallsPerDay, int retentionDays) {
    }

    /**
     * Ask Prahari, the documentation assistant.
     *
     * @param model         model alias for written answers; without a real provider behind it the
     *                      assistant only searches
     * @param answersPerDay written answers per day across all visitors; searches are not counted
     */
    public record Ask(boolean enabled, String model, int answersPerDay) {
    }

    public record Bootstrap(String adminEmail, String adminPassword, boolean printDevKey) {
    }
}
