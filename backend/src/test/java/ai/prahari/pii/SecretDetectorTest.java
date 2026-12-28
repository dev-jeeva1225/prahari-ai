package ai.prahari.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SecretDetectorTest {

    private static final Set<PiiType> SECRET = EnumSet.of(PiiType.SECRET);

    private static List<String> secrets(String text) {
        return PiiDetector.detect(text, SECRET).stream().map(PiiDetector.Match::value).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            DB_PASSWORD=orchid-77                           | orchid-77
            dbPassword: marigold                            | marigold
            my password is Rain@2020, please help           | Rain@2020
            mera password Ganga@77 hai                      | Ganga@77
            {"apiKey":"k9f3-example-21ab"}                  | k9f3-example-21ab
            /items?api_key=abc123example&page=2             | abc123example
            tool --password Jasmine_55 run                  | Jasmine_55
            <password>Neem!tree7</password>                 | Neem!tree7
            passphrase: "coconut lane seventeen"            | coconut lane seventeen
            Authorization: Bearer example-token-0042        | example-token-0042
            postgres://app:Lotus%4099@db.internal/orders    | Lotus%4099
            jwt eyJhbGciOiJub25lIn0.eyJzdWIiOiIyIn0. ok?    | eyJhbGciOiJub25lIn0.eyJzdWIiOiIyIn0.
            """)
    void findsCredentials(String text, String value) {
        assertThat(secrets(text)).containsExactly(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"password\":null,\"user\":\"ravi\"}", "my password is wrong!", "PASSWORD_MIN_LENGTH=12345",
            "client_secret=client_secret", "https://example.org:9443/feed/@asha", "boarding pass: AB12CD",
            "How do I reset my password?", "My password is wrong", "password: required", "password: ${DB_PASSWORD}",
            "password = os.environ['DB_PASSWORD']", "const password = await prompt()", "api_key: YOUR_API_KEY",
            "api_key=\"pk_live_...\"", "apiKey: PRAHARI_API_KEY", "max_tokens=4096", "token: 482913",
            "type ApiKey = z.infer<typeof KeySchema>", "show ? 'Hide password' : 'Show password'",
            "sign in with email and password (created on start)", "Password: ********",
            "commit 8f14e45fceea167a5a36dedd4bea2543a1b2c3d4", "-----BEGIN PRIVATE KEY----- is the header line"})
    void leavesProseCodeAndReferencesAlone(String text) {
        assertThat(secrets(text)).isEmpty();
    }

    @Test
    void masksAWholePrivateKeyEvenWhenItsEndIsCutOff() {
        String cut = "-----BEGIN RSA PRIVATE KEY-----\nRXhhbXBsZURhdGFFeGFtcGxl\nRXhhbXBsZQ==";
        String whole = cut + "\n-----END RSA PRIVATE KEY-----";
        assertThat(secrets("key:\n" + whole + "\nthanks")).containsExactly(whole);
        assertThat(secrets(cut)).containsExactly(cut);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            my password is My_Dog#2020                      | My_Dog#2020
            password=$ecret123                              | $ecret123
            my password is Rain@2020... please help         | Rain@2020
            {"password": "ab12\\"cd34EF", "x":1}            | ab12\\"cd34EF
            my password is: Rain@2020                       | Rain@2020
            DB_PASS=Rain@2020                               | Rain@2020
            PGPASSWORD=Rain@2020                            | Rain@2020
            SECRET_KEY_BASE=0a1b2c3d4e5f60718293            | 0a1b2c3d4e5f60718293
            JWT_SECRET=mysupersecretvalue                   | mysupersecretvalue
            **Password:** Rain@2020                         | Rain@2020
            password -> Rain@2020                           | Rain@2020
            password: <hunter2>                             | <hunter2>
            my password is 48291377                         | 48291377
            passphrase: "correct horse token battery"       | correct horse token battery
            redis://:Rain@2020@cache:6379                   | Rain@2020
            postgres://app:pa/ss1@db.example.com/x          | pa/ss1
            {"password":48291377,"remember":false}          | 48291377
            {"password": 48291377}                          | 48291377
            curl -u admin:Rain@2020 https://api.example.com | Rain@2020
            """)
    void unusualPasswordsAreMaskedWhole(String text, String value) {
        assertThat(secrets(text)).containsExactly(value);
    }

    @Test
    void aPasswordThatOverlapsAnEmailOrUpiIsNeverCut() {
        Set<PiiType> all = EnumSet.copyOf(PiiType.STANDARD);
        all.add(PiiType.SECRET);
        for (String password : List.of("pa$$word1", "s3cr#t-key", "k9!Zq7", "$ecret99", "Lotus9")) {
            for (String host : List.of("db.example.com", "db")) {
                String text = "postgres://app:" + password + "@" + host + "/orders";
                RedactionSession s = new RedactionSession(all, List.of(), NameFinder.OFF);
                String masked = s.redact(text);
                assertThat(masked).as(text).startsWith("postgres://app:[").endsWith("/orders");
                assertThat(s.restore(masked)).isEqualTo(text);
            }
        }
    }

    @Test
    void aValueLongerThanEveryLimitIsMaskedWhole() {
        String value = "aB3d".repeat(5_000);
        assertThat(secrets("api_key=" + value + " end")).containsExactly(value);
        String jwt = "eyJhbGciOiJIUzI1NiJ9." + value + ".c2lnbmF0dXJl";
        assertThat(secrets("jwt " + jwt + " end")).containsExactly(jwt);
    }

    @Test
    void secretsAreOptInAndRestoredExactly() {
        String text = "password=Rain@2020 then password=rain@2020";
        assertThat(PiiType.STANDARD).doesNotContain(PiiType.SECRET, PiiType.PERSON);
        assertThat(new RedactionSession(PiiType.STANDARD).redact(text)).isEqualTo(text);

        RedactionSession s = new RedactionSession(SECRET);
        String masked = s.redact(text);
        // Case matters in a password: two placeholders, not one.
        assertThat(masked).isEqualTo("password=[SECRET_1] then password=[SECRET_2]");
        assertThat(s.restore(masked)).isEqualTo(text);
        assertThat(secrets(masked)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"password ", "password=", "eyJ", "sk-a", "a://b:", "a://b:c@", "password: \"a a ", "| password | ", "token:'", "bearer ",
            "-----BEGIN PRIVATE KEY-----", "-----BEGIN PRIVATE KEY----- AAAAAAAAAAAAAAAAAAAA "})
    void hostileInputStaysFast(String unit) {
        String text = unit.repeat(200_000 / unit.length());
        // Milliseconds when linear; many seconds if a pattern turns quadratic.
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(3), () -> PiiDetector.detect(text, SECRET));
    }

    @ParameterizedTest
    @ValueSource(strings = {"password: %a.", "password: %a.(", "password: '%a ", "password=%x1", "%a@", "%a.", "%password: ",
            "a@%a.", "http://%a:", "eyJ%a.", "token_%a_", "password: %_", "Flat 3, %a, "})
    void aSmallProductionStackIsEnough(String shape) throws Exception {
        String text = shape.substring(0, shape.indexOf('%')) + shape.substring(shape.indexOf('%') + 1).repeat(20_000);
        Set<PiiType> all = EnumSet.copyOf(PiiType.STANDARD);
        all.add(PiiType.SECRET);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        // The Docker image runs with -Xss512k.
        Thread t = new Thread(null, () -> PiiDetector.detect(text, all), "small-stack", 512 * 1024);
        t.setUncaughtExceptionHandler((thread, e) -> failure.set(e));
        t.start();
        t.join(20_000);
        assertThat(t.isAlive()).isFalse();
        assertThat(failure.get()).isNull();
    }

    @Test
    void veryLongValuesDoNotOverflowTheStack() {
        assertThatCode(() -> secrets("eyJ" + "a".repeat(200_000) + ".b" + " password=" + "x1".repeat(100_000)))
                .doesNotThrowAnyException();
    }
}
