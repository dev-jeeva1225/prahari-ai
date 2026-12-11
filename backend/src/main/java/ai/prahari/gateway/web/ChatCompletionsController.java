package ai.prahari.gateway.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.common.GatewayException;
import ai.prahari.common.Ids;
import ai.prahari.common.PrahariProperties;
import ai.prahari.gateway.ClientOptions;
import ai.prahari.gateway.GatewayContext;
import ai.prahari.gateway.GatewayResult;
import ai.prahari.gateway.GatewayService;
import ai.prahari.provider.RoutingService;
import ai.prahari.tenancy.ApiKeyPrincipal;
import ai.prahari.tenancy.ApiKeyService;
import ai.prahari.tenancy.Policy;

/**
 * The OpenAI-compatible surface. Point any OpenAI SDK at {@code https://<host>/v1} with a
 * Prahari key and it works unchanged.
 */
@RestController
public class ChatCompletionsController {

    private final GatewayService gateway;
    private final ApiKeyService apiKeys;
    private final RoutingService routing;
    private final ObjectMapper mapper;
    private final PrahariProperties props;

    public ChatCompletionsController(GatewayService gateway, ApiKeyService apiKeys, RoutingService routing,
                                     ObjectMapper mapper, PrahariProperties props) {
        this.gateway = gateway;
        this.apiKeys = apiKeys;
        this.routing = routing;
        this.mapper = mapper;
        this.props = props;
    }

    @PostMapping(path = "/v1/chat/completions")
    public void chatCompletions(HttpServletRequest request,
                                @RequestHeader(value = "Authorization", required = false) String authorization,
                                @RequestHeader(value = "x-prahari-cache-control", required = false) String cacheControl,
                                @RequestHeader(value = "x-prahari-pii-mode", required = false) String piiMode,
                                @RequestHeader(value = "x-prahari-show-redacted", required = false) String showRedacted,
                                HttpServletResponse response) throws IOException {
        String requestId = Ids.newRequestId();
        MDC.put("request_id", requestId);
        response.setHeader("x-prahari-request-id", requestId);
        try {
            GatewayContext ctx = new GatewayContext(requestId, GatewayContext.Overrides.NONE);
            // Authenticate before reading the body: unauthenticated callers cost no memory and learn nothing.
            ApiKeyPrincipal principal = ctx.time("auth", () -> apiKeys.authenticate(bearer(authorization)));
            ObjectNode body = parse(readBody(request));
            ClientOptions client = new ClientOptions(
                    cacheControl != null && cacheControl.toLowerCase(Locale.ROOT).contains("no-store"),
                    parsePiiMode(piiMode),
                    "true".equalsIgnoreCase(showRedacted == null ? null : showRedacted.trim()));
            GatewayResult result = gateway.handle(ctx, null, principal, body, client,
                    new ServletStreamSink(response, mapper));
            if (result != null) {
                result.headers().forEach(response::setHeader);
                response.setStatus(200);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                byte[] json = mapper.writeValueAsBytes(result.body());
                response.setContentLength(json.length);
                response.getOutputStream().write(json);
            }
        } finally {
            MDC.remove("request_id");
        }
    }

    @GetMapping(path = "/v1/models", produces = MediaType.APPLICATION_JSON_VALUE)
    public ObjectNode models(@RequestHeader(value = "Authorization", required = false) String authorization) {
        ApiKeyPrincipal principal = apiKeys.authenticate(bearer(authorization));
        ObjectNode out = mapper.createObjectNode();
        out.put("object", "list");
        ArrayNode data = out.putArray("data");
        for (String alias : routing.aliases()) {
            if (principal.policy().allowsModel(alias)) {
                ObjectNode m = data.addObject();
                m.put("id", alias);
                m.put("object", "model");
                m.put("created", 0);
                m.put("owned_by", "prahari");
            }
        }
        return out;
    }

    /**
     * Reads at most {@code maxRequestBytes + 1} bytes, so an oversized body is rejected without being
     * buffered whole, whether or not it declares a Content-Length.
     */
    private byte[] readBody(HttpServletRequest request) throws IOException {
        long max = props.maxRequestBytes();
        if (request.getContentLengthLong() > max) {
            throw tooLarge();
        }
        byte[] raw;
        try (InputStream in = request.getInputStream()) {
            raw = in.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
        }
        if (raw.length > max) {
            throw tooLarge();
        }
        return raw;
    }

    private GatewayException tooLarge() {
        return new GatewayException(413, "invalid_request_error", "request_too_large",
                "Request body exceeds " + props.maxRequestBytes() + " bytes.");
    }

    private ObjectNode parse(byte[] raw) {
        if (raw.length == 0) {
            throw GatewayException.invalidRequest("Request body is required.");
        }
        try {
            JsonNode node = mapper.readTree(raw);
            if (node instanceof ObjectNode object) {
                return object;
            }
        } catch (JacksonException e) {
            throw GatewayException.invalidRequest("Request body is not valid JSON.");
        }
        throw GatewayException.invalidRequest("Request body must be a JSON object.");
    }

    private static String bearer(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw GatewayException.unauthorized("Missing API key. Send 'Authorization: Bearer pk_live_...'.");
        }
        return authorization.substring(7).trim();
    }

    private static Policy.PiiMode parsePiiMode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Policy.PiiMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw GatewayException.invalidRequest("x-prahari-pii-mode must be one of redact, block, allow.");
        }
    }
}
