package com.prakhar.tomato.orders;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class OrderPaymentService {
    private final OrderRepository orders;

    public OrderPaymentService(OrderRepository orders) {
        this.orders = orders;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSuccessfulPayment(UUID orderId, BigDecimal amount) {
        Order order = orders.findOrderForUpdate(orderId).orElseThrow(OrderNotFoundException::new);
        if (order.getTotal().compareTo(amount) != 0) {
            throw new OrderStateConflictException("PAYMENT_AMOUNT_MISMATCH", "Payment amount does not match order total");
        }
        order.recordSuccessfulPayment(Instant.now());
    }
}
