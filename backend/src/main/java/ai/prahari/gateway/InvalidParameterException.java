package ai.prahari.gateway;

import ai.prahari.common.GatewayException;

/** A 400 that names the offending request parameter in the OpenAI error envelope's {@code param}. */
public class InvalidParameterException extends GatewayException {

    private final String param;

    public InvalidParameterException(String param, String message) {
        super(400, "invalid_request_error", "invalid_request", message);
        this.param = param;
    }

    public String param() {
        return param;
    }
}
