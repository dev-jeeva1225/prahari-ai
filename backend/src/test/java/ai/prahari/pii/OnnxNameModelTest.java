package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;

import tools.jackson.databind.json.JsonMapper;

class OnnxNameModelTest {

    static final Path MODEL_DIR = Path.of("models", "distilbert-NER");

    static boolean modelPresent() {
        return Files.isRegularFile(MODEL_DIR.resolve("model_int8.onnx"));
    }

    @Test
    void personLabelsComeFromTheModelConfig() {
        var config = JsonMapper.shared().readTree("""
                {"id2label":{"0":"O","1":"B-PER","2":"I-PER","3":"B-ORG"}}""");
        assertThat(OnnxNameModel.personLabels(config)).containsExactly(false, true, true, false);
    }

    @Test
    void aConfigWithoutPersonLabelsIsRejected() {
        assertThatThrownBy(() -> OnnxNameModel.personLabels(JsonMapper.shared().readTree("{\"id2label\":{\"0\":\"O\"}}")))
                .hasMessageContaining("no person");
        assertThatThrownBy(() -> OnnxNameModel.personLabels(JsonMapper.shared().readTree("{}")))
                .hasMessageContaining("no id2label");
        assertThatThrownBy(() -> OnnxNameModel.personLabels(JsonMapper.shared().readTree(
                "{\"id2label\":{\"0\":\"O\",\"5\":\"B-PER\"}}")))
                .hasMessageContaining("not dense");
    }

    @Test
    void codePointOffsetsMapToUtf16Positions() {
        // "a", an emoji (two UTF-16 chars), "b"
        assertThat(OnnxNameModel.codePointToUtf16("a😀b")).containsExactly(0, 1, 3, 4);
        assertThat(OnnxNameModel.codePointToUtf16("")).containsExactly(0);
    }

    @Test
    void aMissingModelDirectoryNamesTheFetchScript() {
        assertThatThrownBy(() -> OnnxNameModel.open(Path.of("does-not-exist")))
                .hasMessageContaining("fetch-name-model.sh");
    }

    /** Runs the real model; skipped when scripts/fetch-name-model.sh has not been run. */
    @Nested
    @EnabledIf("ai.prahari.pii.OnnxNameModelTest#modelPresent")
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class WithTheRealModel {

        OnnxNameModel model;

        @BeforeAll
        void open() throws Exception {
            model = OnnxNameModel.open(MODEL_DIR);
        }

        @AfterAll
        void close() throws Exception {
            model.close();
        }

        private List<String> names(String text) {
            return model.find(text).stream().map(s -> text.substring(s.start(), s.end())).toList();
        }

        @Test
        void findsANameAndLeavesOrdinaryWordsAlone() {
            assertThat(names("My name is Kiran Deshpande and I was charged twice.")).containsExactly("Kiran Deshpande");
            assertThat(names("The refund for order 4471 is pending.")).isEmpty();
        }

        @Test
        void anEmojiBeforeANameDoesNotShiftIt() {
            assertThat(names("😀😀 hello, this is Priya Sharma")).containsExactly("Priya Sharma");
        }

        @Test
        void allLowercaseChatStillFindsTheName() {
            assertThat(names("hi this is deepak sharma, refund pls")).containsExactly("deepak sharma");
        }

        @Test
        void aNamePastTheModelWindowIsStillFound() {
            // Far more than 512 tokens: the text is scanned in pieces, not truncated.
            String filler = "The payment gateway returned an error and the refund is still pending. ".repeat(60);
            String text = filler + "Please call Anjali Menon about it.";
            assertThat(text.length()).isGreaterThan(OnnxNameModel.PIECE_CHARS * 3);
            assertThat(names(text)).containsExactly("Anjali Menon");
        }

        @Test
        void aPieceWithTooManyTokensIsSplitNotTruncated() {
            // Every '!' is its own token, so this first 1,000-character piece is about 670 tokens:
            // more than the model takes, so the piece must be split again.
            String text = "!! ".repeat(333) + "Rohan Kapoor wrote.";
            assertThat(names(text)).containsExactly("Rohan Kapoor");
        }
    }
}
