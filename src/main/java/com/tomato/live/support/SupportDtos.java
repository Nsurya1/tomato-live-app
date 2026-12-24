package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SupportDtos {

    private SupportDtos() {
    }

    public record AskRequest(
            @NotBlank String question,
            UUID orderId
    ) {
    }

    public record OrderDetailsToolResult(
            UUID orderId,
            OrderStatus status,
            BigDecimal total,
            String restaurantName,
            String paymentStatus,
            UUID assignedRiderId,
            Instant createdAt
    ) {
    }

    public record RiderLocationToolResult(
            UUID orderId,
            UUID riderId,
            Double lat,
            Double lng,
            Double speedKmph,
            boolean online,
            boolean available,
            String note
    ) {
    }

    public record EtaToolResult(
            UUID orderId,
            Integer etaMinutes,
            boolean available,
            String note
    ) {
    }

    public record DelayReasonToolResult(
            UUID orderId,
            DelayCategory category,
            boolean delayed,
            String explanation
    ) {
    }

    public record AskResponse(
            String answer,
            UUID orderId,
            OrderStatus orderStatus,
            DelayCategory delayCategory,
            String provider,
            List<String> toolsUsed,
            Map<String, Object> data
    ) {
    }
}
