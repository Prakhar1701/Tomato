package com.prakhar.tomato.support.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.prakhar.tomato.support.DelayClassifier;
import com.prakhar.tomato.support.SupportSnapshot;

import java.util.List;

public record SupportAskResponse(
        String answer,
        SupportSnapshot order,
        DelayClassifier.Assessment delay,
        @JsonProperty("tool_calls") List<ToolCall> toolCalls,
        @JsonProperty("tracking_url") String trackingUrl
) {
    public record ToolCall(String id, String name) {
    }
}
