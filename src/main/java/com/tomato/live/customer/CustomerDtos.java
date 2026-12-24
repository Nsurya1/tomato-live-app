package com.tomato.live.customer;

import java.time.Instant;
import java.util.UUID;

public final class CustomerDtos {

    private CustomerDtos() {
    }

    public record UpdateCustomerRequest(
            String fullName,
            String phone,
            Double defaultLat,
            Double defaultLng,
            String defaultAddress
    ) {
    }

    public record CustomerResponse(
            UUID id,
            UUID userId,
            String email,
            String fullName,
            String phone,
            Double defaultLat,
            Double defaultLng,
            String defaultAddress,
            Instant createdAt
    ) {
    }
}
