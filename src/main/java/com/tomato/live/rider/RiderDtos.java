package com.tomato.live.rider;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class RiderDtos {

    private RiderDtos() {
    }

    public record UpdateRiderStatusRequest(@NotNull RiderStatus status) {
    }

    public record RiderResponse(
            UUID id,
            UUID userId,
            String fullName,
            String vehicleType,
            int capacity,
            int activeOrderCount,
            RiderStatus status,
            Instant lastSeenAt,
            Double lastLat,
            Double lastLng
    ) {
    }
}
