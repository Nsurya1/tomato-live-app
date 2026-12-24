package com.tomato.live.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class PaymentWebhookDtos {

    private PaymentWebhookDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebhookPayload(
            String id,
            String type,
            WebhookData data
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebhookData(
            @JsonProperty("order_id") String orderId,
            BigDecimal amount
    ) {
    }

    public record WebhookResponse(
            String eventId,
            String eventType,
            UUID orderId,
            String orderStatus,
            String paymentStatus,
            Instant processedAt
    ) {
    }
}
