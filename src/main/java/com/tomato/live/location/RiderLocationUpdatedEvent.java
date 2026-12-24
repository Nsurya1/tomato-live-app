package com.tomato.live.location;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RiderLocationUpdatedEvent(
        UUID riderId,
        double lat,
        double lng,
        Double heading,
        Double speed,
        Instant timestamp,
        List<UUID> activeOrderIds
) {
}
