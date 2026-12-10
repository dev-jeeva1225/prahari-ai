package ai.prahari.provider;

import tools.jackson.databind.node.ObjectNode;

/** A complete (non-streaming) chat completion from a provider. */
public record ProviderResponse(ObjectNode body, Usage usage) {
}
