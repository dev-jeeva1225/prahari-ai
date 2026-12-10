package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.TreeSet;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

class StreamingRestorerPropertiesTest {

    private static final String ORIGINAL =
            "KYC: Aadhaar 2345 6789 0124, PAN ABCPE1234F, phone +91 98765 43210, UPI ravi.k@okaxis.";

    @Provide
    Arbitrary<String> filler() {
        return Arbitraries.strings().withChars('[', ']', 'A', 'D', 'H', 'P', 'N', '_', '1', '2', ' ', 'x').ofMaxLength(16);
    }

    /** Any way of splitting the model output into chunks yields exactly the same restored text. */
    @Property(tries = 500)
    void chunkingNeverChangesTheRestoredText(@ForAll("filler") String prefix, @ForAll("filler") String suffix,
                                             @ForAll @Size(max = 12) List<@IntRange(min = 0, max = 400) Integer> cuts) {
        RedactionSession session = new RedactionSession(EnumSet.allOf(PiiType.class));
        String modelOutput = prefix + session.redact(ORIGINAL) + suffix + " [PAN_1][UPI_1]";

        StreamingRestorer restorer = session.streamingRestorer();
        StringBuilder streamed = new StringBuilder();
        for (String chunk : split(modelOutput, cuts)) {
            streamed.append(restorer.push(chunk));
        }
        streamed.append(restorer.flush());

        assertThat(streamed.toString()).isEqualTo(session.restore(modelOutput));
    }

    @Example
    void placeholderSplitAcrossChunksIsHeldBackThenRestored() {
        RedactionSession session = new RedactionSession(EnumSet.allOf(PiiType.class));
        session.redact("Aadhaar 2345 6789 0124");
        StreamingRestorer r = session.streamingRestorer();
        assertThat(r.push("Your ID [AAD")).isEqualTo("Your ID ");
        assertThat(r.push("HAAR_")).isEmpty();
        assertThat(r.push("1] is verified")).isEqualTo("2345 6789 0124 is verified");
        assertThat(r.flush()).isEmpty();
    }

    @Example
    void bracketThatCannotBePlaceholderIsNotHeld() {
        RedactionSession session = new RedactionSession(EnumSet.allOf(PiiType.class));
        StreamingRestorer r = session.streamingRestorer();
        assertThat(r.push("array[i")).isEqualTo("array[i");
    }

    private static List<String> split(String s, List<Integer> cuts) {
        TreeSet<Integer> positions = new TreeSet<>();
        for (int c : cuts) {
            if (c > 0 && c < s.length()) {
                positions.add(c);
            }
        }
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int p : positions) {
            out.add(s.substring(start, p));
            start = p;
        }
        out.add(s.substring(start));
        return out;
    }
}
