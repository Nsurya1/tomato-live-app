package com.tomato.live.order;

import java.util.UUID;

public final class OrderEvents {

    private OrderEvents() {
    }

    public record OrderReadyEvent(UUID orderId, UUID outboxEventId) {
    }

    public record OrderStatusChangedEvent(UUID orderId, OrderStatus status, UUID riderId) {
    }

    public record OrderAssignmentChangedEvent(UUID orderId, UUID riderId, boolean active) {
    }
}
