package com.prakhar.tomato.payments;

import com.prakhar.tomato.orders.OrderPaymentService;
import com.prakhar.tomato.payments.dto.PaymentWebhookRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentWebhookService {
    private final PaymentEventRepository events;
    private final OrderPaymentService orderPayments;

    public PaymentWebhookService(PaymentEventRepository events, OrderPaymentService orderPayments) {
        this.events = events;
        this.orderPayments = orderPayments;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void process(PaymentWebhookRequest event) {
        if (events.existsById(event.id())) {
            throw PaymentWebhookException.replay();
        }
        orderPayments.recordSuccessfulPayment(event.data().orderId(), event.data().amount());
        int inserted = events.insertIfAbsent(event.id(), event.type(), event.data().orderId(), event.data().amount());
        if (inserted == 0) {
            // A concurrent transaction claimed the event ID. Roll back this transaction's order change too.
            throw PaymentWebhookException.replay();
        }
    }
}
