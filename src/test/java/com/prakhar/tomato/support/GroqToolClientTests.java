package com.prakhar.tomato.support;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GroqToolClientTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private SupportProviderStub provider;
    private HttpClient http;

    @BeforeEach
    void start() throws Exception {
        provider = new SupportProviderStub();
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
    }

    @AfterEach
    void stop() {
        provider.close();
        http.close();
    }

    private GroqToolClient client(String key) {
        return new GroqToolClient(http, json,
                new SupportAiProperties(key, "openai/gpt-oss-20b", provider.endpoint(), Duration.ofSeconds(1)));
    }

    @Test
    void sendsARealRequiredFunctionSchemaAndAcceptsOneAllowedCall() throws Exception {
        var invocation = client("fake-key").chooseTool("where is my order?");
        assertThat(invocation.id()).isEqualTo("call_fixture_1");
        assertThat(invocation.tool()).isEqualTo(SupportTool.GET_ORDER_STATUS);
        assertThat(provider.authorization).isEqualTo("Bearer fake-key");
        assertThat(provider.calls.get()).isEqualTo(1);
        var request = json.readTree(provider.requests.getFirst());
        assertThat(request.get("model").asString()).isEqualTo("openai/gpt-oss-20b");
        assertThat(request.get("tool_choice").asString()).isEqualTo("required");
        assertThat(request.get("parallel_tool_calls").asBoolean()).isFalse();
        assertThat(request.get("tools").size()).isEqualTo(3);
        assertThat(request.get("messages").get(1).get("content").asString()).isEqualTo("where is my order?");
        var schema = request.get("tools").get(0).get("function").get("parameters");
        assertThat(schema.get("properties").size()).isZero();
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"explain_order_delay", "unsupported_question"})
    void recognizesTheOtherRegisteredTools(String name) {
        provider.response = SupportProviderStub.tool(name, "{}");
        assertThat(client("fake-key").chooseTool("question").tool().wireName()).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"order_id\":\"forged\"}", "{\"customer_id\":\"forged\"}", "{\"sql\":\"SELECT 1\"}",
            "[]", "null", "", "{} {}", "{broken"})
    void rejectsArgumentsThatCouldChangeScopeOrAreMalformed(String args) {
        provider.response = SupportProviderStub.tool("get_order_status", args);
        invalidResponse();
    }

    @Test
    void rejectsUnregisteredTools() {
        provider.response = SupportProviderStub.tool("cancel_order", "{}");
        invalidResponse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{}", "{broken", "{} {}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"DELIVERED\"}}]}"})
    void refusesMissingTruncatedOrFreeTextAnswers(String raw) {
        provider.response = raw;
        invalidResponse();
    }

    @Test
    void rejectsMultipleToolCalls() throws Exception {
        var root = (tools.jackson.databind.node.ObjectNode) json.readTree(provider.response);
        var calls = (tools.jackson.databind.node.ArrayNode) root.get("choices").get(0).get("message").get("tool_calls");
        calls.add(calls.get(0).deepCopy());
        provider.response = json.writeValueAsString(root);
        invalidResponse();
    }

    @Test
    void missingCredentialsDoNotMakeAProviderRequest() {
        assertThatThrownBy(() -> client(" ").chooseTool("where?"))
                .isInstanceOfSatisfying(SupportException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getCode()).isEqualTo("SUPPORT_AI_NOT_CONFIGURED");
                });
        assertThat(provider.calls.get()).isZero();
    }

    @Test
    void quotaExhaustionHasAnExplicitRetryableErrorWithoutAutomaticRetries() {
        provider.status = 429;
        assertThatThrownBy(() -> client("fake-key").chooseTool("where?"))
                .isInstanceOfSatisfying(SupportException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SUPPORT_AI_RATE_LIMITED"));
        assertThat(provider.calls.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 500, 503})
    void providerErrorsDoNotExposeProviderBodies(int code) {
        provider.status = code;
        provider.response = "sensitive-provider-error fake-key";
        assertThatThrownBy(() -> client("fake-key").chooseTool("where?"))
                .isInstanceOfSatisfying(SupportException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("SUPPORT_AI_UNAVAILABLE");
                    assertThat(e.getMessage()).doesNotContain("sensitive", "fake-key");
                });
    }

    @Test
    void providerCallsHaveADeadline() {
        provider.delayMillis = 1500;
        assertThatThrownBy(() -> client("fake-key").chooseTool("where?"))
                .isInstanceOfSatisfying(SupportException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(e.getCode()).isEqualTo("SUPPORT_AI_TIMEOUT");
                });
    }

    @Test
    void propertiesDoNotPrintTheKey() {
        assertThat(new SupportAiProperties("secret-test-key", "model", provider.endpoint(), Duration.ofSeconds(1)))
                .hasToString("SupportAiProperties[apiKey=[redacted], model=model, endpoint=" + provider.endpoint()
                        + ", timeout=PT1S]");
    }

    private void invalidResponse() {
        assertThatThrownBy(() -> client("fake-key").chooseTool("where?"))
                .isInstanceOfSatisfying(SupportException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getCode()).isEqualTo("SUPPORT_AI_INVALID_RESPONSE");
                });
    }
}
