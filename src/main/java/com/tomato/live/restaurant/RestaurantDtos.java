package com.tomato.live.restaurant;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class RestaurantDtos {

    private RestaurantDtos() {
    }

    public record CreateMenuItemRequest(
            @NotBlank String name,
            String description,
            @NotNull @DecimalMin("0.00") BigDecimal price,
            Boolean available
    ) {
    }

    public record UpdateMenuItemRequest(
            String name,
            String description,
            @DecimalMin("0.00") BigDecimal price,
            Boolean available
    ) {
    }

    public record UpdateRestaurantStatusRequest(
            @NotNull Boolean open,
            @Min(1) Integer avgPrepTimeMinutes
    ) {
    }

    public record MenuItemResponse(
            UUID id,
            UUID restaurantId,
            String name,
            String description,
            BigDecimal price,
            boolean available
    ) {
    }

    public record RestaurantResponse(
            UUID id,
            String name,
            double lat,
            double lng,
            String address,
            boolean open,
            int avgPrepTimeMinutes,
            Instant createdAt,
            List<MenuItemResponse> menuItems
    ) {
    }
}
