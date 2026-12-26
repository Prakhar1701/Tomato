package com.prakhar.tomato.orders;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity(name = "TomatoOrder")
@Table(name = "orders")
public class Order {
    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "restaurant_id", nullable = false, updatable = false)
    private UUID restaurantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal total;

    @Column(name = "delivery_latitude", nullable = false, updatable = false)
    private double deliveryLatitude;

    @Column(name = "delivery_longitude", nullable = false, updatable = false)
    private double deliveryLongitude;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "assigned_rider_id")
    private UUID assignedRiderId;

    @Column(name = "status_changed_at", nullable = false)
    private Instant statusChangedAt;

    protected Order() {
    }

    void recordSuccessfulPayment(Instant confirmedAt) {
        if (this.paidAt == null) {
            this.paidAt = confirmedAt;
        }
    }

    public void assignRider(UUID riderId) {
        if (status != OrderStatus.READY || assignedRiderId != null || riderId == null) {
            throw new IllegalStateException("Only an unassigned READY order can receive a rider");
        }
        assignedRiderId = riderId;
    }

    void changeStatus(OrderStatus target, Instant changedAt) {
        this.status = target;
        this.statusChangedAt = changedAt;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public UUID getAssignedRiderId() {
        return assignedRiderId;
    }

    public Instant getStatusChangedAt() {
        return statusChangedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getRestaurantId() {
        return restaurantId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public double getDeliveryLatitude() {
        return deliveryLatitude;
    }

    public double getDeliveryLongitude() {
        return deliveryLongitude;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }
}
