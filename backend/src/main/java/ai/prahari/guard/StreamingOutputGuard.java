package ai.prahari.guard;

import java.util.regex.Matcher;

/**
 * Applies the output guard to a token stream. A phrase can be split across chunks ("guaran" then
 * "teed returns"), so the last {@link OutputGuard#maxMatchLength()} characters are held back until
 * the next chunk shows whether they complete a phrase, plus {@link OutputGuard#LOOKAHEAD} characters
 * for the checks after a match. One emitted character is kept as context, so the whole-word check
 * still works at a chunk boundary. The text it emits is the same as running
 * {@link OutputGuard#apply} on the whole reply, however the reply was split.
 *
 * <p>With {@link OutputRules.Action#MASK} each phrase is replaced as it completes. With
 * {@link OutputRules.Action#REPLACE} the text before the first phrase has already gone out; the
 * guard then emits nothing more and reports {@link #tripped()}, and the caller ends the reply.
 */
public final class StreamingOutputGuard {

    private final OutputGuard guard;
    private final OutputRules.Action action;
    private final StringBuilder pending = new StringBuilder();
    /** The last character already emitted, for the whole-word check; 0 at the start. */
    private char before;
    private boolean tripped;
    private int hits;

    StreamingOutputGuard(OutputGuard guard, OutputRules.Action action) {
        this.guard = guard;
        this.action = action;
    }

    /** Accepts the next chunk and returns the text that is safe to emit now (may be empty). */
    public String push(String chunk) {
        if (tripped || chunk == null || chunk.isEmpty()) {
            return "";
        }
        pending.append(chunk);
        return drain(false);
    }

    /** Emits whatever is still held back. Call once when the stream ends. */
    public String flush() {
        return tripped ? "" : drain(true);
    }

    /** True once a phrase was found under {@link OutputRules.Action#REPLACE}. */
    public boolean tripped() {
        return tripped;
    }

    /** Phrases found so far. */
    public int hits() {
        return hits;
    }

    private String drain(boolean end) {
        int holdFrom = end ? pending.length() : Math.max(0, pending.length() - guard.maxMatchLength() - OutputGuard.LOOKAHEAD + 1);
        if (holdFrom > 0 && !end && Character.isHighSurrogate(pending.charAt(holdFrom - 1))) {
            holdFrom--; // never split an emoji or other surrogate pair across two chunks
        }
        if (holdFrom == 0) {
            return "";
        }
        int offset = before == 0 ? 0 : 1;
        String text = before == 0 ? pending.toString() : before + pending.toString();
        Matcher m = guard.matcher(text);
        // Matches may not start in the context character, but the look-behind still sees it.
        m.region(offset, text.length()).useTransparentBounds(true).useAnchoringBounds(false);

        StringBuilder out = new StringBuilder();
        int cursor = 0;
        int emitEnd = holdFrom;
        // A match that starts before holdFrom is final: it is at most maxMatchLength long, and enough
        // characters follow it for the whole-word and placeholder checks.
        while (m.find() && m.start() - offset < emitEnd) {
            int start = m.start() - offset;
            int stop = m.end() - offset;
            hits++;
            if (action == OutputRules.Action.REPLACE) {
                tripped = true;
                out.append(pending, cursor, start);
                pending.setLength(0);
                return out.toString();
            }
            out.append(pending, cursor, start).append(OutputRules.MASK);
            cursor = stop;
            emitEnd = Math.max(emitEnd, stop);
        }
        if (cursor < emitEnd) {
            out.append(pending, cursor, emitEnd);
        }
        before = pending.charAt(emitEnd - 1);
        pending.delete(0, emitEnd);
        return out.toString();
    }
}
