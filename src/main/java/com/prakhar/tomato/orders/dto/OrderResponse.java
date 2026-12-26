package com.prakhar.tomato.orders.dto;

import com.prakhar.tomato.orders.Order;
import com.prakhar.tomato.orders.OrderStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record OrderResponse(UUID id, OrderStatus status, BigDecimal total) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getStatus(), order.getTotal());
    }
}
