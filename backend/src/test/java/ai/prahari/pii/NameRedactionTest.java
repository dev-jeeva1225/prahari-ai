package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** {@link PiiType#PERSON} through the shared detector and redaction session, with a fake model. */
class NameRedactionTest {

    private static final Set<PiiType> ALL = EnumSet.allOf(PiiType.class);

    @Test
    void namesBecomePlaceholdersAndRestore() {
        RedactionSession s = new RedactionSession(ALL, List.of(), new FakeNameFinder("Kiran Deshpande", "Priya"));
        String original = "My name is Kiran Deshpande; call Priya on 9876543210.";

        String redacted = s.redact(original);

        assertThat(redacted).isEqualTo("My name is [PERSON_1]; call [PERSON_2] on [PHONE_1].");
        assertThat(s.restore(redacted)).isEqualTo(original);
        assertThat(s.counts()).containsEntry(PiiType.PERSON, 2);
    }

    @Test
    void theSameNameWrittenDifferentlySharesAPlaceholder() {
        RedactionSession s = new RedactionSession(EnumSet.of(PiiType.PERSON), List.of(),
                new FakeNameFinder("Ravi  Kumar", "ravi kumar"));
        assertThat(s.redact("Ravi  Kumar")).isEqualTo("[PERSON_1]");
        assertThat(s.redact("ravi kumar")).isEqualTo("[PERSON_1]");
    }

    @Test
    void longerRuleBasedMatchesWinOverANameInsideThem() {
        List<PiiDetector.Match> matches = PiiDetector.detect("mail ravi.kumar@example.com", ALL, List.of(),
                new FakeNameFinder("ravi"));
        assertThat(matches).extracting(PiiDetector.Match::type).containsExactly(PiiType.EMAIL);
    }

    @Test
    void aDenyListedTermWinsOverTheSameNameFromTheModel() {
        List<PiiDetector.Match> matches = PiiDetector.detect("ask Orion today", ALL, List.of("Orion"),
                new FakeNameFinder("Orion"));
        assertThat(matches).extracting(PiiDetector.Match::type).containsExactly(PiiType.CUSTOM);
    }

    @Test
    void theModelIsNotCalledUnlessThePolicyAsksForNames() {
        FakeNameFinder model = new FakeNameFinder("Ravi");
        new RedactionSession(PiiType.RULE_BASED, List.of(), model).redact("Ravi paid 9876543210");
        assertThat(model.calls.get()).isZero();
    }

    @Test
    void askingForNamesWithoutAModelFailsClosed() {
        RedactionSession s = new RedactionSession(ALL, List.of(), NameFinder.OFF);
        assertThatThrownBy(() -> s.redact("Ravi"))
                .isInstanceOfSatisfying(NameDetectionUnavailableException.class,
                        e -> assertThat(e.status()).isEqualTo(NameFinder.Status.OFF));
    }

    @Test
    void namesUseFullwidthFoldedTextButReportTheOriginal() {
        String original = "ｒａｖｉ paid";
        List<PiiDetector.Match> matches = PiiDetector.detect(original, EnumSet.of(PiiType.PERSON), List.of(),
                new FakeNameFinder("ravi"));
        assertThat(matches).singleElement().extracting(PiiDetector.Match::value).isEqualTo("ｒａｖｉ");
    }

    @Test
    void thePartOfANameOutsideARuleMatchIsStillMasked() {
        RedactionSession s = new RedactionSession(ALL, List.of("Kumar Industries"),
                new FakeNameFinder("Ravi Kumar"));
        assertThat(s.redact("Ravi Kumar Industries owes us")).isEqualTo("[PERSON_1] [CUSTOM_1] owes us");

        RedactionSession around = new RedactionSession(ALL, List.of(), new FakeNameFinder("Ravi 9876543210 Kumar"));
        assertThat(around.redact("Ravi 9876543210 Kumar")).isEqualTo("[PERSON_1] [PHONE_1] [PERSON_2]");
    }

    @Test
    void theRuleOnlyConstructorRefusesNames() {
        assertThatThrownBy(() -> new RedactionSession(ALL)).isInstanceOf(IllegalArgumentException.class);
    }
}
