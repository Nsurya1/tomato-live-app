package com.tomato.live.payment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEventEntity, UUID> {
    boolean existsByEventId(String eventId);
    Optional<PaymentWebhookEventEntity> findByEventId(String eventId);
}
