package ai.prahari.ratelimit;

import java.time.Duration;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Token-bucket rate limiter stored in PostgreSQL.
 *
 * <p>Each bucket refills continuously at {@code capacity / 60} tokens per second. Taking tokens
 * is a single {@code INSERT ... ON CONFLICT DO UPDATE ... WHERE} statement: refill, check and
 * consume happen atomically under the row lock, so concurrent requests on any number of
 * gateway instances can never overdraw a bucket. No Redis is needed at this scale.
 */
@Service
public class RateLimiter {

    private final JdbcClient jdbc;

    public RateLimiter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Tries to take {@code cost} tokens from a bucket that holds {@code perMinute} tokens.
     *
     * @return empty when allowed, otherwise how long until enough tokens are available
     */
    public Optional<Duration> tryAcquire(String bucketKey, int perMinute, int cost) {
        return tryAcquire(bucketKey, perMinute, perMinute / 60.0, cost);
    }

    /** General form: a bucket of {@code capacity} tokens refilling at {@code ratePerSecond}. */
    public Optional<Duration> tryAcquire(String bucketKey, double capacity, double ratePerSecond, int cost) {
        if (cost < 0) {
            throw new IllegalArgumentException("cost must not be negative");
        }
        if (cost > capacity) {
            return Optional.of(Duration.ofSeconds(60));
        }
        Optional<Double> remaining = jdbc.sql("""
                INSERT INTO rate_limit_buckets AS b (bucket_key, tokens, updated_at)
                VALUES (:key, :capacity - :cost, clock_timestamp())
                ON CONFLICT (bucket_key) DO UPDATE
                SET tokens = LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM (clock_timestamp() - b.updated_at)) * :rate) - :cost,
                    updated_at = clock_timestamp()
                WHERE LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM (clock_timestamp() - b.updated_at)) * :rate) >= :cost
                RETURNING tokens""")
                .param("key", bucketKey)
                .param("capacity", capacity)
                .param("cost", (double) cost)
                .param("rate", ratePerSecond)
                .query(Double.class)
                .optional();
        if (remaining.isPresent()) {
            return Optional.empty();
        }
        return Optional.of(waitFor(cost, available(bucketKey, capacity, ratePerSecond), ratePerSecond));
    }

    /**
     * Checks a {@code perMinute} bucket without taking tokens: empty when at least one token is
     * available, otherwise how long until one is. Used to count only failures (for example wrong
     * passwords) while still refusing further attempts once the bucket is empty.
     */
    public Optional<Duration> peek(String bucketKey, int perMinute) {
        double rate = perMinute / 60.0;
        double available = available(bucketKey, perMinute, rate);
        return available >= 1 ? Optional.empty() : Optional.of(waitFor(1, available, rate));
    }

    private double available(String bucketKey, double capacity, double ratePerSecond) {
        return jdbc.sql("""
                SELECT LEAST(:capacity, tokens + EXTRACT(EPOCH FROM (clock_timestamp() - updated_at)) * :rate)
                FROM rate_limit_buckets WHERE bucket_key = :key""")
                .param("key", bucketKey)
                .param("capacity", capacity)
                .param("rate", ratePerSecond)
                .query(Double.class)
                .optional()
                .orElse(capacity);
    }

    private static Duration waitFor(int cost, double available, double ratePerSecond) {
        double seconds = Math.max(1.0, (cost - available) / ratePerSecond);
        return Duration.ofSeconds((long) Math.ceil(seconds));
    }
}
