package ai.prahari.ask;

import java.util.regex.Pattern;

/** Turns chunk Markdown into plain text for indexing and excerpts. */
final class Markdown {

    private static final Pattern FENCE = Pattern.compile("(?m)^\\s*(```|~~~).*$");
    private static final Pattern TABLE_RULE = Pattern.compile("(?m)^\\s*\\|?[\\s:|-]+\\|[\\s:|-]*$");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern EMPHASIS = Pattern.compile("\\*\\*|__|`");
    private static final Pattern LIST_MARK = Pattern.compile("(?m)^\\s*(?:[-*+]|\\d+\\.)\\s+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private Markdown() {
    }

    static String plain(String markdown) {
        String s = FENCE.matcher(markdown).replaceAll(" ");
        s = TABLE_RULE.matcher(s).replaceAll(" ");
        s = LINK.matcher(s).replaceAll("$1");
        s = EMPHASIS.matcher(s).replaceAll("");
        s = LIST_MARK.matcher(s).replaceAll("");
        s = s.replace('|', ' ');
        return SPACES.matcher(s).replaceAll(" ").strip();
    }
}
