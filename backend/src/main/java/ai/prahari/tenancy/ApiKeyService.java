package ai.prahari.tenancy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import ai.prahari.common.GatewayException;
import ai.prahari.common.Ids;
import ai.prahari.common.PrahariProperties;

/**
 * Issues and verifies API keys.
 *
 * <p>Format: {@code pk_live_<8-char lookup id><32-char secret>}. Only an HMAC-SHA-256 of the
 * full key (with a server-side pepper) is stored. The first 16 characters are the lookup
 * prefix, so verification is one indexed read plus a constant-time comparison.
 * Verified keys are cached briefly so the hot path does not hit the database every request.
 *
 * <p>Changes that affect a cached key (revoke, policy change) evict it immediately and again after
 * the transaction commits. The second eviction closes a race: a request that reads the row
 * between the first eviction and the commit still sees the old state and would re-cache it.
 * Other gateway instances drop their cached copy within the cache TTL.
 */
@Service
public class ApiKeyService {

    public static final String KEY_PREFIX = "pk_live_";
    static final Duration CACHE_TTL = Duration.ofSeconds(15);
    private static final int LOOKUP_LENGTH = 8;
    private static final int SECRET_LENGTH = 32;
    private static final char[] BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();

    public record IssuedKey(UUID id, String name, String prefix, String plaintext) {
    }

    private final ApiKeyRepository keys;
    private final PolicyRepository policies;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec pepper;
    private final Cache<String, ApiKeyPrincipal> principalCache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(CACHE_TTL)
            .build();

    public ApiKeyService(ApiKeyRepository keys, PolicyRepository policies, Clock clock, PrahariProperties props) {
        this.keys = keys;
        this.policies = policies;
        this.clock = clock;
        this.pepper = new SecretKeySpec(props.security().keyPepper().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    @Transactional
    public IssuedKey issue(UUID tenantId, UUID policyId, String name) {
        policies.findById(tenantId, policyId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown policy " + policyId));
        String plaintext = KEY_PREFIX + randomBase62(LOOKUP_LENGTH) + randomBase62(SECRET_LENGTH);
        String prefix = plaintext.substring(0, KEY_PREFIX.length() + LOOKUP_LENGTH);
        UUID id = Ids.newId();
        keys.insert(id, tenantId, policyId, name, prefix, hash(plaintext));
        return new IssuedKey(id, name, prefix, plaintext);
    }

    /** Verifies a bearer key and returns its principal, or throws a 401 gateway error. */
    public ApiKeyPrincipal authenticate(String presentedKey) {
        if (presentedKey == null || !presentedKey.startsWith(KEY_PREFIX)
                || presentedKey.length() != KEY_PREFIX.length() + LOOKUP_LENGTH + SECRET_LENGTH) {
            throw GatewayException.unauthorized("Invalid API key. Keys start with 'pk_live_'.");
        }
        String presentedHash = hash(presentedKey);
        ApiKeyPrincipal cached = principalCache.getIfPresent(presentedHash);
        if (cached != null) {
            return cached;
        }
        String prefix = presentedKey.substring(0, KEY_PREFIX.length() + LOOKUP_LENGTH);
        ApiKeyRepository.ApiKeyRow row = keys.findByPrefix(prefix)
                .filter(r -> MessageDigest.isEqual(
                        r.keyHash().getBytes(StandardCharsets.US_ASCII),
                        presentedHash.getBytes(StandardCharsets.US_ASCII)))
                .filter(r -> r.usable(clock.instant()))
                .orElseThrow(() -> GatewayException.unauthorized("Invalid or revoked API key."));
        Policy policy = policies.findById(row.tenantId(), row.policyId()).orElseThrow();
        ApiKeyPrincipal principal = new ApiKeyPrincipal(row.id(), row.tenantId(), row.prefix(), row.name(), policy);
        principalCache.put(presentedHash, principal);
        keys.touchLastUsed(row.id());
        return principal;
    }

    /** Builds a principal for an existing key without its plaintext (used by the demo runner). */
    public Optional<ApiKeyPrincipal> principalFor(UUID tenantId, UUID keyId) {
        return keys.findById(tenantId, keyId)
                .filter(r -> r.usable(clock.instant()))
                .flatMap(r -> policies.findById(tenantId, r.policyId())
                        .map(p -> new ApiKeyPrincipal(r.id(), r.tenantId(), r.prefix(), r.name(), p)));
    }

    public List<ApiKeyRepository.ApiKeyRow> list(UUID tenantId) {
        return keys.findAll(tenantId);
    }

    @Transactional
    public boolean revoke(UUID tenantId, UUID keyId) {
        boolean revoked = keys.revoke(tenantId, keyId);
        keys.findById(tenantId, keyId).ifPresent(r -> evictNowAndAfterCommit(r.keyHash()));
        return revoked;
    }

    /** Drops cached principals; called after any key or policy change so it takes effect at once. */
    public void invalidateAll() {
        principalCache.invalidateAll();
        afterCommit(principalCache::invalidateAll);
    }

    private void evictNowAndAfterCommit(String keyHash) {
        principalCache.invalidate(keyHash);
        afterCommit(() -> principalCache.invalidate(keyHash));
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        }
    }

    String hash(String plaintext) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(pepper);
            return HexFormat.of().formatHex(mac.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private String randomBase62(int length) {
        char[] out = new char[length];
        for (int i = 0; i < length; i++) {
            out[i] = BASE62[random.nextInt(BASE62.length)];
        }
        return new String(out);
    }
}
