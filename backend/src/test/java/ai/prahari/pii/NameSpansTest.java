package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class NameSpansTest {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+|\\S");

    /** Splits like the tokenizer's pre-tokenizer and marks the listed words as person words. */
    private static List<NameSpans.Word> words(String text, String... personWords) {
        List<String> person = List.of(personWords);
        List<NameSpans.Word> out = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            out.add(new NameSpans.Word(m.start(), m.end(), person.contains(m.group())));
        }
        return out;
    }

    private static List<String> names(String text, String... personWords) {
        return NameSpans.spans(text, words(text, personWords)).stream()
                .map(s -> text.substring(s.start(), s.end()))
                .toList();
    }

    @Test
    void lowercaseTextIsCapitalisedForTheModelOnly() {
        assertThat(NameSpans.truecase("mera naam rahul hai")).isEqualTo("Mera Naam Rahul Hai");
        assertThat(NameSpans.truecase("I met ravi")).isEqualTo("I met ravi");
        String mixed = "naam: àrjun-kumar 2x";
        assertThat(NameSpans.truecase(mixed)).hasSameSizeAs(mixed).isEqualTo("Naam: Àrjun-Kumar 2x");
    }

    @Test
    void neighbouringNameWordsJoinAcrossSpacesAndDots() {
        assertThat(names("Payment from S. P. Balasubramaniam is late", "S", "P", "Balasubramaniam"))
                .containsExactly("S. P. Balasubramaniam");
        assertThat(names("Ravi Kumar, Priya", "Ravi", "Kumar", "Priya")).containsExactly("Ravi Kumar", "Priya");
    }

    @Test
    void honorificsGreetingsAndHinglishParticlesAreTrimmed() {
        assertThat(names("Shri Ram Prasad Yadav applied", "Shri", "Ram", "Prasad", "Yadav"))
                .containsExactly("Ram Prasad Yadav");
        assertThat(names("Hello Mr. Naveen Chandra", "Hello", "Mr", "Naveen", "Chandra"))
                .containsExactly("Naveen Chandra");
        assertThat(names("Mera naam Rahul ji hai", "Rahul", "ji", "hai")).containsExactly("Rahul");
    }

    @Test
    void possessiveAndFullStopAreTrimmedButAnInitialKeepsItsDot() {
        assertThat(names("This is Anjali's EMI", "Anjali", "'", "s")).containsExactly("Anjali");
        assertThat(names("Thanks, Ravi.", "Ravi", ".")).containsExactly("Ravi");
        assertThat(names("Signed by Srinivasan K.", "Srinivasan", "K", ".")).containsExactly("Srinivasan K.");
    }

    @Test
    void shortSpansAndKnownNonNamesAreDropped() {
        assertThat(names("Dear Sir, A wrote", "Sir", "A")).isEmpty();
        assertThat(names("mera account", "mera")).isEmpty();
    }

    @Test
    void wordsMayArriveOutOfOrder() {
        String text = "Ravi Kumar";
        List<NameSpans.Word> reversed = new ArrayList<>(words(text, "Ravi", "Kumar"));
        java.util.Collections.reverse(reversed);
        assertThat(NameSpans.spans(text, reversed)).containsExactly(new NameFinder.Span(0, 10));
    }

    @Test
    void chunksCoverTheTextAndCutAtWhitespace() {
        String text = "alpha beta gamma delta epsilon";
        List<int[]> chunks = NameSpans.chunks(text, 0, text.length(), 12);
        assertThat(chunks.getFirst()[0]).isZero();
        assertThat(chunks.getLast()[1]).isEqualTo(text.length());
        for (int i = 0; i < chunks.size(); i++) {
            int[] c = chunks.get(i);
            assertThat(c[1] - c[0]).isBetween(1, 12);
            if (i > 0) {
                assertThat(c[0]).isEqualTo(chunks.get(i - 1)[1]);
            }
            if (c[1] < text.length()) {
                assertThat(text.charAt(c[1] - 1)).isEqualTo(' ');
            }
        }
    }

    @Test
    void chunksNeverSplitASurrogatePair() {
        String text = "a".repeat(9) + "😀" + "b".repeat(9);
        for (int[] c : NameSpans.chunks(text, 0, text.length(), 10)) {
            assertThat(Character.isHighSurrogate(text.charAt(c[1] - 1))).isFalse();
        }
        assertThatThrownBy(() -> NameSpans.chunks(text, 0, text.length(), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void namesOnSeparateLinesStaySeparate() {
        assertThat(names("Attendees: Ravi Kumar\nPriya Sharma", "Ravi", "Kumar", "Priya", "Sharma"))
                .containsExactly("Ravi Kumar", "Priya Sharma");
    }
}
