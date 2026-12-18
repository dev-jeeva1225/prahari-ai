package ai.prahari.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class OutputGuardTest {

    private static final OutputRules MASK = new OutputRules(List.of("guaranteed returns", "risk-free", "RivalPay"),
            OutputRules.Action.MASK, null);

    private static OutputGuard.Result mask(String text) {
        return OutputGuard.apply(MASK, text);
    }

    @Test
    void masksEveryPhraseIgnoringCase() {
        OutputGuard.Result r = mask("Our plan has Guaranteed Returns and is RISK-FREE, unlike rivalpay.");
        assertThat(r.text()).isEqualTo("Our plan has [REMOVED] and is [REMOVED], unlike [REMOVED].");
        assertThat(r.hits()).isEqualTo(3);
        assertThat(r.replaced()).isFalse();
    }

    @Test
    void matchesWholeWordsOnly() {
        assertThat(mask("RivalPayments and risk-freely are fine.").hits()).isZero();
        assertThat(mask("Try RivalPay's app.").text()).isEqualTo("Try [REMOVED]'s app.");
    }

    @Test
    void lineBreaksAndExtraSpacesDoNotHideAPhrase() {
        assertThat(mask("guaranteed\nreturns").hits()).isEqualTo(1);
        assertThat(mask("guaranteed   returns").hits()).isEqualTo(1);
        // More than four whitespace characters is no longer one phrase.
        assertThat(mask("guaranteed      returns").hits()).isZero();
    }

    @Test
    void fullwidthLettersAreFolded() {
        assertThat(mask("Ｒｉｖａｌｐａｙ is better").text()).isEqualTo("[REMOVED] is better");
    }

    @Test
    void longerPhraseWinsOverAShorterOneInsideIt() {
        OutputRules rules = new OutputRules(List.of("Orion", "Project Orion"), OutputRules.Action.MASK, null);
        OutputGuard.Result r = OutputGuard.apply(rules, "About Project Orion.");
        assertThat(r.text()).isEqualTo("About [REMOVED].");
        assertThat(r.hits()).isEqualTo(1);
    }

    @Test
    void placeholdersAreLeftAlone() {
        assertThat(mask("Sent to [PHONE_1] via [UPI_1].").hits()).isZero();
    }

    @Test
    void aPhraseThatIsAPlaceholderTypeNeverBreaksThePlaceholder() {
        OutputRules rules = new OutputRules(List.of("phone", "UPI"), OutputRules.Action.MASK, null);
        OutputGuard.Result r = OutputGuard.apply(rules, "Your phone [PHONE_1] and UPI [UPI_12] are saved.");
        assertThat(r.text()).isEqualTo("Your [REMOVED] [PHONE_1] and [REMOVED] [UPI_12] are saved.");
        assertThat(r.hits()).isEqualTo(2);
    }

    @Test
    void phrasesAreFoundAtTheVeryStartAndEndAndNextToPunctuation() {
        assertThat(mask("RivalPay, (RivalPay) \"RivalPay\". RivalPay").text())
                .isEqualTo("[REMOVED], ([REMOVED]) \"[REMOVED]\". [REMOVED]");
    }

    @Test
    void nullAndEmptyRepliesAndRulesPassThrough() {
        assertThat(OutputGuard.apply(OutputRules.NONE, "RivalPay").hits()).isZero();
        assertThat(OutputGuard.apply(null, "RivalPay").text()).isEqualTo("RivalPay");
        assertThat(mask("").text()).isEmpty();
        assertThat(mask(null).text()).isNull();
        assertThat(OutputGuard.streaming(OutputRules.NONE)).isNull();
    }

    @Test
    void replaceSwapsTheWholeReply() {
        OutputRules rules = new OutputRules(List.of("guaranteed returns"), OutputRules.Action.REPLACE, "Ask an advisor.");
        OutputGuard.Result r = OutputGuard.apply(rules, "Yes, guaranteed returns of 12%.");
        assertThat(r.text()).isEqualTo("Ask an advisor.");
        assertThat(r.replaced()).isTrue();
        assertThat(OutputGuard.apply(rules, "Returns vary.").text()).isEqualTo("Returns vary.");
    }

    @Test
    void replaceWithoutOwnTextUsesTheDefault() {
        OutputRules rules = new OutputRules(List.of("risk-free"), OutputRules.Action.REPLACE, "  ");
        assertThat(OutputGuard.apply(rules, "It is risk-free.").text()).isEqualTo(OutputRules.DEFAULT_REPLACEMENT);
    }

    @Test
    void noPhrasesMeansNoChange() {
        assertThat(OutputGuard.apply(OutputRules.NONE, "anything").text()).isEqualTo("anything");
        assertThat(OutputGuard.apply(MASK, null).text()).isNull();
        assertThat(OutputGuard.streaming(OutputRules.NONE)).isNull();
    }

    @Test
    void phrasesAreQuotedNotRegex() {
        OutputRules rules = new OutputRules(List.of("a.b (beta)"), OutputRules.Action.MASK, null);
        assertThat(OutputGuard.apply(rules, "see a.b (beta) now").text()).isEqualTo("see [REMOVED] now");
        assertThat(OutputGuard.apply(rules, "see axb (beta) now").hits()).isZero();
    }
}
