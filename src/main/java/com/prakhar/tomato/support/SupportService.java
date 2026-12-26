package com.prakhar.tomato.support;

import com.prakhar.tomato.support.dto.SupportAskResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SupportService {
    private static final Logger log = LoggerFactory.getLogger(SupportService.class);
    private final SupportFactsReader facts;
    private final DelayClassifier delays;
    private final GroqToolClient model;

    public SupportService(SupportFactsReader facts, DelayClassifier delays, GroqToolClient model) {
        this.facts = facts;
        this.delays = delays;
        this.model = model;
    }

    @PreAuthorize("hasRole('CUSTOMER') and #customerId.toString() == authentication.name")
    public SupportAskResponse ask(UUID orderId, UUID customerId, String question) {
        facts.requireOwned(orderId, customerId);
        GroqToolClient.Invocation call = model.chooseTool(question.strip());
        if (call.tool() == SupportTool.UNSUPPORTED_QUESTION) {
            throw new SupportException(HttpStatus.BAD_REQUEST, "SUPPORT_QUESTION_UNSUPPORTED",
                    "Ask where your order is or why it is taking time");
        }
        // Execute the requested read-only tool with server-bound identity after the model responds.
        // No transaction or database lock is held during the provider call.
        SupportSnapshot snapshot = facts.readOwned(orderId, customerId);
        var assessment = delays.classify(snapshot);
        String answer = "Your order status is " + snapshot.status().name() + ". " + assessment.explanation();
        if (call.tool() == SupportTool.EXPLAIN_ORDER_DELAY) {
            answer += " It has been in this status for " + assessment.ageInStatusSeconds() + " seconds. "
                    + "No promised delivery time is recorded, so I cannot confirm whether it is late.";
        } else if (snapshot.location() != null) {
            answer += " The assigned rider's last reported coordinates are " + snapshot.location().lat()
                    + ", " + snapshot.location().lng() + ".";
        }
        log.info("support_order={} tool={} reason={} age_in_status_seconds={} lateness={}",
                snapshot.id(), call.tool().wireName(), assessment.reason(),
                assessment.ageInStatusSeconds(), assessment.lateness());
        return new SupportAskResponse(answer, snapshot, assessment,
                List.of(new SupportAskResponse.ToolCall(call.id(), call.tool().wireName())),
                "/api/orders/" + snapshot.id() + "/track");
    }
}
