package ai.prahari.pii;

import java.util.List;

/**
 * Reports the names a {@link NameFinder} finds as {@link PiiType#PERSON} candidates. The model
 * reads the folded text (fullwidth letters become ASCII), which has the same length as the
 * original, so its positions hold in both.
 */
record NameDetector(NameFinder finder) implements Detector {

    @Override
    public PiiType type() {
        return PiiType.PERSON;
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        for (NameFinder.Span s : finder.find(folded)) {
            out.add(new PiiDetector.Match(PiiType.PERSON, s.start(), s.end(), original.substring(s.start(), s.end())));
        }
    }
}
