package com.tomato.live.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface DispatchAttemptRepository extends JpaRepository<DispatchAttemptEntity, UUID> {
    List<DispatchAttemptEntity> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    @Query("SELECT AVG(d.latencyMs) FROM DispatchAttemptEntity d WHERE d.outcome = 'OFFER_SENT' AND d.latencyMs IS NOT NULL")
    Double findAverageOfferDispatchLatencyMs();

    @Query("SELECT d.outcome, COUNT(d) FROM DispatchAttemptEntity d GROUP BY d.outcome")
    List<Object[]> countGroupedByOutcome();
}
