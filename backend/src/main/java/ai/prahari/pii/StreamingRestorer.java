package ai.prahari.pii;

import java.util.regex.Pattern;

/**
 * Restores placeholders in a token stream. A placeholder can be split across chunks
 * ("... [AAD" then "HAAR_1] ..."), so any tail that could still become a placeholder is held
 * back until the next chunk resolves it. The hold-back is bounded by the longest placeholder,
 * so latency added to the stream is at most a few characters.
 */
public final class StreamingRestorer {

    /** A possible incomplete placeholder at the end of the buffer. */
    private static final Pattern PARTIAL = Pattern.compile("\\[[A-Z]{0,7}(?:_\\d{0,6})?$");

    private final RedactionSession session;
    private final boolean json;
    private final StringBuilder pending = new StringBuilder();

    StreamingRestorer(RedactionSession session, boolean json) {
        this.session = session;
        this.json = json;
    }

    /** Accepts the next chunk and returns the text that is safe to emit now (may be empty). */
    public String push(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        pending.append(chunk);
        int holdFrom = holdBackStart();
        String ready = pending.substring(0, holdFrom);
        pending.delete(0, holdFrom);
        return session.restore(ready, json);
    }

    /** Emits whatever is still held back. Call once when the stream ends. */
    public String flush() {
        String rest = pending.toString();
        pending.setLength(0);
        return session.restore(rest, json);
    }

    private int holdBackStart() {
        int lastOpen = pending.lastIndexOf("[");
        if (lastOpen < 0) {
            return pending.length();
        }
        String tail = pending.substring(lastOpen);
        if (tail.length() < RedactionSession.MAX_PLACEHOLDER_LENGTH && PARTIAL.matcher(tail).matches()) {
            return lastOpen;
        }
        return pending.length();
    }
}
