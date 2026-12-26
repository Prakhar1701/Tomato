package com.prakhar.tomato.orders;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    Optional<Order> findByIdAndCustomerId(UUID id, UUID customerId);

    Optional<Order> findByIdAndRestaurantId(UUID id, UUID restaurantId);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO orders (
                id, customer_id, restaurant_id, status, total,
                delivery_latitude, delivery_longitude, idempotency_key, request_fingerprint
            ) VALUES (
                :id, :customerId, :restaurantId, 'PLACED', :total,
                :latitude, :longitude, :idempotencyKey, :fingerprint
            )
            ON CONFLICT (customer_id, idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id,
                       @Param("customerId") UUID customerId,
                       @Param("restaurantId") UUID restaurantId,
                       @Param("total") BigDecimal total,
                       @Param("latitude") double latitude,
                       @Param("longitude") double longitude,
                       @Param("idempotencyKey") String idempotencyKey,
                       @Param("fingerprint") String fingerprint);
}
