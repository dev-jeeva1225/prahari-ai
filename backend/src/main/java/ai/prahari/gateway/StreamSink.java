package ai.prahari.gateway;

import java.util.Map;

import tools.jackson.databind.node.ObjectNode;

/** Where a streaming response is written (an HTTP response, or a collector in tests and the demo). */
public interface StreamSink {

    /** Commits the response with these headers. Nothing can be retried after this. */
    void begin(Map<String, String> headers);

    void chunk(ObjectNode chunk);

    /** Sends an error event after the stream has started (the status code is already 200). */
    void error(String type, String code, String message);

    void done();
}
