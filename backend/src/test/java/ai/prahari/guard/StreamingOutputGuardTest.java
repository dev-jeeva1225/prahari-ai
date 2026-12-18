package ai.prahari.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

class StreamingOutputGuardTest {

    private static final List<String> TERMS = List.of("guaranteed returns", "risk-free", "RivalPay", "Project Orion", "Orion", "phone");

    private static final List<String> REPLIES = List.of(
            "Our fund is risk-free and has guaranteed returns.",
            "Guaranteed\nreturns? No. RivalPay's offer and Project Orion are internal; Orionis is a star.",
            "RivalPayRivalPay risk-freely guaranteed  returns RivalPay",
            "Nothing to see here, [PHONE_1] stays a placeholder. 🙂 Emoji 🙂 too.",
            "risk-free",
            "Call [PHONE_12] or phone_ us; phone [PHONE_1] by phone",
            "Ｒｉｖａｌｐａｙ and project   orion at the end Orion");

    /** Splits {@code text} at random points, like a provider's token stream. */
    private static List<String> randomChunks(String text, Random random) {
        List<String> chunks = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int len = 1 + random.nextInt(6);
            chunks.add(text.substring(i, Math.min(text.length(), i + len)));
            i += len;
        }
        return chunks;
    }

    @RepeatedTest(200)
    void maskedStreamEqualsMaskingTheWholeReply(RepetitionInfo info) {
        Random random = new Random(info.getCurrentRepetition());
        OutputRules rules = new OutputRules(TERMS, OutputRules.Action.MASK, null);
        for (String reply : REPLIES) {
            StreamingOutputGuard guard = OutputGuard.streaming(rules);
            StringBuilder out = new StringBuilder();
            for (String chunk : randomChunks(reply, random)) {
                out.append(guard.push(chunk));
            }
            out.append(guard.flush());
            OutputGuard.Result whole = OutputGuard.apply(rules, reply);
            assertThat(out.toString()).as(reply).isEqualTo(whole.text());
            assertThat(guard.hits()).as(reply).isEqualTo(whole.hits());
            assertThat(guard.tripped()).isFalse();
        }
    }

    @RepeatedTest(100)
    void replaceStopsBeforeTheFirstPhrase(RepetitionInfo info) {
        Random random = new Random(info.getCurrentRepetition());
        OutputRules rules = new OutputRules(TERMS, OutputRules.Action.REPLACE, null);
        String reply = "Our new fund is risk-free and has guaranteed returns.";
        StreamingOutputGuard guard = OutputGuard.streaming(rules);
        StringBuilder out = new StringBuilder();
        for (String chunk : randomChunks(reply, random)) {
            out.append(guard.push(chunk));
        }
        out.append(guard.flush());
        assertThat(guard.tripped()).isTrue();
        assertThat(out.toString()).isEqualTo("Our new fund is ");
        assertThat(guard.push("more")).isEmpty();
    }

    @Test
    void neverSplitsASurrogatePair() {
        OutputRules rules = new OutputRules(List.of("ab"), OutputRules.Action.MASK, null);
        StreamingOutputGuard guard = OutputGuard.streaming(rules);
        List<String> emitted = new ArrayList<>();
        for (String chunk : List.of("x🙂", "🙂y", "🙂", "z")) {
            emitted.add(guard.push(chunk));
        }
        emitted.add(guard.flush());
        for (String part : emitted) {
            if (!part.isEmpty()) {
                assertThat(Character.isHighSurrogate(part.charAt(part.length() - 1))).as(part).isFalse();
                assertThat(Character.isLowSurrogate(part.charAt(0))).as(part).isFalse();
            }
        }
        assertThat(String.join("", emitted)).isEqualTo("x🙂🙂y🙂z");
    }

    @Test
    void holdsBackOnlyAFewCharacters() {
        StreamingOutputGuard guard = OutputGuard.streaming(new OutputRules(List.of("risk-free"), OutputRules.Action.MASK, null));
        String long1 = "a".repeat(100);
        assertThat(guard.push(long1).length()).isEqualTo(100 - "risk-free".length() - OutputGuard.LOOKAHEAD + 1);
    }
}
