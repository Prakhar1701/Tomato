package com.prakhar.tomato.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface DispatchJobRepository extends JpaRepository<DispatchJob, UUID> {
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO dispatch_jobs (order_id) VALUES (:orderId)
            ON CONFLICT (order_id) DO NOTHING
            """, nativeQuery = true)
    int enqueue(@Param("orderId") UUID orderId);
}
