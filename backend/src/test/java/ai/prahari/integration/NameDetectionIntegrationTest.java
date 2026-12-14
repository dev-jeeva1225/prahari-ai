package ai.prahari.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ai.prahari.pii.NameFinder;
import ai.prahari.pii.PiiType;
import ai.prahari.tenancy.Policy;

/**
 * Person names end to end with a ready (fake) model: the provider sees placeholders only, and the
 * caller gets the names back, in JSON and in a stream where the placeholder is split.
 */
class NameDetectionIntegrationTest extends IntegrationTestBase {

    private static final String NAME = "Kiran Deshpande";
    private static final List<String> KNOWN_NAMES = List.of(NAME, "Ravi Kumar", "kiran deshpande", "ravi kumar");

    /** Finds the {@link #KNOWN_NAMES} wherever they appear, like a model that is loaded and answering. */
    private static final NameFinder READY = new NameFinder() {
        @Override
        public Status status() {
            return Status.READY;
        }

        @Override
        public List<Span> find(String text) {
            List<Span> out = new ArrayList<>();
            for (String name : KNOWN_NAMES) {
                for (int i = text.indexOf(name); i >= 0; i = text.indexOf(name, i + name.length())) {
                    out.add(new Span(i, i + name.length()));
                }
            }
            out.sort(java.util.Comparator.comparingInt(Span::start));
            return out;
        }
    };

    @BeforeEach
    void readyModelAndUpstream() {
        names.use(READY);
        UPSTREAM.resetAll();
        String chunk = "{\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"capture-model\","
                + "\"choices\":[{\"index\":0,\"delta\":{\"content\":%s},\"finish_reason\":%s}]}";
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(matchingJsonPath("$.stream", equalTo("true")))
                .atPriority(1)
                .willReturn(aResponse().withHeader("Content-Type", "text/event-stream").withBody(
                        "data: " + chunk.formatted("\"Hello [PERS\"", "null") + "\n\n"
                                + "data: " + chunk.formatted("\"ON_1], noted.\"", "\"stop\"") + "\n\n"
                                + "data: [DONE]\n\n")));
        UPSTREAM.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .atPriority(2)
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"capture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"Hello [PERSON_1], noted."},
                         "finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                        """)));
    }

    @AfterEach
    void namesOff() {
        names.reset();
    }

    private String keyWithNames() {
        Set<PiiType> types = EnumSet.copyOf(PiiType.RULE_BASED);
        types.add(PiiType.PERSON);
        Policy policy = policies.insert(new Policy(null, tenantId(), "names-" + UUID.randomUUID(), Policy.PiiMode.REDACT,
                types, true, true, 0.9, 3600, Set.of(), 1000, 1_000_000, true, List.of()));
        return key(policy, null).plaintext();
    }

    private String request(boolean stream) {
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.put("stream", stream);
        node.putArray("messages").addObject().put("role", "user")
                .put("content", "My name is " + NAME + ", the refund is late. " + uniqueText());
        return mapper.writeValueAsString(node);
    }

    private static String sentUpstream() {
        var requests = UPSTREAM.findAll(postRequestedFor(urlEqualTo("/v1/chat/completions")));
        assertThat(requests).hasSize(1);
        return requests.getFirst().getBodyAsString();
    }

    @Test
    void theProviderSeesAPlaceholderAndTheCallerGetsTheNameBack() throws Exception {
        var r = chat(keyWithNames(), request(false));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(sentUpstream()).doesNotContain(NAME).contains("[PERSON_1]");
        assertThat(json(r).at("/choices/0/message/content").stringValue()).isEqualTo("Hello " + NAME + ", noted.");
        assertThat(r.headers().firstValue("x-prahari-redaction-types")).hasValue("PERSON=1");
    }

    @Test
    void aSplitPlaceholderInAStreamIsRestored() throws Exception {
        var r = chat(keyWithNames(), request(true));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(sentUpstream()).doesNotContain(NAME).contains("[PERSON_1]");
        assertThat(r.body()).contains(NAME).doesNotContain("[PERS");
    }

    @Test
    void policiesWithoutNamesNeverCallTheModel() throws Exception {
        names.use(new NameFinder() {
            @Override
            public Status status() {
                return Status.READY;
            }

            @Override
            public List<Span> find(String text) {
                throw new AssertionError("the model must not be called");
            }
        });

        var r = chat(key().plaintext(), request(false));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(sentUpstream()).contains(NAME);
    }

    // --- the shared cache --------------------------------------------------------------------
    // Cache entries are scoped by tenant, model and conversation, not by policy, so a policy that
    // masks names and one that does not share entries. Their prompts must never match each other:
    // one holds a raw name, the other a placeholder.

    private String cacheable(String content) {
        var node = mapper.createObjectNode();
        node.put("model", CAPTURE_ALIAS);
        node.putArray("messages").addObject().put("role", "user").put("content", content);
        return mapper.writeValueAsString(node);
    }

    private static int upstreamCalls() {
        return UPSTREAM.findAll(postRequestedFor(urlEqualTo("/v1/chat/completions"))).size();
    }

    @Test
    void anEntryWithARawNameNeverAnswersAPromptWithAPlaceholder() throws Exception {
        String rest = ", my refund for the blue jacket is late " + uniqueText();
        String[][] pairs = new String[][] {{"Ravi Kumar", NAME}, {"ravi kumar", "kiran deshpande"}};
        for (int n = 0; n < pairs.length; n++) {
            String[] pair = pairs[n];
            UPSTREAM.resetRequests();
            // Stored by a policy without PERSON: the raw name is in the cached prompt.
            var stored = chat(key().plaintext(), cacheable("My name is " + pair[0] + rest + n));
            assertThat(stored.headers().firstValue("x-prahari-cache")).get().isNotIn("exact", "semantic");

            var withNames = chat(keyWithNames(), cacheable("My name is " + pair[1] + rest + n));

            assertThat(withNames.statusCode()).isEqualTo(200);
            assertThat(withNames.headers().firstValue("x-prahari-cache")).as(pair[1]).get().isNotIn("exact", "semantic");
            assertThat(upstreamCalls()).isEqualTo(2);
        }
    }

    @Test
    void anEntryWithAPlaceholderNeverAnswersAPromptWithARawName() throws Exception {
        String rest = ", my refund for the red scarf is late " + uniqueText();
        String[][] pairs = new String[][] {{NAME, "Ravi Kumar"}, {"kiran deshpande", "ravi kumar"}};
        for (int n = 0; n < pairs.length; n++) {
            String[] pair = pairs[n];
            UPSTREAM.resetRequests();
            // Stored by a policy with PERSON: the cached prompt and answer hold [PERSON_1].
            var stored = chat(keyWithNames(), cacheable("My name is " + pair[0] + rest + n));
            assertThat(stored.headers().firstValue("x-prahari-cache")).get().isNotIn("exact", "semantic");

            var withoutNames = chat(key().plaintext(), cacheable("My name is " + pair[1] + rest + n));

            assertThat(withoutNames.statusCode()).isEqualTo(200);
            assertThat(withoutNames.headers().firstValue("x-prahari-cache")).as(pair[1]).get().isNotIn("exact", "semantic");
            assertThat(json(withoutNames).at("/choices/0/message/content").stringValue())
                    .doesNotContain(NAME).doesNotContain("kiran deshpande");
            assertThat(upstreamCalls()).isEqualTo(2);
        }
    }

    @Test
    void twoPoliciesThatMaskNamesShareAnEntryAndEachCallerGetsTheirOwnName() throws Exception {
        String rest = ", my refund for the green kettle is late " + uniqueText();
        UPSTREAM.resetRequests();
        var first = chat(keyWithNames(), cacheable("My name is " + NAME + rest));
        var second = chat(keyWithNames(), cacheable("My name is Ravi Kumar" + rest));

        assertThat(first.headers().firstValue("x-prahari-cache")).hasValue("miss");
        assertThat(second.headers().firstValue("x-prahari-cache")).hasValue("exact");
        assertThat(upstreamCalls()).isEqualTo(1);
        // The cached answer holds [PERSON_1]; each caller's own session restores it.
        assertThat(json(first).at("/choices/0/message/content").stringValue()).isEqualTo("Hello " + NAME + ", noted.");
        assertThat(json(second).at("/choices/0/message/content").stringValue()).isEqualTo("Hello Ravi Kumar, noted.");
    }
}
