package com.prakhar.tomato.support;

import java.util.Arrays;

public enum SupportTool {
    GET_ORDER_STATUS("get_order_status", "Read the customer's order status, payment, rider assignment and latest location. "
            + "Use for questions such as where is my order, track my order, or has it arrived."),
    EXPLAIN_ORDER_DELAY("explain_order_delay", "Explain the observed stage or blocker for this order. "
            + "Use for questions such as why is it late, what is taking so long, or why has the rider not arrived."),
    UNSUPPORTED_QUESTION("unsupported_question", "Use when the question is unrelated to the order's whereabouts or delay. "
            + "Refunds, cancellations, changing orders and general questions are unsupported.");

    private final String wireName;
    private final String description;

    SupportTool(String wireName, String description) {
        this.wireName = wireName;
        this.description = description;
    }

    static SupportTool parse(String name) {
        return Arrays.stream(values()).filter(tool -> tool.wireName.equals(name)).findFirst()
                .orElseThrow(SupportException::invalidToolResponse);
    }

    public String wireName() {
        return wireName;
    }

    public String description() {
        return description;
    }
}
