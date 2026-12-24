package com.tomato.live.tracking;

import com.tomato.live.order.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public final class TrackingDtos {

    private TrackingDtos() {
    }

    public record TrackingEvent(
            UUID orderId,
            OrderStatus orderStatus,
            UUID riderId,
            Double riderLatitude,
            Double riderLongitude,
            int currentETA,
            Instant eventTimestamp
    ) {
    }
}
