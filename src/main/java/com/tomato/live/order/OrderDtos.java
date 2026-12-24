package com.tomato.live.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.tomato.live.payment.PaymentStatus;
import com.tomato.live.support.DelayCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateOrderItemRequest(
            @NotNull @JsonAlias("menu_item_id") UUID menuItemId,
            @Min(1) int quantity
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateOrderRequest(
            @NotNull @JsonAlias("restaurant_id") UUID restaurantId,
            @NotEmpty @Valid List<CreateOrderItemRequest> items,
            @NotNull @JsonAlias("delivery_lat") Double deliveryLat,
            @NotNull @JsonAlias("delivery_lng") Double deliveryLng,
            @JsonAlias("delivery_address") String deliveryAddress
    ) {
    }

    public record UpdateOrderStatusRequest(
            @NotNull OrderStatus status,
            String reason
    ) {
    }

    public record OrderItemResponse(
            UUID id,
            UUID menuItemId,
            String itemName,
            BigDecimal unitPrice,
            int quantity,
            BigDecimal lineTotal
    ) {
    }

    public record OrderStatusHistoryResponse(
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String changedByRole,
            String reason,
            Instant createdAt
    ) {
    }

    public record OrderResponse(
            UUID id,
            OrderStatus status,
            BigDecimal total,
            UUID customerId,
            UUID restaurantId,
            UUID assignedRiderId,
            PaymentStatus paymentStatus,
            double deliveryLat,
            double deliveryLng,
            String deliveryAddress,
            int estimatedPrepMinutes,
            DelayCategory delayReason,
            List<OrderItemResponse> items,
            List<OrderStatusHistoryResponse> statusHistory,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static BigDecimal normalizeAmount(BigDecimal value) {
            if (value == null) {
                return BigDecimal.ZERO;
            }
            BigDecimal stripped = value.stripTrailingZeros();
            return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
        }
    }
}
