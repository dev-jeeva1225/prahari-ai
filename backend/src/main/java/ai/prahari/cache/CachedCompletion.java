package ai.prahari.cache;

/**
 * What the cache stores for a response: the redacted assistant text and its token counts.
 * Storing this neutral form (instead of raw response JSON) lets one entry serve both
 * streaming and non-streaming callers.
 */
public record CachedCompletion(String content, String finishReason, int promptTokens, int completionTokens,
                               String upstreamModel) {
}
