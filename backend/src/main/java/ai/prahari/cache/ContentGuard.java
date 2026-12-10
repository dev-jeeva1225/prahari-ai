package ai.prahari.cache;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Second check for a semantic hit, after the entity fingerprints matched. The fingerprint only sees
 * numbers, IDs, capitalized names and a few word lists, so it misses meaning carried by ordinary
 * lowercase words. Two checks close the common gaps without blocking real paraphrases:
 *
 * <ul>
 *   <li><b>Swapped modifier.</b> Both prompts share a content word, and the word right next to it is
 *       a different content word in each that the other prompt never uses: "shipping policy" vs
 *       "return policy", "landlord ravi" vs "landlord amit". Added words ("the steps to reset") and
 *       reordering ("UPI PIN reset" vs "reset UPI PIN") still pass.</li>
 *   <li><b>Echoed detail.</b> The cached answer repeats a name from the cached prompt that the new
 *       prompt does not contain ("Dear Ravi Kumar," for a letter now requested for someone else).</li>
 * </ul>
 */
public final class ContentGuard {

    private static final Pattern WORD = Pattern.compile("\\p{L}[\\p{L}'’]*");
    private static final Pattern SENTENCE_WORD = Pattern.compile("[.!?\\n:]|\\p{L}[\\p{L}'’]*");

    /** Function words and generic request verbs: they never carry the subject of a question. */
    private static final Set<String> STOP = Set.of(
            "a", "about", "above", "after", "again", "all", "also", "am", "an", "and", "any", "are", "as", "at",
            "be", "been", "before", "being", "both", "but", "by", "can", "could", "did", "do", "does", "doing",
            "done", "during", "each", "either", "else", "even", "ever", "every", "for", "from", "further", "get",
            "gets", "getting", "got", "had", "has", "have", "having", "he", "her", "here", "hers", "him", "his",
            "how", "i", "if", "in", "into", "is", "it", "its", "just", "kindly", "know", "let", "like", "may",
            "me", "might", "mine", "more", "most", "much", "must", "my", "need", "needed", "needs", "now", "of",
            "off", "on", "once", "one", "only", "or", "other", "our", "ours", "out", "over", "own", "please",
            "possible", "same", "shall", "she", "should", "so", "some", "such", "tell", "than", "thank", "thanks",
            "that", "the", "their", "theirs", "them", "then", "there", "these", "they", "this", "those", "through",
            "to", "too", "under", "until", "up", "us", "use", "using", "very", "via", "want", "wanted", "was",
            "way", "ways", "we", "were", "what", "whats", "when", "where", "whether", "which", "while", "who",
            "whom", "why", "will", "with", "within", "would", "yes", "you", "your", "yours", "able", "anyone",
            "someone", "something", "anything", "help", "show", "give", "explain", "steps", "step", "process",
            "procedure", "go", "going", "make", "take", "find", "see", "check", "ok", "okay", "hi", "hello", "hey",
            "dear", "regards", "sir", "madam", "really", "actually", "currently", "still", "already");

    private ContentGuard() {
    }

    /**
     * True when serving {@code cachedResponse} (cached for {@code cachedPrompt}) to {@code newPrompt}
     * could give a wrong or leaked answer. {@code cachedResponse} may be null.
     */
    public static boolean conflicts(String newPrompt, String cachedPrompt, String cachedResponse) {
        if (newPrompt == null || cachedPrompt == null) {
            return false;
        }
        return swappedModifier(words(newPrompt), words(cachedPrompt))
                || (cachedResponse != null && echoesMissingName(newPrompt, cachedPrompt, cachedResponse));
    }

    static boolean swappedModifier(List<String> a, List<String> b) {
        Set<String> contentA = content(a);
        Set<String> contentB = content(b);
        for (int i = 0; i < a.size(); i++) {
            String w = a.get(i);
            if (!contentA.contains(w) || !contentB.contains(w)) {
                continue;
            }
            int j = b.indexOf(w);
            if (differs(neighbor(a, i - 1), neighbor(b, j - 1), contentA, contentB)
                    || differs(neighbor(a, i + 1), neighbor(b, j + 1), contentA, contentB)) {
                return true;
            }
        }
        return false;
    }

    private static boolean differs(String x, String y, Set<String> contentA, Set<String> contentB) {
        return x != null && y != null && isContent(x) && isContent(y) && !x.equals(y)
                && !contentB.contains(x) && !contentA.contains(y);
    }

    private static String neighbor(List<String> words, int i) {
        return i >= 0 && i < words.size() ? words.get(i) : null;
    }

    private static boolean echoesMissingName(String newPrompt, String cachedPrompt, String cachedResponse) {
        Set<String> cachedWords = new HashSet<>(words(cachedPrompt));
        Set<String> newWords = new HashSet<>(words(newPrompt));
        for (String name : capitalizedMidSentence(cachedResponse)) {
            if (cachedWords.contains(name) && !newWords.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /** Lowercased words written with a capital letter somewhere other than the start of a sentence. */
    private static Set<String> capitalizedMidSentence(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = SENTENCE_WORD.matcher(text);
        boolean sentenceStart = true;
        while (m.find()) {
            String t = m.group();
            if (t.length() == 1 && ".!?\n:".indexOf(t.charAt(0)) >= 0) {
                sentenceStart = true;
                continue;
            }
            if (!sentenceStart && Character.isUpperCase(t.charAt(0))) {
                String w = stem(t);
                if (isContent(w)) {
                    out.add(w);
                }
            }
            sentenceStart = false;
        }
        return out;
    }

    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            out.add(stem(m.group()));
        }
        return out;
    }

    private static Set<String> content(List<String> words) {
        Set<String> out = new HashSet<>();
        for (String w : words) {
            if (isContent(w)) {
                out.add(w);
            }
        }
        return out;
    }

    private static boolean isContent(String w) {
        return w.length() >= 3 && !STOP.contains(w);
    }

    /** Lowercase, drop a possessive and a plural "s", so "returns" matches "return". */
    static String stem(String word) {
        String w = word.toLowerCase(Locale.ROOT).replace('’', '\'');
        if (w.endsWith("'s")) {
            w = w.substring(0, w.length() - 2);
        }
        w = w.replace("'", "");
        if (STOP.contains(w)) {
            return w; // "does" must not become "doe"
        }
        if (w.length() > 4 && w.endsWith("ies")) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us")) {
            return w.substring(0, w.length() - 1);
        }
        return w;
    }
}
