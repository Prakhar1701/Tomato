package com.prakhar.tomato.support;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class GroqToolClient {
    private final HttpClient http;
    private final JsonMapper json;
    private final SupportAiProperties properties;

    public GroqToolClient(@Qualifier("supportHttpClient") HttpClient http, JsonMapper json,
                          SupportAiProperties properties) {
        this.http = http;
        this.json = json;
        this.properties = properties;
    }

    private static String text(JsonNode node) {
        if (!node.isString()) throw SupportException.invalidToolResponse();
        return node.asString();
    }

    public Invocation chooseTool(String question) {
        if (properties.apiKey().isBlank()) {
            throw new SupportException(HttpStatus.SERVICE_UNAVAILABLE, "SUPPORT_AI_NOT_CONFIGURED",
                    "AI support is not configured");
        }
        var request = HttpRequest.newBuilder(properties.endpoint()).timeout(properties.timeout())
                .header("Authorization", "Bearer " + properties.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(requestBody(question)))).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) {
                throw new SupportException(HttpStatus.SERVICE_UNAVAILABLE, "SUPPORT_AI_RATE_LIMITED",
                        "AI support has reached its provider quota. Try again later");
            }
            if (response.statusCode() != 200) {
                // Do not expose provider response bodies, credentials or request details.
                throw new SupportException(HttpStatus.SERVICE_UNAVAILABLE, "SUPPORT_AI_UNAVAILABLE",
                        "AI support is temporarily unavailable");
            }
            return parse(response.body());
        } catch (HttpTimeoutException timeout) {
            throw new SupportException(HttpStatus.GATEWAY_TIMEOUT, "SUPPORT_AI_TIMEOUT",
                    "AI support did not respond in time");
        } catch (IOException unreachable) {
            throw new SupportException(HttpStatus.SERVICE_UNAVAILABLE, "SUPPORT_AI_UNAVAILABLE",
                    "AI support is temporarily unavailable");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SupportException(HttpStatus.SERVICE_UNAVAILABLE, "SUPPORT_AI_UNAVAILABLE",
                    "AI support was interrupted");
        }
    }

    private Map<String, Object> requestBody(String question) {
        var schema = Map.of("type", "object", "properties", Map.of(), "required", List.of(),
                "additionalProperties", false);
        var tools = Arrays.stream(SupportTool.values()).map(tool -> Map.of("type", "function", "function",
                Map.of("name", tool.wireName(), "description", tool.description(), "parameters", schema))).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", "Choose exactly one supplied support tool for the user's question. "
                        + "The backend has already bound the authorized order and customer. "
                        + "All tools take an empty JSON object. Never supply an order ID, customer ID or SQL. "
                        + "Do not answer the question yourself. Use unsupported_question for unrelated requests."),
                Map.of("role", "user", "content", question)));
        body.put("tools", tools);
        body.put("tool_choice", "required");
        body.put("parallel_tool_calls", false);
        body.put("max_completion_tokens", 1024);
        body.put("temperature", 0);
        if (properties.model().startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low");
        return body;
    }

    private Invocation parse(String raw) {
        try {
            JsonNode root = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
            if (root == null || !root.isObject()) throw SupportException.invalidToolResponse();
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.size() != 1) throw SupportException.invalidToolResponse();
            JsonNode choice = choices.get(0);
            if (!"tool_calls".equals(text(choice.path("finish_reason")))) throw SupportException.invalidToolResponse();
            JsonNode calls = choice.path("message").path("tool_calls");
            if (!calls.isArray() || calls.size() != 1) throw SupportException.invalidToolResponse();
            JsonNode call = calls.get(0);
            if (!"function".equals(text(call.path("type")))) throw SupportException.invalidToolResponse();
            String callId = text(call.path("id"));
            if (callId.isBlank() || callId.length() > 200) throw SupportException.invalidToolResponse();
            JsonNode function = call.path("function");
            SupportTool tool = SupportTool.parse(text(function.path("name")));
            JsonNode arguments = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(text(function.path("arguments")));
            if (arguments == null || !arguments.isObject() || arguments.size() != 0) {
                throw SupportException.invalidToolResponse();
            }
            return new Invocation(callId, tool);
        } catch (JacksonException invalidJson) {
            throw SupportException.invalidToolResponse();
        }
    }

    public record Invocation(String id, SupportTool tool) {
    }
}
