package ai.prahari.ask;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExcerptsTest {

    @Test
    void shortTextIsReturnedWholeAsPlainText() {
        assertThat(Excerpts.of("**Bold** and `code` with a [link](https://x).", "anything"))
                .isEqualTo("Bold and code with a link.");
    }

    @Test
    void longTextStartsNearTheFirstQuestionWord() {
        String filler = "Lorem ipsum dolor sit amet. ".repeat(30);
        String text = filler + "The token bucket refills every second. " + filler;
        String excerpt = Excerpts.of(text, "How does the bucket refill?");
        assertThat(excerpt).startsWith("…").endsWith("…").contains("token bucket refills");
        assertThat(excerpt.length()).isLessThanOrEqualTo(Excerpts.LENGTH + 2);
    }

    @Test
    void withoutAMatchTheExcerptStartsAtTheBeginning() {
        String text = "First words here. " + "More text follows. ".repeat(40);
        assertThat(Excerpts.of(text, "zebra")).startsWith("First words here.").endsWith("…");
    }

    @Test
    void markdownTablesAndFencesBecomePlainText() {
        String md = "| Header | Meaning |\n|---|---|\n| `x-prahari-cache` | hit or miss |\n\n```bash\nrun it\n```";
        assertThat(Markdown.plain(md)).isEqualTo("Header Meaning x-prahari-cache hit or miss run it");
    }
}
