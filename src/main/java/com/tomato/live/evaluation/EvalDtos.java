package com.tomato.live.evaluation;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public final class EvalDtos {

    private EvalDtos() {
    }

    public record GeoPoint(
            @NotNull Double lat,
            @NotNull Double lng
    ) {
    }

    public record CreateActorsRequest(
            @Min(0) @Max(500) int riders,
            @Min(0) @Max(200) int restaurants,
            @Min(0) @Max(500) int customers,
            @NotNull @Valid GeoPoint near,
            @JsonProperty("rider_capacity") @Min(1) @Max(10) Integer riderCapacity
    ) {
    }

    public record RiderActor(
            UUID id,
            String token,
            int capacity
    ) {
    }

    public record BasicActor(
            UUID id,
            String token
    ) {
    }

    public record CreateActorsResponse(
            List<RiderActor> riders,
            List<BasicActor> restaurants,
            List<BasicActor> customers
    ) {
    }
}
