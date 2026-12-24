package com.tomato.live.dispatch;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DispatchDtos {

    private DispatchDtos() {
    }

    public record DispatchMessage(
            UUID orderId,
            int attemptNumber,
            long enqueuedAtEpochMs
    ) {
    }

    public record OfferExpiryMessage(
            UUID offerId,
            UUID orderId,
            int attemptNumber
    ) {
    }

    public record OfferItemResponse(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId,
            @JsonProperty("distance_meters") Double distanceMeters,
            @JsonProperty("expires_at") Instant expiresAt,
            OfferStatus status
    ) {
    }

    public record RiderOffersResponse(
            List<OfferItemResponse> offers
    ) {
    }

    public record AcceptOfferResponse(
            @JsonProperty("assignment_id") UUID assignmentId,
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId,
            @JsonProperty("rider_id") UUID riderId,
            AssignmentStatus status,
            @JsonProperty("assigned_at") Instant assignedAt
    ) {
    }

    public record RejectOfferResponse(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId,
            OfferStatus status
    ) {
    }
}
