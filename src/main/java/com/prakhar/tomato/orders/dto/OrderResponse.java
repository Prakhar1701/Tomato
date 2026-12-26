package com.prakhar.tomato.orders.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.prakhar.tomato.orders.Order;
import com.prakhar.tomato.orders.OrderStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record OrderResponse(UUID id, OrderStatus status, BigDecimal total,
                            @JsonProperty("assigned_rider_id")
                            @JsonInclude(JsonInclude.Include.NON_NULL) UUID assignedRiderId) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getStatus(), order.getTotal(), order.getAssignedRiderId());
    }
}
