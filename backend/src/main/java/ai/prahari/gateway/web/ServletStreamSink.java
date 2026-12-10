package ai.prahari.gateway.web;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import ai.prahari.gateway.ClientDisconnectedException;
import ai.prahari.gateway.StreamSink;

/** Writes server-sent events straight to the servlet response, flushing after every chunk. */
final class ServletStreamSink implements StreamSink {

    private static final byte[] DONE = "data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8);

    private final HttpServletResponse response;
    private final ObjectMapper mapper;
    private OutputStream out;

    ServletStreamSink(HttpServletResponse response, ObjectMapper mapper) {
        this.response = response;
        this.mapper = mapper;
    }

    @Override
    public void begin(Map<String, String> headers) {
        response.setStatus(200);
        response.setContentType("text/event-stream");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        headers.forEach(response::setHeader);
        try {
            out = response.getOutputStream();
            response.flushBuffer();
        } catch (IOException e) {
            throw new ClientDisconnectedException(e);
        }
    }

    @Override
    public void chunk(ObjectNode chunk) {
        write(("data: " + mapper.writeValueAsString(chunk) + "\n\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void error(String type, String code, String message) {
        ObjectNode envelope = mapper.createObjectNode();
        ObjectNode error = envelope.putObject("error");
        error.put("message", message);
        error.put("type", type);
        error.put("code", code);
        write(("data: " + mapper.writeValueAsString(envelope) + "\n\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void done() {
        write(DONE);
    }

    private void write(byte[] bytes) {
        try {
            out.write(bytes);
            out.flush();
        } catch (IOException e) {
            throw new ClientDisconnectedException(e);
        }
    }
}
