package com.prakhar.tomato.payments;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.UUID;

public interface PaymentEventRepository extends JpaRepository<PaymentEvent, String> {
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO payment_events (event_id, event_type, order_id, amount)
            VALUES (:eventId, :eventType, :orderId, :amount)
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("eventId") String eventId, @Param("eventType") String eventType,
                       @Param("orderId") UUID orderId, @Param("amount") BigDecimal amount);
}
