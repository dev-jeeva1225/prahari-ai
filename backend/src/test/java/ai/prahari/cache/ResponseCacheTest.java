package ai.prahari.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ai.prahari.embedding.EmbeddingProvider;
import ai.prahari.embedding.HashingEmbeddingProvider;
import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.Policy;

class ResponseCacheTest {

    private final CacheRepository repository = mock(CacheRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UUID tenant = UUID.randomUUID();
    private final Policy policy = new Policy(UUID.randomUUID(), tenant, "p", Policy.PiiMode.REDACT,
            EnumSet.allOf(PiiType.class), true, true, 0.9, 3600, Set.of(), 60, 1000, true, List.of());

    private static CacheKeys.Keys keys(String prompt) {
        return new CacheKeys.Keys("scope", "exact-" + prompt, prompt);
    }

    private static CacheRepository.Entry entry(String prompt, String answer, double similarity) {
        return new CacheRepository.Entry(UUID.randomUUID(), EntityFingerprint.of(prompt), prompt,
                new CachedCompletion(answer, "stop", 5, 5, "m"), similarity);
    }

    @Test
    void emojiOnlyPromptNeverGetsASemanticHit() {
        ResponseCache cache = new ResponseCache(repository, new HashingEmbeddingProvider(), clock);
        when(repository.findExact(any(), anyString(), any())).thenReturn(Optional.empty());

        var lookup = cache.lookup(tenant, policy, keys("👍"));

        assertThat(lookup.outcome()).isEqualTo(ResponseCache.Outcome.MISS);
        assertThat(lookup.embedding()).isNull();
        verify(repository, never()).findNearest(any(), anyString(), anyString(), any(), any(), anyInt());
    }

    @Test
    void nanSimilarityIsAMiss() {
        ResponseCache cache = new ResponseCache(repository, new HashingEmbeddingProvider(), clock);
        when(repository.findExact(any(), anyString(), any())).thenReturn(Optional.empty());
        when(repository.findNearest(any(), anyString(), anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(entry("how do I reset my password", "Open settings.", Double.NaN)));

        assertThat(cache.lookup(tenant, policy, keys("how do I reset my password")).hit()).isFalse();
    }

    @Test
    void swappedModifierIsRefusedEvenWithEqualFingerprints() {
        ResponseCache cache = new ResponseCache(repository, new HashingEmbeddingProvider(), clock);
        when(repository.findExact(any(), anyString(), any())).thenReturn(Optional.empty());
        when(repository.findNearest(any(), anyString(), anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(entry("what is the shipping policy?", "Orders ship in 2 days.", 0.95)));

        var lookup = cache.lookup(tenant, policy, keys("what is the return policy?"));

        assertThat(lookup.outcome()).isEqualTo(ResponseCache.Outcome.GUARD_BLOCKED);
    }

    @Test
    void promptsLongerThanTheModelInputUseExactMatchingOnly() {
        EmbeddingProvider truncating = mock(EmbeddingProvider.class);
        when(truncating.truncates(anyString())).thenReturn(true);
        when(truncating.name()).thenReturn("test");
        ResponseCache cache = new ResponseCache(repository, truncating, clock);
        when(repository.findExact(any(), anyString(), any())).thenReturn(Optional.empty());

        var keys = keys("long document ... what is the refund timeline?");
        var lookup = cache.lookup(tenant, policy, keys);
        cache.store(tenant, null, policy, "prahari/fast", keys, lookup, new CachedCompletion("x", "stop", 1, 1, "m"));

        assertThat(lookup.outcome()).isEqualTo(ResponseCache.Outcome.MISS);
        verify(truncating, never()).embed(anyString());
        verify(repository).insert(any(), eq(tenant), isNull(), eq("scope"), anyString(), isNull(), isNull(),
                anyString(), anyString(), any(), eq("prahari/fast"), any());
    }

    @Test
    void storedVectorsAreTaggedWithTheirModel() {
        ResponseCache cache = new ResponseCache(repository, new HashingEmbeddingProvider(), clock);
        when(repository.findExact(any(), anyString(), any())).thenReturn(Optional.empty());
        when(repository.findNearest(any(), anyString(), anyString(), any(), any(), anyInt())).thenReturn(List.of());

        var keys = keys("how do I reset my password");
        var lookup = cache.lookup(tenant, policy, keys);
        cache.store(tenant, null, policy, "prahari/fast", keys, lookup, new CachedCompletion("x", "stop", 1, 1, "m"));

        verify(repository).findNearest(eq(tenant), eq("scope"), eq("hashing"), any(), any(), anyInt());
        verify(repository).insert(any(), eq(tenant), isNull(), eq("scope"), anyString(), any(float[].class),
                eq("hashing"), anyString(), anyString(), any(), eq("prahari/fast"), any());
    }
}
