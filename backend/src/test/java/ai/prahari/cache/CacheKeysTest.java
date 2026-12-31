package ai.prahari.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CacheKeysTest {

    private final ObjectMapper mapper = JsonMapper.builder().build();

    private ObjectNode request(String json) {
        return (ObjectNode) mapper.readTree(json);
    }

    private CacheKeys.Keys keys(String json) {
        return CacheKeys.of("prahari/fast", request(json), mapper);
    }

    @Test
    void whitespaceDoesNotChangeExactKey() {
        var a = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"reset   my password \"}]}");
        var b = keys("{\"messages\":[{\"role\":\"user\",\"content\":\" reset my password\"}]}");
        assertThat(a.exactHash()).isEqualTo(b.exactHash());
        assertThat(a.finalUserMessage()).isEqualTo("reset my password");
    }

    @Test
    void systemPromptChangesScope() {
        var a = keys("{\"messages\":[{\"role\":\"system\",\"content\":\"A\"},{\"role\":\"user\",\"content\":\"hi\"}]}");
        var b = keys("{\"messages\":[{\"role\":\"system\",\"content\":\"B\"},{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(a.scopeHash()).isNotEqualTo(b.scopeHash());
        assertThat(a.exactHash()).isNotEqualTo(b.exactHash());
    }

    @Test
    void outputParametersChangeScopeButOthersDoNot() {
        var base = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        var maxTokens = keys("{\"max_tokens\":10,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        var user = keys("{\"user\":\"u1\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(maxTokens.scopeHash()).isNotEqualTo(base.scopeHash());
        assertThat(user.scopeHash()).isEqualTo(base.scopeHash());
    }

    @Test
    void modelAliasChangesScope() {
        var r = request("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(CacheKeys.of("a", r, mapper).scopeHash()).isNotEqualTo(CacheKeys.of("b", r, mapper).scopeHash());
    }

    @Test
    void contentPartsAreReadAsText() {
        var parts = keys("{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}]}");
        assertThat(parts.finalUserMessage()).isEqualTo("hello");
    }

    @Test
    void indentationAndLineBreaksChangeTheExactKey() {
        var a = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"fix this:\\nif x:\\n    y()\\nz()\"}]}");
        var b = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"fix this:\\nif x:\\n    y()\\n    z()\"}]}");
        var c = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"fix this: if x: y() z()\"}]}");
        assertThat(a.exactHash()).isNotEqualTo(b.exactHash()).isNotEqualTo(c.exactHash());
        assertThat(a.finalUserMessage()).isEqualTo("fix this:\nif x:\n    y()\nz()");
    }

    @Test
    void imageInAnEarlierTurnMakesTheRequestIneligible() {
        var r = request("""
                {"messages":[
                  {"role":"user","content":[{"type":"image_url","image_url":{"url":"https://x/1.png"}},{"type":"text","text":"what is this?"}]},
                  {"role":"assistant","content":"A red car."},
                  {"role":"user","content":"what colour is it?"}]}""");
        assertThat(CacheKeys.ineligibilityReason(r, 0.3)).isEqualTo("non_text_content");
    }

    @Test
    void extraOutputParametersNamesAndToolCallsChangeScope() {
        var base = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        for (String extra : new String[] {"\"logit_bias\":{\"50256\":-100},", "\"top_k\":5,", "\"min_p\":0.1,",
                "\"repetition_penalty\":1.2,", "\"verbosity\":\"low\","}) {
            assertThat(keys("{" + extra + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}").scopeHash())
                    .as(extra).isNotEqualTo(base.scopeHash());
        }
        var named = keys("{\"messages\":[{\"role\":\"user\",\"name\":\"ravi\",\"content\":\"hi\"}]}");
        assertThat(named.scopeHash()).isNotEqualTo(base.scopeHash());
        var withToolCall = keys("""
                {"messages":[{"role":"assistant","content":null,"tool_calls":[{"id":"1","type":"function","function":{"name":"f","arguments":"{}"}}]},
                {"role":"tool","tool_call_id":"1","content":"ok"},{"role":"user","content":"hi"}]}""");
        var otherToolCall = keys("""
                {"messages":[{"role":"assistant","content":null,"tool_calls":[{"id":"1","type":"function","function":{"name":"g","arguments":"{}"}}]},
                {"role":"tool","tool_call_id":"1","content":"ok"},{"role":"user","content":"hi"}]}""");
        assertThat(withToolCall.scopeHash()).isNotEqualTo(otherToolCall.scopeHash());
    }

    @Test
    void missingTemperatureStaysCacheable() {
        assertThat(CacheKeys.ineligibilityReason(request("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"), 0.3))
                .isNull();
    }

    @Test
    void eligibilityReasons() {
        String user = "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]";
        assertThat(CacheKeys.ineligibilityReason(request("{" + user + "}"), 0.3)).isNull();
        assertThat(CacheKeys.ineligibilityReason(request("{\"temperature\":0.2," + user + "}"), 0.3)).isNull();
        assertThat(CacheKeys.ineligibilityReason(request("{\"temperature\":0.9," + user + "}"), 0.3))
                .startsWith("temperature_above");
        assertThat(CacheKeys.ineligibilityReason(request("{\"tools\":[]," + user + "}"), 0.3)).isEqualTo("tools_present");
        assertThat(CacheKeys.ineligibilityReason(request("{\"n\":2," + user + "}"), 0.3)).isEqualTo("multiple_choices");
        assertThat(CacheKeys.ineligibilityReason(request("{\"logprobs\":true," + user + "}"), 0.3))
                .isEqualTo("logprobs_requested");
        assertThat(CacheKeys.ineligibilityReason(
                request("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"},{\"role\":\"assistant\",\"content\":\"x\"}]}"), 0.3))
                .isEqualTo("last_message_not_user");
        assertThat(CacheKeys.ineligibilityReason(
                request("{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"image_url\",\"image_url\":{}}]}]}"), 0.3))
                .isEqualTo("non_text_content");
    }

    @Test
    void aParameterPrahariDoesNotKnowChangesScopeInAnyOrder() {
        var base = keys("{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        var ab = keys("{\"documents\":[\"a\"],\"seed\":1,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        var ba = keys("{\"seed\":1,\"documents\":[\"a\"],\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        var other = keys("{\"seed\":1,\"documents\":[\"b\"],\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(ab.scopeHash()).isNotEqualTo(base.scopeHash()).isEqualTo(ba.scopeHash()).isNotEqualTo(other.scopeHash());
        var stream = keys("{\"stream\":true,\"stream_options\":{\"include_usage\":true},\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
        assertThat(stream.scopeHash()).isEqualTo(base.scopeHash());
    }
}
