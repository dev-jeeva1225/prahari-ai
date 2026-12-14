package ai.prahari.pii;

import java.util.List;

/**
 * One way of finding one {@link PiiType}. A new type is a new implementation plus an entry in
 * {@link PiiDetector}'s registry: the overlap rules, folding, redaction and restore are shared.
 *
 * <p>{@code folded} is the text after {@link PiiDetector#fold(String)}; it has the same length as
 * {@code original}, so positions found in one are valid in the other. Implementations report
 * candidates only: {@link PiiDetector} resolves overlaps between all detectors.
 */
interface Detector {

    PiiType type();

    void find(String folded, String original, List<PiiDetector.Match> out);
}
