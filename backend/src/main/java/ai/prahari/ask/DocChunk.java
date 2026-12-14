package ai.prahari.ask;

import java.util.List;

/**
 * One piece of Prahari's documentation, as written by {@code scripts/build-docs-bundle.py}.
 *
 * @param id       stable hash of the file, headings and text
 * @param path     repository path of the source file, such as {@code docs/ARCHITECTURE.md}
 * @param title    the file's top heading
 * @param headings headings below the title, outermost first (empty for text before the first one)
 * @param anchor   GitHub anchor of the closest heading, for links
 * @param text     the chunk's Markdown
 */
public record DocChunk(String id, String path, String title, List<String> headings, String anchor, String text) {

    public DocChunk {
        headings = List.copyOf(headings);
    }

    /** Where the chunk sits, for people: "Title › Heading › Subheading". */
    public String section() {
        return headings.isEmpty() ? title : title + " › " + String.join(" › ", headings);
    }

    /** What the embedding model reads. It sees only the first 128 tokens, so the headings go first. */
    String embeddingText() {
        return section() + ". " + Markdown.plain(text);
    }

}
