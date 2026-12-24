package com.tomato.live.location;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class LocationDtos {

    private LocationDtos() {
    }

    public record LocationPingRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
            @DecimalMin("0.0") @DecimalMax("360.0") Double heading,
            @DecimalMin("0.0") Double speed,
            Instant timestamp
    ) {
    }

    public record RiderLocationSnapshot(
            UUID riderId,
            double lat,
            double lng,
            Double heading,
            Double speed,
            long lastSeenEpochMs,
            boolean online
    ) {
    }

    public record NearbyRiderCandidate(
            UUID riderId,
            double distanceMeters,
            double lat,
            double lng
    ) {
    }

    public record LocationAckResponse(
            UUID riderId,
            double lat,
            double lng,
            Instant receivedAt,
            boolean online
    ) {
    }
}
