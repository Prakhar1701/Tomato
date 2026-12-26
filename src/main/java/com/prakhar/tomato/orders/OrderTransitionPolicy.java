package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.ActorRole;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
public class OrderTransitionPolicy {
    public void validate(Order order, ActorRole role, OrderStatus target) {
        boolean permitted = switch (role) {
            case CUSTOMER, ADMIN -> target == OrderStatus.CANCELLED;
            case RESTAURANT -> target == OrderStatus.ACCEPTED || target == OrderStatus.READY
                    || target == OrderStatus.CANCELLED;
            case RIDER -> target == OrderStatus.PICKED_UP || target == OrderStatus.DELIVERED;
        };
        if (!permitted) {
            throw new AccessDeniedException("Role is not permitted to request this status");
        }

        OrderStatus current = order.getStatus();
        if (current == target) {
            return;
        }
        if (!current.canTransitionTo(target)) {
            throw new OrderStateConflictException("INVALID_ORDER_TRANSITION",
                    "Cannot change order status from " + current + " to " + target);
        }
        if (target == OrderStatus.CANCELLED && role == ActorRole.CUSTOMER
                && current != OrderStatus.PLACED && current != OrderStatus.ACCEPTED) {
            throw new OrderStateConflictException("CANCELLATION_NOT_ALLOWED",
                    "Customers can cancel only PLACED or ACCEPTED orders");
        }
        if (target == OrderStatus.ACCEPTED && order.getPaidAt() == null) {
            throw new OrderStateConflictException("PAYMENT_REQUIRED",
                    "Payment must succeed before the order can be accepted");
        }
        if ((target == OrderStatus.PICKED_UP || target == OrderStatus.DELIVERED)
                && order.getAssignedRiderId() == null) {
            throw new OrderStateConflictException("RIDER_ASSIGNMENT_REQUIRED",
                    "An assigned rider is required for pickup and delivery");
        }
    }
}
