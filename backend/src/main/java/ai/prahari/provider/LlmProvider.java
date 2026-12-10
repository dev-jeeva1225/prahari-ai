package ai.prahari.provider;

import tools.jackson.databind.node.ObjectNode;

/**
 * One upstream LLM API. Implementations speak the OpenAI chat-completions shape, so the
 * gateway forwards the caller's request almost unchanged (only {@code model} is rewritten).
 */
public interface LlmProvider {

    String name();

    /** Non-streaming call. Throws {@link ProviderException} on failure. */
    ProviderResponse chat(ObjectNode body, CallOptions options);

    /**
     * Streaming call. Returns once the upstream accepted the request (HTTP headers received);
     * chunks are then pulled from the returned stream. Throws {@link ProviderException} if the
     * upstream rejects the request before streaming starts.
     */
    ProviderStream stream(ObjectNode body, CallOptions options);
}
