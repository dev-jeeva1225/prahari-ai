package ai.prahari.ask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class AskServiceTest {

    private static final List<AskService.Source> SOURCES = IntStream.rangeClosed(1, 4)
            .mapToObj(n -> new AskService.Source(n, "docs/X.md", "X", List.of("S" + n), "s" + n, "excerpt"))
            .toList();
    private static final AskService.Trace TRACE = new AskService.Trace("req_1", "miss", "gemini", 900);

    private static AskService.Answer interpret(String reply) {
        return AskService.interpret("q", reply, SOURCES, TRACE);
    }

    @Test
    void keepsValidCitationsAndListsThemOnce() {
        AskService.Answer a = interpret("Keys are hashed [1]. Lookups use a prefix [3][1].");
        assertThat(a.reason()).isNull();
        assertThat(a.answer()).isEqualTo("Keys are hashed [1]. Lookups use a prefix [3][1].");
        assertThat(a.cited()).containsExactly(1, 3);
        assertThat(a.trace()).isEqualTo(TRACE);
    }

    @Test
    void dropsNumbersThatNameNoSource() {
        AskService.Answer a = interpret("Cached for 24 h [2, 7]. Purged nightly [9].");
        assertThat(a.answer()).isEqualTo("Cached for 24 h [2]. Purged nightly.");
        assertThat(a.cited()).containsExactly(2);
    }

    @Test
    void notInDocsInAnySpellingIsNoAnswer() {
        for (String reply : List.of("NOT_IN_DOCS", "not in docs", "  NOT_IN_DOCS.  ", "", "Not in the docs.", "**NOT_IN_DOCS**")) {
            AskService.Answer a = interpret(reply);
            assertThat(a.reason()).as(reply).isEqualTo(AskService.NoAnswer.NOT_IN_DOCS);
            assertThat(a.answer()).isNull();
            assertThat(a.sources()).hasSize(4);
        }
        assertThat(interpret(null).reason()).isEqualTo(AskService.NoAnswer.NOT_IN_DOCS);
    }

    @Test
    void anAnswerThatMentionsTheDocsInPassingIsStillAnAnswer() {
        AskService.Answer a = interpret("Names are not detected [1]; that is not in docs scope yet, see NOT_IN_DOCS [2].");
        assertThat(a.reason()).isNull();
        assertThat(a.cited()).containsExactly(1, 2);
    }

    @Test
    void spacingInsideTheAnswerIsKept() {
        AskService.Answer a = interpret("Run `a ; b` first [1] [5].");
        assertThat(a.answer()).isEqualTo("Run `a ; b` first [1].");
    }

    @Test
    void anAnswerWithoutAValidCitationIsNotShown() {
        assertThat(interpret("The threshold is 0.90.").reason()).isEqualTo(AskService.NoAnswer.UNCITED);
        assertThat(interpret("The threshold is 0.90 [12].").reason()).isEqualTo(AskService.NoAnswer.UNCITED);
    }

    @Test
    void placeholdersAndOtherBracketsAreNotCitations() {
        AskService.Answer a = interpret("The model sees [AADHAAR_1] instead [1]. Arrays look like [a, b].");
        assertThat(a.cited()).containsExactly(1);
        assertThat(a.answer()).contains("[AADHAAR_1]", "[a, b]");
    }

    @Test
    void acceptsCornerBracketCitationsAndShowsThemAsSquareOnes() {
        AskService.Answer a = interpret("The limit is **200**【1】. It is fixed【2†docs/X.md】, see【3, 9】.");
        assertThat(a.reason()).isNull();
        assertThat(a.answer()).isEqualTo("The limit is **200**[1]. It is fixed[2], see[3].");
        assertThat(a.cited()).containsExactly(1, 2, 3);
    }

    @Test
    void codeIsNeverReadAsCitations() {
        String reply = """
                Read it with `reply.choices[0]` [2].

                ```python
                print(reply.choices[0].message.content, rows[1])
                ```""";
        AskService.Answer a = interpret(reply);
        assertThat(a.answer()).isEqualTo(reply);
        assertThat(a.cited()).containsExactly(2);
        // A number that appears only in code is not a source, also when the block was cut off.
        assertThat(interpret("```python\nrows[1]").reason()).isEqualTo(AskService.NoAnswer.UNCITED);
    }
}
