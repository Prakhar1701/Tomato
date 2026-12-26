package com.prakhar.tomato.orders;

import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.actor.ActorService;
import com.prakhar.tomato.dispatch.DispatchQueue;
import com.prakhar.tomato.orders.dto.CreateOrderRequest;
import com.prakhar.tomato.orders.dto.CreateOrderResponse;
import com.prakhar.tomato.orders.dto.OrderResponse;
import com.prakhar.tomato.restaurants.RestaurantService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository orders;
    private final ActorService actors;
    private final RestaurantService restaurants;
    private final DispatchQueue dispatchQueue;
    private final OrderTransitionPolicy transitions;

    public OrderService(OrderRepository orders, ActorService actors, RestaurantService restaurants,
                        DispatchQueue dispatchQueue, OrderTransitionPolicy transitions) {
        this.orders = orders;
        this.actors = actors;
        this.restaurants = restaurants;
        this.dispatchQueue = dispatchQueue;
        this.transitions = transitions;
    }

    @PreAuthorize("hasRole('CUSTOMER') and #customerId.toString() == authentication.name")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreateOrderResponse create(UUID customerId, String idempotencyKey, CreateOrderRequest request) {
        if (actors.getActor(customerId).role() != ActorRole.CUSTOMER) {
            throw new AccessDeniedException("A customer actor is required");
        }

        String fingerprint = fingerprint(request);
        var existing = orders.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }

        restaurants.requireExists(request.restaurantId());

        orders.insertIfAbsent(
                UUID.randomUUID(), customerId, request.restaurantId(),
                request.total().setScale(2, RoundingMode.UNNECESSARY),
                request.delivery().lat().doubleValue(), request.delivery().lng().doubleValue(),
                idempotencyKey, fingerprint);

        // A competing INSERT may have won. A separate READ COMMITTED query sees its committed row.
        Order stored = orders.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Order insert did not produce a stored order"));
        return replay(stored, fingerprint);
    }

    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'ADMIN', 'RIDER') "
            + "and #actorId.toString() == authentication.name and hasRole(#role.name())")
    @Transactional(readOnly = true)
    public OrderResponse get(UUID orderId, UUID actorId, ActorRole role) {
        var visible = switch (role) {
            case CUSTOMER -> orders.findByIdAndCustomerId(orderId, actorId);
            case RESTAURANT -> orders.findByIdAndRestaurantId(orderId, actorId);
            case ADMIN -> orders.findById(orderId);
            case RIDER -> {
                var assigned = orders.findByIdAndAssignedRiderId(orderId, actorId);
                if (assigned.isEmpty()) {
                    throw new AccessDeniedException("Rider access requires an order assignment");
                }
                yield assigned;
            }
        };
        return OrderResponse.from(visible.orElseThrow(OrderNotFoundException::new));
    }

    @PreAuthorize("#actorId.toString() == authentication.name and hasRole(#role.name())")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderResponse updateStatus(UUID orderId, UUID actorId, ActorRole role, OrderStatus target) {
        var scoped = switch (role) {
            case CUSTOMER -> orders.findCustomerOrderForUpdate(orderId, actorId);
            case RESTAURANT -> orders.findRestaurantOrderForUpdate(orderId, actorId);
            case RIDER -> orders.findRiderOrderForUpdate(orderId, actorId);
            case ADMIN -> orders.findOrderForUpdate(orderId);
        };
        Order order = scoped.orElseThrow(OrderNotFoundException::new);
        transitions.validate(order, role, target);

        if (order.getStatus() != target) {
            order.changeStatus(target, Instant.now());
            if (target == OrderStatus.READY) {
                dispatchQueue.enqueue(order.getId());
            } else if (target == OrderStatus.CANCELLED) {
                dispatchQueue.cancel(order.getId());
            }
        }
        return OrderResponse.from(order);
    }

    private CreateOrderResponse replay(Order order, String fingerprint) {
        if (!order.getRequestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException();
        }
        return CreateOrderResponse.created(order);
    }

    private String fingerprint(CreateOrderRequest request) {
        String canonical = String.join("\n",
                "v1",
                request.restaurantId().toString(),
                request.total().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                request.delivery().lat().stripTrailingZeros().toPlainString(),
                request.delivery().lng().stripTrailingZeros().toPlainString());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
