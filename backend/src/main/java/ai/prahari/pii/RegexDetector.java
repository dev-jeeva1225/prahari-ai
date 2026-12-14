package ai.prahari.pii;

import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A regular expression for the shape of a value plus, where one exists, a validator (checksum
 * or structural rule) that rejects look-alikes. {@code group} is the regex group holding the
 * value: 0 for the whole match, or a group after a label such as "Aadhaar" or "a/c no".
 */
record RegexDetector(PiiType type, Pattern pattern, Predicate<String> validator, int group) implements Detector {

    RegexDetector(PiiType type, Pattern pattern, Predicate<String> validator) {
        this(type, pattern, validator, 0);
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        Matcher m = pattern.matcher(folded);
        while (m.find()) {
            if (validator.test(m.group(group))) {
                out.add(new PiiDetector.Match(type, m.start(group), m.end(group),
                        original.substring(m.start(group), m.end(group))));
            }
        }
    }
}
