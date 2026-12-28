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
            Pattern.compile("(?i)authorization\\\\?[\"']?\\s{0,3}[:=]\\s{0,3}\\\\?[\"']?(?:bearer|basic|token)\\s{1,3}([A-Za-z0-9._~+/=-]{8,4096}+)"),
            Pattern.compile("(?i)(?<![A-Za-z0-9])bearer\\s{1,3}(?=[A-Za-z._~+/=-]{0,200}[0-9])([A-Za-z0-9._~+/=-]{16,4096}+)"),
            // curl -u user:password
            Pattern.compile("(?i)(?<![a-z0-9])curl(?=[ \\t])[^\\n]{0,200}?[ \\t](?:-u|--user)[ =]{0,3}[\"']?[^\\s:\"']{1,128}:([^\\s\"']{4,256}+)"));

    /** {@code scheme://user:}, before a password. See {@link #findUrlPasswords}. */
    private static final Pattern URL_USER = Pattern.compile("(?i)(?<![a-z0-9])[a-z][a-z0-9+.-]{1,20}://[^\\s/:@]{0,128}:");
    private static final Pattern PORT = Pattern.compile("\\d{1,5}[/?#,;|<>)'\"].*");

    private static final Pattern PEM_BEGIN = Pattern.compile("-----BEGIN (?:[A-Z0-9]{1,12} ){0,3}PRIVATE KEY(?: BLOCK)?-----");
    private static final Pattern PEM_END = Pattern.compile("-----END [A-Z0-9 ]{1,60}-----");
    /** Group 1: the base64 body, after optional headers such as {@code Proc-Type: 4,ENCRYPTED}. */
    private static final Pattern PEM_BODY = Pattern.compile(
            "(?:\\s{0,4}(?:Proc-Type|DEK-Info|Version|Comment):[^\\n]{0,200}\\n){0,5}+([A-Za-z0-9+/=\\s\\\\]*+)");

    /** Group 1: a password-like word. Group 2: a key or token word, held to a stricter value rule. */
    private static final Pattern LABEL = Pattern.compile("(?i)((?:password|passwd|pwd|passphrase|passcode)\\d{0,3}|(?<![A-Za-z0-9])pass(?![A-Za-z]))"
            + "|(api[_ -]?key|access[_ -]?key(?:[_ -]?id)?|(?:secret|private|encryption|signing)[_ -]?(?:access[_ -]?)?key"
            + "|client[_ -]?secret|token|secret|credentials?)");

    /** The rest of a setting name: {@code DB_PASSWORD_PROD}, {@code SECRET_KEY_BASE}, {@code passwords}. */
    private static final Pattern NAME_SUFFIX = Pattern.compile("s?+(?:_[A-Za-z0-9]{1,30}+){0,3}+");

    /** Suffixes of settings about a secret rather than holding one: {@code PASSWORD_MIN_LENGTH}, {@code token_type}. */
    private static final Pattern ABOUT = Pattern.compile("(?i).*_(?:policy|length|len|min|max|reset|url|uri|path|file|name|type|count"
            + "|limit|expiry|expires|expiration|ttl|enabled|required|field|id|hint|rotation|version|age|attempts|strength|changed|updated"
            + "|endpoint|header|iterations|rounds|bucket|encoder|hashers|algorithm|size|protected|prefix|method|created|at|history|manager|env|ref|arn|format|regex|pattern|label|placeholder|message|error)(?:_.*)?");

    /**
     * Between a label and its value. Group 1: symbol, 2: quote after it. Without a symbol, group 3: the word
     * between them, 4: the quote. Markdown marks around the label are skipped: {@code **Password:** value}.
     */
    private static final Pattern SEPARATOR = Pattern.compile(
            "(?:\\\\?[\"'`]|[*_]{1,3})?[ \\t]{0,3}(?:(?:is|hai|was)[ \\t]{0,3})?(=>|->|:=|:-|[=:>|])(?:[*_]{1,3}(?=[ \\t]))?"
                    + "[ \\t]{0,3}(?:\\r?\\n[ \\t]{0,8})?(?:\\[(?=\\\\?[\"']))?(\\\\?[\"'`])?"
                    + "|[ \\t]{1,3}(?:(is|hai|was|-)[ \\t]{1,3})?(\\\\?[\"'`])?",
            Pattern.CASE_INSENSITIVE);

    /** The next field after an unquoted JSON value: {@code null,"user":}. */
    private static final Pattern NEXT_QUOTED_FIELD = Pattern.compile(",[\\[{]{0,2}\\\\?[\"'][A-Za-z_][A-Za-z0-9_-]{0,60}\\\\?[\"']:");
    /** The same without quotes, which counts only after a plain JSON value: a password may hold a comma. */
    private static final Pattern NEXT_FIELD = Pattern.compile(",[A-Za-z_][A-Za-z0-9_-]{0,60}:");
    private static final Pattern JSON_LITERAL = Pattern.compile("null|true|false|\\d{1,20}");

    /** An object or list where a value would be: {@code "password":{"type":"string"}} in a schema. */
    private static final Pattern NESTED = Pattern.compile("[\\[{]\\s{0,20}\\\\?[\"'\\[{].*", Pattern.DOTALL);

    /** The line under a Markdown table's header: {@code |---|---|}. */
    private static final Pattern TABLE_RULE = Pattern.compile("[ \\t]{0,8}\\|[ \\t]{0,8}:?-{2}");

    /** A web address with no user part, such as a token endpoint. */
    private static final Pattern PLAIN_URL = Pattern.compile("(?i)https?://[^@]*");

    /** Text shown to a user about a password, such as 'Show password' or "Password is required". */
    private static final Pattern INTERFACE_TEXT = Pattern.compile(
            "(?i)(?=.*\\b(?:show|hide|enter|is|are|your|the|a|must|please|forgot|reset|change|confirm|new|invalid|wrong)\\b)[^0-9@#$%^&*_=+]* [^0-9@#$%^&*_=+]*|.* (?:characters?|chars|digits)\\b.*");

    /** Letters joined by underscores: a name such as {@code config_api_key} as often as a key. */
    private static final Pattern WORDS = Pattern.compile("[A-Za-z_]++");

    /** One unbroken run, for keys made only of letters or only of digits. */
    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9_-]{12,}+");

    /** Ordinary words that follow "password:" in documentation, forms and error messages. */
    private static final Set<String> PLAIN_WORDS = Set.of("required", "optional", "missing", "invalid", "incorrect",
            "wrong", "expired", "reset", "changed", "none", "null", "nil", "true", "false", "undefined", "empty",
            "string", "text", "hidden", "redacted", "removed", "masked", "must", "should", "minimum", "forgot",
            "forgotten", "unknown", "same", "yes", "no", "not", "the", "your", "see", "please",
            "await", "new", "this", "self", "correct", "broken", "weak", "strong", "locked", "blocked", "leaked",
            "compromised", "stored", "saved", "working", "default", "here", "too", "still", "also", "now", "safe");

    /** A template, a mask or a placeholder: {@code ${DB_PASSWORD}}, {@code <password>}, {@code ****}, {@code [SECRET_1]}. */
    private static final Pattern TEMPLATE = Pattern.compile("\\$\\{.*|\\$\\(.*|\\$[A-Z_][A-Z0-9_]*|%[A-Z_]+%|<[A-Za-z][A-Za-z _.:-]*>?|\\{\\{.*"
            + "|\\[\\u200b?[A-Z]{1,8}(?:_\\d{1,6})?\\]?|[*\u2022xX.#_-]+|(?i:your|my|the)[_-][A-Za-z_-]+");

    /** Unquoted code that reads a secret from elsewhere. Digits and other symbols mean it is a value. */
    private static final Pattern CODE = Pattern.compile("(?i)[a-z_][a-z_.]*\\([a-z_.,'\\[\\]]*\\)?|[a-z_]+\\.[a-z_.]*\\([a-z0-9_.,'()]*|\\$[a-z_]+\\[.*|(?:n?var|n)?char2?\\(\\d+\\)?|string\\(\\d+\\)?|(?:var)?binary\\(\\d+\\)?|[\\[{(][a-z_.: -]*[\\])}]?"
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
        findUrlPasswords(folded, original, found);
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

    /**
     * The password in {@code scheme://user:password@host}. People paste passwords that were never
     * percent-encoded, so the password may itself hold '@' or '/'. It ends at the last '@' before
     * the path. When there is none before the first '/', that slash is part of the password, unless
     * this is a web address with a port ({@code https://host:8443/@name}). A quote or bracket around
     * the URL ends it.
     */
    private static void findUrlPasswords(String text, String original, List<PiiDetector.Match> out) {
        Matcher user = URL_USER.matcher(text);
        int from = 0;
        while (from < text.length() && user.find(from)) {
            int start = user.end();
            from = start;
            int limit = Math.min(text.length(), start + 1024);
            char closer = user.start() == 0 ? 0 : closerOf(text.charAt(user.start() - 1));
            int at = -1;
            for (int i = start; i < limit; i++) {
                char ch = text.charAt(i);
                if (Character.isWhitespace(ch) || ch == closer || (ch == '/' && at >= 0)) {
                    break;
                }
                if (ch == '@') {
                    at = i;
                }
            }
            if (at <= start) {
                continue;
            }
            String value = text.substring(start, at);
            boolean web = text.regionMatches(true, user.start(), "http", 0, 4) || text.regionMatches(true, user.start(), "ws", 0, 2);
            if (!(web && PORT.matcher(value).matches()) && !TEMPLATE.matcher(value).matches()) {
                add(start, at, original, out);
                from = at;
            }
        }
    }

    /** The character that ends a URL written right after {@code opener}, or 0. */
    private static char closerOf(char opener) {
        return switch (opener) {
            case '"', '\'', '`' -> opener;
            case '<' -> '>';
            default -> 0;
        };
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
            int nameEnd = nameEnd(text, label);
            if (nameEnd < 0 || !separator.region(nameEnd, text.length()).lookingAt()) {
                continue;
            }
            String symbol = separator.group(1);
            // "dbpassword" and "PASSWORD_PROD" are setting names only when a symbol follows them.
            boolean plainName = startsWord(text, label.start()) && nameEnd == label.end();
            if ((symbol == null && !plainName) || (">".equals(symbol) && !isXmlTag(text, label.start()))
                    || ("|".equals(symbol) && !isTableCell(text, label.start()))) {
                continue;
            }
            boolean nextLine = separator.group().indexOf('\n') >= 0;
            String quote = separator.group(2) != null ? separator.group(2) : separator.group(4);
            int start = separator.end();
            int limit = Math.min(text.length(), start + LOOK_AHEAD);
            if (quote == null && NESTED.matcher(text).region(start, Math.min(limit, start + 30)).matches()) {
                continue;
            }
            int close = quote == null ? -1 : closingQuote(text, start, limit, quote);
            int end = close >= 0 ? close : wordEnd(text, start, limit, quote, symbol);
            if (end <= start) {
                continue;
            }
            boolean password = label.group(1) != null;
            Assignment a = new Assignment(label.group(), password, symbol, separator.group(3), close >= 0,
                    isCommandLineFlag(text, label.start()), start == nameEnd + 1 || close >= 0, endsLine(text, end));
            String value = text.substring(start, end);
            if (nextLine && !(password && isMixed(value) && a.endsLine())) {
                continue;
            }
            if (isSecretValue(value, a)) {
                if (end == limit) {
                    end = wordEnd(text, start, text.length(), quote, symbol);
                }
                add(start, end, original, out);
                from = end; // never rescans a masked value, so this stays linear
            }
        }
    }

    /**
     * How a label and a value are joined. {@code tight}: no space between them, or the value is quoted,
     * as in a settings file rather than in code or prose.
     */
    private record Assignment(String label, boolean password, String symbol, String word, boolean quoted, boolean flag,
                              boolean tight, boolean endsLine) {
    }

    /** The end of the setting name that starts with this label, or -1 when the label is part of another word. */
    private static int nameEnd(String text, Matcher label) {
        Matcher suffix = NAME_SUFFIX.matcher(text).region(label.end(), text.length());
        int end = suffix.lookingAt() ? suffix.end() : label.end();
        String rest = text.substring(label.end(), end);
        boolean plural = rest.startsWith("s");
        String word = label.group().toLowerCase(Locale.ROOT);
        // "tokens" and "secrets" count or group things; "passwords:" and "api_keys:" hold values.
        if ((plural && (word.equals("token") || word.startsWith("secret") || word.equals("pass"))) || ABOUT.matcher(rest).matches()
                || (end < text.length() && Character.isLetterOrDigit(text.charAt(end)))
                || (end + 1 < text.length() && text.charAt(end) == '_' && Character.isLetterOrDigit(text.charAt(end + 1)))) {
            return -1;
        }
        return end;
    }

    /** The label starts a word, or a part of one: {@code DB_PASSWORD}, {@code dbPassword}. */
    private static boolean startsWord(String text, int at) {
        if (at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1))) {
            return true;
        }
        return Character.isUpperCase(text.charAt(at)) && !Character.isUpperCase(text.charAt(at - 1));
    }

    /** The label is the first cell of a Markdown table row, and not of its header: {@code | password | value |}. */
    private static boolean isTableCell(String text, int at) {
        int i = at;
        while (i > 0 && at - i < 40 && text.charAt(i - 1) != '|' && text.charAt(i - 1) != '\n') {
            i--;
        }
        if (i == 0 || text.charAt(i - 1) != '|') {
            return false;
        }
        for (int j = i - 1; j > 0 && text.charAt(j - 1) != '\n'; j--) {
            if (!Character.isWhitespace(text.charAt(j - 1))) {
                return false;
            }
        }
        int line = text.indexOf('\n', at);
        return line < 0 || !TABLE_RULE.matcher(text).region(line + 1, text.length()).lookingAt();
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
            if ((ch == '|' && "|".equals(symbol)) || (ch == ',' && startsNextField(text, start, end, limit))) {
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

    private static boolean startsNextField(String text, int start, int comma, int limit) {
        return NEXT_QUOTED_FIELD.matcher(text).region(comma, limit).lookingAt()
                || (NEXT_FIELD.matcher(text).region(comma, limit).lookingAt()
                        && JSON_LITERAL.matcher(text).region(start, comma).matches());
    }

    private static boolean isNextQueryParameter(String text, int at, int limit) {
        int i = at;
        while (i < limit && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_' || text.charAt(i) == '-')) {
            i++;
        }
        return i > at && i < limit && text.charAt(i) == '=';
    }

    private static boolean isSecretValue(String value, Assignment a) {
        int bareEnd = value.length();
        while (bareEnd > 0 && "!?.,;:".indexOf(value.charAt(bareEnd - 1)) >= 0) {
            bareEnd--;
        }
        String bare = value.substring(0, bareEnd);
        if (value.length() < 4 || isStub(value) || TEMPLATE.matcher(value).matches()
                || (!a.quoted() && CODE.matcher(value).matches()) || SETTING_NAME.matcher(value).matches()
                || PLAIN_WORDS.contains(bare.toLowerCase(Locale.ROOT)) 
                || (value.length() <= 120 && INTERFACE_TEXT.matcher(value).matches())
                || (!a.quoted() && isSameName(value, a.label()))) {
            return false;
        }
        boolean mixed = isMixed(value);
        boolean assigned = "=".equals(a.symbol()) || ":=".equals(a.symbol());
        if (a.label().equalsIgnoreCase("pass")) {
            // "pass" is also a ticket or a test result ("boarding pass: AB12CD"), so ask for more.
            return value.length() >= 6 && mixed && a.symbol() != null
                    && (assigned || value.chars().anyMatch(c -> !Character.isLetterOrDigit(c) && " -_/.".indexOf(c) < 0))
                    && value.indexOf(' ') < 0;
        }
        if (!a.password()) {
            // Key and token labels are common in prose and code ("token: 482913", "secret: Friday").
            if (value.indexOf(' ') >= 0 || PLAIN_URL.matcher(value).matches()) {
                return false;
            }
            if (mixed && !WORDS.matcher(value).matches()) {
                return value.length() >= 8 && (a.quoted() || TOKEN_CHARS.matcher(value).matches())
                        && (a.symbol() != null || a.flag() || value.chars().filter(Character::isDigit).count() >= 2);
            }
            // A long value without a mix counts in a settings file, but not when it is a variable's name.
            return !a.label().equalsIgnoreCase("token") && PLAIN_KEY.matcher(value).matches()
                    && !squash(value).endsWith(squash(a.label()))
                    && ((assigned && a.tight()) || (a.symbol() != null && (!assigned || a.quoted()) && value.length() >= 16
                            && value.chars().allMatch(Character::isLetterOrDigit) && (a.quoted() || a.endsLine())));
        }
        if (assigned || a.flag() || (a.quoted() && a.symbol() != null)) {
            return true;
        }
        boolean digits = value.length() >= 6 && value.chars().allMatch(Character::isDigit);
        if (a.symbol() != null) {
            // "password: butterfly" on its own line is a value; "password: ask your admin" is a sentence.
            return mixed || a.endsLine() || digits;
        }
        if (value.length() < 6) {
            return false;
        }
        // "my password is broken!" is a complaint; "my password is Sunshine!" is probably the password.
        boolean capitalised = bare.chars().anyMatch(Character::isUpperCase) && bare.chars().anyMatch(Character::isLowerCase);
        return isMixed(bare) || (mixed && capitalised) || (digits && a.word() != null);
    }

    /** {@code this.passwords = passwords}: the value is a variable named like the label. */
    private static boolean isSameName(String value, String label) {
        String v = squash(value);
        String l = squash(label);
        return v.equals(l) || v.equals(l + "s");
    }

    private static String squash(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[ _-]", "");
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
