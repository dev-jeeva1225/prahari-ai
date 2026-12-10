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
        Bootstrap bootstrap) {

    public PrahariProperties {
        providers = providers == null ? Map.of() : providers;
        routes = routes == null ? Map.of() : new LinkedHashMap<>(routes);
    }

    public record Security(String keyPepper, String jwtSecret, Duration jwtTtl, boolean secureCookies) {
    }

    public record Cache(double eligibleMaxTemperature) {
    }

    public record Embedding(String provider, String resourceCacheDir, String modelDir) {
    }

    public record ProviderSettings(boolean enabled, String baseUrl, String apiKey) {
    }

    /** One hop in a model alias's fallback chain. */
    public record RouteTarget(String provider, String model) {
    }

    public record Demo(boolean enabled, int realCallsPerDay, int retentionDays) {
    }

    public record Bootstrap(String adminEmail, String adminPassword, boolean printDevKey) {
    }
}
