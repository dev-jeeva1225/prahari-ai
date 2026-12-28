package ai.prahari.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds credentials: API keys, access tokens, JWTs, private keys and passwords (ADR-0017).
 *
 * <p>Two kinds of evidence count. A <b>shape</b> that only a credential has: a JWT, a PEM private
 * key, a well-known vendor prefix, an {@code Authorization} header or a password inside a URL. Or a
 * <b>label</b> next to the value, such as {@code DB_PASSWORD=...}, {@code "apiKey": "..."} or
 * "my password is ...". A random-looking string with neither is left alone, because commit hashes,
 * UUIDs and order numbers look the same.
 *
 * <p>The weaker the separator, the more the value itself must look like a secret: anything
 * plausible after {@code =}, but only a mix of letters and digits or symbols after "is" or a plain
 * space, so "my password is wrong" is not masked. Every repetition in the patterns is bounded or
 * possessive, so long input cannot make matching quadratic.
 */
final class SecretDetector implements Detector {

    /** Credentials that need no label. Group 1 is the value. */
    private static final List<Pattern> SHAPES = List.of(
            // JWT: base64url JSON header and payload. An unsigned token ends with a dot.
            Pattern.compile("(?<![A-Za-z0-9_-])(eyJ[A-Za-z0-9_-]{8,4096}+\\.[A-Za-z0-9_-]{4,8192}+(?:\\.[A-Za-z0-9_-]{0,2048}+)?)"),
            // Vendor prefixes. "sk_live_" style keys may carry an application name in front.
            Pattern.compile("(?<![A-Za-z0-9])((?:[A-Za-z0-9]{1,20}_)?(?:sk|pk|rk)_(?:live|test)_[A-Za-z0-9_]{8,256}+)"),
            Pattern.compile("(?<![A-Za-z0-9_-])(sk-(?:[a-z]{2,10}[0-9]{0,2}-)?(?=[A-Za-z0-9_-]{0,200}[0-9])[A-Za-z0-9_-]{16,256}+)"),
            Pattern.compile("(?<![A-Za-z0-9])((?:AKIA|ASIA)[A-Z0-9]{16})(?![A-Za-z0-9])"),
            Pattern.compile("(?<![A-Za-z0-9_-])(AIza[A-Za-z0-9_-]{30,60}+)"),
            Pattern.compile("(?<![A-Za-z0-9_])(gh[pousr]_[A-Za-z0-9]{30,255}+|github_pat_[A-Za-z0-9_]{20,255}+)"),
            Pattern.compile("(?<![A-Za-z0-9_-])(glpat-[A-Za-z0-9_-]{16,128}+|xox[abeoprs]-[A-Za-z0-9-]{10,255}+)"),
            Pattern.compile("(?<![A-Za-z0-9_])((?:npm|hf|gsk)_[A-Za-z0-9]{30,255}+)"),
            Pattern.compile("(?<![A-Za-z0-9_])(SG\\.[A-Za-z0-9_-]{16,64}+\\.[A-Za-z0-9_-]{16,128}+)"),
            // Authorization headers, then a bearer token elsewhere if it holds a digit.
            Pattern.compile("(?i)authorization[\"']?\\s{0,3}[:=]\\s{0,3}[\"']?(?:bearer|basic|token)\\s{1,3}([A-Za-z0-9._~+/=-]{8,4096}+)"),
            Pattern.compile("(?i)(?<![A-Za-z0-9])bearer\\s{1,3}(?=[A-Za-z._~+/=-]{0,200}[0-9])([A-Za-z0-9._~+/=-]{16,4096}+)"),
            // scheme://user:password@host
            Pattern.compile("(?i)(?<![a-z0-9])[a-z][a-z0-9+.-]{1,20}://[^\\s/:@]{0,128}:([^\\s/@]{1,1024}+)@"),
            // curl -u user:password
            Pattern.compile("(?i)(?<![a-z0-9])curl(?=[ \\t])[^\\n]{0,200}?[ \\t](?:-u|--user)[ =]{0,3}[\"']?[^\\s:\"']{1,128}:([^\\s\"']{4,256}+)"));

    private static final Pattern PEM_BEGIN = Pattern.compile("-----BEGIN (?:[A-Z0-9]{1,12} ){0,3}PRIVATE KEY(?: BLOCK)?-----");
    private static final Pattern PEM_END = Pattern.compile("-----END [A-Z0-9 ]{1,60}-----");
    /** Group 1: the base64 body, after optional headers such as {@code Proc-Type: 4,ENCRYPTED}. */
    private static final Pattern PEM_BODY = Pattern.compile(
            "(?:\\s{0,4}(?:Proc-Type|DEK-Info|Version|Comment):[^\\n]{0,200}\\n){0,5}+([A-Za-z0-9+/=\\s\\\\]*+)");

    /** Group 1: a password-like word. Group 2: a key or token word, held to a stricter value rule. */
    private static final Pattern LABEL = Pattern.compile("(?i)((?:password|passwd|pwd|passphrase|passcode|(?<=[_-])pass)\\d{0,3})"
            + "|(api[_ -]?key|access[_ -]?key(?:[_ -]?id)?|(?:secret|private|encryption|signing)[_ -]?(?:access[_ -]?)?key"
            + "|client[_ -]?secret|token|secret|credentials?)");

    /** Between a label and its value. Group 1: symbol. Groups 2 and 3: opening quote after a symbol or a space. */
    private static final Pattern SEPARATOR = Pattern.compile(
            "(?:\\\\?[\"'])?[ \\t]{0,3}(?:(?:is|hai|was)[ \\t]{0,3})?(=>|:=|[=:>])[ \\t]{0,3}(?:\\r?\\n[ \\t]{0,8})?(\\\\?[\"'`])?|[ \\t]{1,3}(?:(?:is|hai|was|-)[ \\t]{1,3})?(\\\\?[\"'`])?",
            Pattern.CASE_INSENSITIVE);

    /** Ordinary words that follow "password:" in documentation, forms and error messages. */
    private static final Set<String> PLAIN_WORDS = Set.of("required", "optional", "missing", "invalid", "incorrect",
            "wrong", "expired", "reset", "changed", "none", "null", "nil", "true", "false", "undefined", "empty",
            "string", "text", "hidden", "redacted", "removed", "masked", "must", "should", "minimum", "forgot",
            "forgotten", "unknown", "same", "yes", "no", "not", "the", "your", "see", "please",
            "await", "new", "this", "self");

    /** A template, a mask or a placeholder: {@code ${DB_PASSWORD}}, {@code <password>}, {@code ****}, {@code [SECRET_1]}. */
    private static final Pattern TEMPLATE = Pattern.compile("\\$\\{.*|\\$\\(.*|\\$[A-Z_][A-Z0-9_]*|%[A-Z_]+%|<[A-Za-z][^<>]*>?|\\{\\{.*"
            + "|\\[\\u200b?[A-Z]{1,8}(?:_\\d{1,6})?\\]?|[*\u2022xX.#_-]+|(?i:your|my|the)[_-][A-Za-z_-]+");

    /** Unquoted code that reads a secret from elsewhere. Digits and other symbols mean it is a value. */
    private static final Pattern CODE = Pattern.compile("(?i)[a-z_][a-z_.]*\\([a-z_.,'\\[\\]]*\\)?|[\\[{(][a-z_.: -]*[\\])}]?"
            + "|(?:os|process|env|config|settings|system|secrets|self|this|req|request|res|user|form|body|args|params|props|options|ctx)"
            + "[.\\[][a-z_.'()\\[\\]]*");

    /** The name of a setting, such as {@code PRAHARI_API_KEY}, not its value. */
    private static final Pattern SETTING_NAME = Pattern.compile("[A-Z]+(?:_[A-Z]+)+");

    /** What an unquoted key or token is made of; code such as {@code z.infer<typeof X>} is not one. */
    private static final Pattern TOKEN_CHARS = Pattern.compile("[^\\s<>(){}\\[\\]\"'`]+");

    /** How far to look for the end of a value before deciding on it. A longer value is still masked whole. */
    private static final int LOOK_AHEAD = 4096;

    @Override
    public PiiType type() {
        return PiiType.SECRET;
    }

    @Override
    public void find(String folded, String original, List<PiiDetector.Match> out) {
        List<PiiDetector.Match> found = new ArrayList<>();
        for (Pattern shape : SHAPES) {
            Matcher m = shape.matcher(folded);
            while (m.find()) {
                int end = shapeEnd(folded, m.start(1), m.end(1));
                String value = folded.substring(m.start(1), end);
                if (!isStub(value) && !TEMPLATE.matcher(value).matches()) {
                    add(m.start(1), end, original, found);
                }
            }
        }
        findPrivateKeys(folded, original, found);
        findLabelled(folded, original, found);
        out.addAll(found);
    }

    /** Drops a trailing "..." and takes in the rest of a token longer than its pattern allows. */
    private static int shapeEnd(String text, int start, int end) {
        int e = end;
        if (e - start > 3 && text.startsWith("...", e - 3)) {
            while (e > start && text.charAt(e - 1) == '.') {
                e--;
            }
            return e;
        }
        if (e < text.length() && isTokenChar(text.charAt(e))) {
            while (e < text.length() && (isTokenChar(text.charAt(e)) || text.charAt(e) == '.' || text.charAt(e) == '-')) {
                e++;
            }
            while (text.charAt(e - 1) == '.') {
                e--;
            }
        }
        return e;
    }

    private static boolean isTokenChar(char ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_';
    }

    /** Only the start of a key, as documentation shows it: {@code pk_live_...}. */
    private static boolean isStub(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '.') {
            end--;
        }
        return end > 0 && end <= 12 && (value.charAt(end - 1) == '_' || value.charAt(end - 1) == '-');
    }

    private static void add(int start, int end, String original, List<PiiDetector.Match> out) {
        out.add(new PiiDetector.Match(PiiType.SECRET, start, end, original.substring(start, end)));
    }

    /** Masks a PEM block to its end marker, or to the end of its base64 body when it was cut off. */
    private static void findPrivateKeys(String text, String original, List<PiiDetector.Match> out) {
        Matcher begin = PEM_BEGIN.matcher(text);
        Matcher end = PEM_END.matcher(text);
        int from = 0;
        while (from < text.length() && begin.find(from)) {
            int next = begin.end();
            int stop = -1;
            // The end marker must be the next one, with no second key starting before it.
            int marker = text.indexOf("-----", next);
            if (marker >= 0 && end.region(marker, text.length()).lookingAt()) {
                stop = end.end();
            } else {
                Matcher body = PEM_BODY.matcher(text).region(next, text.length());
                if (body.lookingAt() && looksLikeBase64(body.group(1))) {
                    stop = body.end();
                    while (Character.isWhitespace(text.charAt(stop - 1))) {
                        stop--;
                    }
                }
            }
            if (stop > 0) {
                add(begin.start(), stop, original, out);
                next = stop;
            }
            from = next;
        }
    }

    /** True when the first word is a long base64 line, not prose after a mention of the header. */
    private static boolean looksLikeBase64(String body) {
        String first = body.strip();
        int n = 0;
        while (n < first.length() && !Character.isWhitespace(first.charAt(n))) {
            n++;
        }
        return n >= 16;
    }

    private static void findLabelled(String text, String original, List<PiiDetector.Match> out) {
        Matcher label = LABEL.matcher(text);
        Matcher separator = SEPARATOR.matcher(text);
        int from = 0;
        while (from <= text.length() && label.find(from)) {
            from = label.end();
            if (!startsWord(text, label.start()) || continuesWord(text, label.end())
                    || !separator.region(label.end(), text.length()).lookingAt()) {
                continue;
            }
            String symbol = separator.group(1);
            if (">".equals(symbol) && !isXmlTag(text, label.start())) {
                continue;
            }
            boolean password = label.group(1) != null;
            boolean nextLine = separator.group().indexOf('\n') >= 0;
            String quote = separator.group(2) != null ? separator.group(2) : separator.group(3);
            int start = separator.end();
            int limit = Math.min(text.length(), start + LOOK_AHEAD);
            int close = quote == null ? -1 : closingQuote(text, start, limit, quote);
            int end = close >= 0 ? close : wordEnd(text, start, limit, quote, symbol);
            if (end <= start || (nextLine && !(password && isMixed(text.substring(start, end)) && endsLine(text, end)))) {
                continue;
            }
            boolean flag = isCommandLineFlag(text, label.start());
            if (isSecretValue(text, start, end, password, flag, symbol, close >= 0)) {
                if (end == limit) {
                    end = wordEnd(text, start, text.length(), quote, symbol);
                }
                add(start, end, original, out);
                from = end; // never rescans a masked value, so this stays linear
            }
        }
    }

    /** The label starts a word, or a part of one: {@code DB_PASSWORD}, {@code dbPassword}. */
    private static boolean startsWord(String text, int at) {
        if (at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1))) {
            return true;
        }
        return Character.isUpperCase(text.charAt(at)) && !Character.isUpperCase(text.charAt(at - 1));
    }

    /** "tokens" and "passwordless" are other words. */
    private static boolean continuesWord(String text, int at) {
        return at < text.length() && (Character.isLetterOrDigit(text.charAt(at)) || text.charAt(at) == '_');
    }

    /** The label is the name in an opening tag: {@code <password>}, {@code <db.password>}. */
    private static boolean isXmlTag(String text, int at) {
        int i = at;
        while (i > 0 && at - i < 40 && (Character.isLetterOrDigit(text.charAt(i - 1)) || ".:_-".indexOf(text.charAt(i - 1)) >= 0)) {
            i--;
        }
        return i > 0 && text.charAt(i - 1) == '<';
    }

    /** {@code --password value}, {@code --db-password value}. */
    private static boolean isCommandLineFlag(String text, int at) {
        int i = at;
        while (i > 0 && at - i < 40 && (Character.isLetterOrDigit(text.charAt(i - 1)) || text.charAt(i - 1) == '-')) {
            i--;
        }
        return text.startsWith("--", i);
    }

    /** The quote that closes the value, or -1. A quote escaped inside the value does not close it. */
    private static int closingQuote(String text, int start, int limit, String quote) {
        char mark = quote.charAt(quote.length() - 1);
        boolean escaped = quote.length() > 1;
        int backslashes = 0;
        for (int i = start; i < limit; i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                return -1;
            }
            if (ch == mark && (escaped ? backslashes == 1 : backslashes % 2 == 0)) {
                return escaped ? i - 1 : i;
            }
            backslashes = ch == '\\' ? backslashes + 1 : 0;
        }
        return -1;
    }

    /** The end of an unquoted value: whitespace, a quote around the whole assignment, a tag or the next parameter. */
    private static int wordEnd(String text, int start, int limit, String quote, String symbol) {
        int end = start;
        while (end < limit && !Character.isWhitespace(text.charAt(end))) {
            char ch = text.charAt(end);
            if ((ch == '"' || ch == '`' || ("'".equals(quote) && ch == '\''))
                    && (end + 1 >= text.length() || !Character.isLetterOrDigit(text.charAt(end + 1)))) {
                break;
            }
            if (ch == '<' && ">".equals(symbol)) {
                break; // <password>value</password>
            }
            if (ch == '&' && isNextQueryParameter(text, end + 1, Math.min(limit, end + 40))) {
                break;
            }
            end++;
        }
        if (end == limit && limit < text.length()) {
            return end; // looked far enough; the caller decides, then finds the real end
        }
        while (end > start && ",;:.)]}'\\?".indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return end;
    }

    private static boolean isNextQueryParameter(String text, int at, int limit) {
        int i = at;
        while (i < limit && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_' || text.charAt(i) == '-')) {
            i++;
        }
        return i > at && i < limit && text.charAt(i) == '=';
    }

    private static boolean isSecretValue(String text, int start, int end, boolean password, boolean flag,
                                         String symbol, boolean quoted) {
        String value = text.substring(start, end);
        if (value.length() < 4 || isStub(value) || TEMPLATE.matcher(value).matches()
                || (!quoted && CODE.matcher(value).matches()) || SETTING_NAME.matcher(value).matches()
                || PLAIN_WORDS.contains(value.toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (value.indexOf(' ') >= 0 && LABEL.matcher(value).find()) {
            return false; // interface text, such as 'Hide password' : 'Show password'
        }
        boolean mixed = isMixed(value);
        if (!password) {
            // Key and token labels are common in prose and code ("token: 482913", "secret: Friday").
            return value.length() >= 8 && mixed && (quoted || TOKEN_CHARS.matcher(value).matches())
                    && (symbol != null || flag || value.chars().filter(Character::isDigit).count() >= 2);
        }
        if ("=".equals(symbol) || ":=".equals(symbol) || flag || (quoted && symbol != null)) {
            return true;
        }
        if (symbol != null) {
            // "password: butterfly" on its own line is a value; "password: ask your admin" is a sentence.
            return mixed || endsLine(text, end) || (value.length() >= 6 && value.chars().allMatch(Character::isDigit));
        }
        return value.length() >= 6 && mixed;
    }

    /** Letters together with digits or symbols. A hyphenated or apostrophised word is not a mix. */
    private static boolean isMixed(String value) {
        boolean letter = false;
        boolean other = false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isLetter(ch)) {
                letter = true;
            } else if (ch != '-' && ch != '\'' && ch != '/' && ch != '.') {
                other = true;
            }
        }
        return letter && other;
    }

    private static boolean endsLine(String text, int at) {
        int i = at;
        while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t' || text.charAt(i) == '.')) {
            i++;
        }
        return i == text.length() || text.charAt(i) == '\n' || text.charAt(i) == '\r';
    }
}
