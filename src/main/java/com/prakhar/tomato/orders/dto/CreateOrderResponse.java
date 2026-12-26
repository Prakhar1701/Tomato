package com.prakhar.tomato.orders.dto;

import com.prakhar.tomato.orders.Order;
import com.prakhar.tomato.orders.OrderStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateOrderResponse(UUID id, OrderStatus status, BigDecimal total) {
    public static CreateOrderResponse created(Order order) {
        // POST retries replay the creation result, even after the order's current status changes.
        return new CreateOrderResponse(order.getId(), OrderStatus.PLACED, order.getTotal());
    }
}
