package ai.prahari.gateway;

import java.util.Map;

import tools.jackson.databind.node.ObjectNode;

/** A completed non-streaming response plus the {@code x-prahari-*} headers describing it. */
public record GatewayResult(ObjectNode body, Map<String, String> headers) {
}
