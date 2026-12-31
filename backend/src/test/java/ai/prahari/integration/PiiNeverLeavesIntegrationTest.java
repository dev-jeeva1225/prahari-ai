package ai.prahari.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.Policy;

/**
 * Proof that personal data never leaves the gateway: the provider here is a real HTTP server, and
 * the tests read the exact request bodies it received.
 */
class PiiNeverLeavesIntegrationTest extends IntegrationTestBase {

    /** Raw values sent by the caller. Each must be absent from every byte that reaches the provider. */
    private static final List<String> RAW = List.of(
            "2345 6789 0124",          // Aadhaar, valid Verhoeff digit
            "8645 5678 4563 2378",     // labelled Aadhaar, no checksum (16-digit VID shape)
            "ABCPE1234F",              // PAN
            "4111 1111 1111 1111",     // card, valid Luhn digit
            "9876543210",              // phone
            "ravi.kumar@okaxis",       // UPI
            "ravi@example.com");       // email

    private static final String PROMPT = "Aadhaar " + RAW.get(0) + ", my aadhar number - " + RAW.get(1)
            + ", PAN " + RAW.get(2) + ", card " + RAW.get(3) + ", phone " + RAW.get(4)
            + ", UPI " + RAW.get(5) + ", mail " + RAW.get(6) + ".";

    private static final String ANSWER = "Noted [AADHAAR_1] and [PHONE_1].";

    @BeforeEach
    void stubUpstream() {
        UPSTREAM.resetAll();
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.stream", com.github.tomakehurst.wiremock.client.WireMock.equalTo("true")))
                .atPriority(1)
                .willReturn(aResponse().withHeader("Content-Type", "text/event-stream").withBody(sse())));
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .atPriority(2)
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"capture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"%s"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                        """.formatted(ANSWER))));
    }

    private static String sse() {
        String chunk = "{\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"capture-model\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":%s},\"finish_reason\":%s}]}";
        // The placeholder is split across chunks, as real streams do.
        return "data: " + chunk.formatted("\"Noted [AADH\"", "null") + "\n\n"
                + "data: " + chunk.formatted("\"AAR_1] and [PHONE_1].\"", "null") + "\n\n"
                + "data: " + chunk.formatted("\"\"", "\"stop\"") + "\n\n"
                + "data: [DONE]\n\n";
    }

    private String request(boolean stream) {
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.put("stream", stream);
        var messages = node.putArray("messages");
        messages.addObject().put("role", "system").put("content", "You are a support assistant.");
        // History carries personal data too.
        messages.addObject().put("role", "user").put("content", "Earlier I gave you " + RAW.get(4));
        messages.addObject().put("role", "assistant").put("content", "Thanks, noted.");
        messages.addObject().put("role", "user").put("content", PROMPT + " " + uniqueText());
        return mapper.writeValueAsString(node);
    }

    private static String onlyUpstreamBody() {
        List<LoggedRequest> requests = UPSTREAM.findAll(
                com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(urlEqualTo("/v1/chat/completions")));
        assertThat(requests).hasSize(1);
        return requests.getFirst().getBodyAsString();
    }

    private static void assertNoRawValues(String sentUpstream) {
        for (String raw : RAW) {
            assertThat(sentUpstream).as("raw value %s reached the provider", raw).doesNotContain(raw);
            // Also catch the value with its separators removed or changed.
            assertThat(sentUpstream.replaceAll("[ -]", "")).doesNotContain(raw.replaceAll("[ -]", ""));
        }
        assertThat(sentUpstream).contains("[AADHAAR_1]", "[AADHAAR_2]", "[PAN_1]", "[CARD_1]",
                "[PHONE_1]", "[UPI_1]", "[EMAIL_1]");
    }

    @Test
    void providerReceivesOnlyPlaceholders() throws Exception {
        var r = chat(key().plaintext(), request(false));

        assertThat(r.statusCode()).isEqualTo(200);
        assertNoRawValues(onlyUpstreamBody());
        // The caller still gets the real values back.
        assertThat(json(r).at("/choices/0/message/content").stringValue())
                .isEqualTo("Noted " + RAW.get(0) + " and " + RAW.get(4) + ".");
    }

    @Test
    void streamingProviderReceivesOnlyPlaceholders() throws Exception {
        var r = chat(key().plaintext(), request(true));

        assertThat(r.statusCode()).isEqualTo(200);
        assertNoRawValues(onlyUpstreamBody());
        assertThat(r.body()).contains(RAW.get(0)).contains(RAW.get(4)).doesNotContain("[AADHAAR_1]");
    }

    @Test
    void callerCanSeeTheMaskedPromptThatWasSent() throws Exception {
        var r = chat(key().plaintext(), request(false), "x-prahari-show-redacted", "true");

        String header = r.headers().firstValue("x-prahari-redacted-prompt").orElseThrow();
        String shown = new String(Base64.getUrlDecoder().decode(header), StandardCharsets.UTF_8);
        String sent = mapper.readTree(onlyUpstreamBody()).at("/messages/3/content").stringValue();
        assertThat(shown).isEqualTo(sent).contains("[AADHAAR_2]");
        assertNoRawValues(shown + " [AADHAAR_1] [PAN_1] [CARD_1] [PHONE_1] [UPI_1] [EMAIL_1]");
    }

    @Test
    void maskedPromptIsOnlyShownWhenAsked() throws Exception {
        var r = chat(key().plaintext(), request(false));

        assertThat(r.headers().firstValue("x-prahari-redacted-prompt")).isEmpty();
    }

    @Test
    void secretsNeverReachTheProviderWhenThePolicyMasksThem() throws Exception {
        Set<PiiType> types = java.util.EnumSet.copyOf(PiiType.STANDARD);
        types.add(PiiType.SECRET);
        Policy withSecrets = policies.insert(new Policy(null, tenantId(), "secrets-" + UUID.randomUUID(),
                Policy.PiiMode.REDACT, types, true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true, List.of()));
        String password = "Rain@2020-" + UUID.randomUUID().toString().substring(0, 8);
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.putArray("messages").addObject().put("role", "user")
                .put("content", "The app fails with DB_PASSWORD=" + password + " why? " + uniqueText());

        var r = chat(key(withSecrets, null).plaintext(), mapper.writeValueAsString(node));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(onlyUpstreamBody()).doesNotContain(password).contains("DB_PASSWORD=[SECRET_1]");
        assertThat(r.headers().firstValue("x-prahari-redaction-types")).hasValue("SECRET=1");
    }

    @Test
    void accountsAddressesAndDenyListedTermsNeverReachTheProvider() throws Exception {
        Policy withTerms = policies.insert(new Policy(null, tenantId(), "terms-" + UUID.randomUUID(), Policy.PiiMode.REDACT,
                PiiType.STANDARD, true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true,
                List.of("Project Orion")));
        String account = "50100234567891";
        String address = "Flat 302, Sai Residency, Madhapur, Hyderabad 500081";
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.putArray("messages").addObject().put("role", "user").put("content",
                "For project orion, refund a/c " + account + " and ship to " + address + ". " + uniqueText());

        var r = chat(key(withTerms, null).plaintext(), mapper.writeValueAsString(node));

        assertThat(r.statusCode()).isEqualTo(200);
        String sent = onlyUpstreamBody();
        assertThat(sent).doesNotContain(account).doesNotContain("Sai Residency").doesNotContain("500081")
                .doesNotContainIgnoringCase("project orion")
                .contains("[CUSTOM_1]", "[ACCOUNT_1]", "[ADDRESS_1]");
    }

    @Test
    void policyNeedingNamesFailsClosedWhenNameDetectionIsOff() throws Exception {
        // The test server runs with name detection off, like the default deployment. A policy that
        // still asks for PERSON (saved directly, past the dashboard's check) must not send the
        // prompt upstream with names in it.
        Set<PiiType> withNames = java.util.EnumSet.copyOf(PiiType.STANDARD);
        withNames.add(PiiType.PERSON);
        Policy names = policies.insert(new Policy(null, tenantId(), "names-" + UUID.randomUUID(), Policy.PiiMode.REDACT,
                withNames, true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true, List.of()));
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.putArray("messages").addObject().put("role", "user").put("content",
                "My name is Kiran Deshpande. " + uniqueText());

        var r = chat(key(names, null).plaintext(), mapper.writeValueAsString(node));

        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(json(r).at("/error/code").stringValue()).isEqualTo("pii_detector_unavailable");
        assertThat(r.headers().firstValue("Retry-After")).hasValue("15");
        assertThat(UPSTREAM.findAll(com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
                urlEqualTo("/v1/chat/completions")))).isEmpty();
    }

    @Test
    void everyContentPartWithTextIsMaskedWhateverItsType() throws Exception {
        for (String type : List.of("\"type\":\"input_text\",", "\"type\":\"text\",", "")) {
            stubUpstream();
            var r = chat(key().plaintext(), """
                    {"model":"%s","messages":[{"role":"user","content":[{%s"text":"My PAN is %s %s"}]}]}
                    """.formatted(CAPTURE_ALIAS, type, RAW.get(2), uniqueText()));
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(onlyUpstreamBody()).doesNotContain(RAW.get(2)).contains("[PAN_1]");
        }
    }

    @Test
    void nestedTextAndEchoedReasoningAreMasked() throws Exception {
        var r = chat(key().plaintext(), """
                {"model":"%1$s","messages":[
                 {"role":"assistant","content":"Hi","reasoning":"PAN %2$s","reasoning_content":"PAN %2$s",
                  "reasoning_details":[{"type":"reasoning.text","text":"PAN %2$s"}]},
                 {"role":"user","content":[{"type":"refusal","refusal":"PAN %2$s"},
                  {"type":"tool_result","content":[{"type":"text","text":"PAN %2$s"}]},{"type":"x","content":["PAN %2$s"]}]}]}
                """.formatted(CAPTURE_ALIAS, RAW.get(2)));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(onlyUpstreamBody()).doesNotContain(RAW.get(2)).contains("[PAN_1]");
    }

    @Test
    void contentThatCannotBeReadIsRejectedInsteadOfForwarded() throws Exception {
        for (String content : List.of("{\"text\":\"PAN " + RAW.get(2) + "\"}", "[\"PAN " + RAW.get(2) + "\"]",
                "[{\"type\":\"text\",\"text\":{\"value\":\"PAN " + RAW.get(2) + "\"}}]", "5")) {
            var r = chat(key().plaintext(), "{\"model\":\"" + CAPTURE_ALIAS + "\",\"messages\":[{\"role\":\"user\",\"content\":" + content + "}]}");
            assertThat(r.statusCode()).as(content).isEqualTo(400);
            assertThat(json(r).at("/error/param").stringValue()).isEqualTo("messages");
        }
        assertThat(UPSTREAM.getAllServeEvents()).isEmpty();
    }
}
