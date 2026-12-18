package ai.prahari.guard;

import java.util.List;

/**
 * A policy's output guard: phrases the model must never say to the user, and what happens when it
 * does. {@link Action#MASK} replaces each phrase with {@link #MASK}; {@link Action#REPLACE} swaps
 * the whole reply for {@link #replacementText()}.
 */
public record OutputRules(List<String> bannedTerms, Action action, String replacement) {

    /** No banned phrases: the guard does nothing. */
    public static final OutputRules NONE = new OutputRules(List.of(), Action.MASK, null);

    /** What a masked phrase becomes. Not a placeholder, so it is never restored. */
    public static final String MASK = "[REMOVED]";

    /** Sent when a policy chooses {@link Action#REPLACE} without writing its own answer. */
    public static final String DEFAULT_REPLACEMENT = "Sorry, I can't help with that here. Please contact support.";

    public enum Action {
        MASK, REPLACE
    }

    public OutputRules {
        bannedTerms = bannedTerms == null ? List.of() : List.copyOf(bannedTerms);
        action = action == null ? Action.MASK : action;
        replacement = replacement == null || replacement.isBlank() ? null : replacement.strip();
    }

    public boolean active() {
        return !bannedTerms.isEmpty();
    }

    public String replacementText() {
        return replacement != null ? replacement : DEFAULT_REPLACEMENT;
    }
}
