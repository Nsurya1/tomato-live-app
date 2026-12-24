package com.tomato.live.order;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@Tag(name = "Orders", description = "Idempotent order creation, state transitions, and retrieval")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping("/orders")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Create a new order with server-calculated total and optional Idempotency-Key")
    public ResponseEntity<OrderDtos.OrderResponse> createOrder(
            @Parameter(description = "Unique key scoped to the customer to prevent duplicate orders")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OrderDtos.CreateOrderRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(orderService.createOrder(request, idempotencyKey, SecurityUtils.currentUser()));
    }

    @PostMapping("/orders/{id}/status")
    @Operation(summary = "Transition order status according to legal state machine and role permissions")
    public ResponseEntity<OrderDtos.OrderResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody OrderDtos.UpdateOrderStatusRequest request
    ) {
        return ResponseEntity.ok(orderService.updateStatus(id, request, SecurityUtils.currentUser()));
    }

    @GetMapping("/orders/{id}")
    @Operation(summary = "Fetch order details (requires customer, restaurant, assigned rider, or admin)")
    public ResponseEntity<OrderDtos.OrderResponse> getOrder(@PathVariable UUID id) {
        return ResponseEntity.ok(orderService.getOrder(id, SecurityUtils.currentUser()));
    }

    @GetMapping("/customers/me/orders")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "List orders for the authenticated customer")
    public ResponseEntity<List<OrderDtos.OrderResponse>> getMyOrders() {
        return ResponseEntity.ok(orderService.getCustomerOrders(SecurityUtils.currentUser()));
    }

    @GetMapping("/restaurants/{id}/orders")
    @PreAuthorize("hasAnyRole('RESTAURANT','ADMIN')")
    @Operation(summary = "List orders belonging to a restaurant")
    public ResponseEntity<List<OrderDtos.OrderResponse>> getRestaurantOrders(@PathVariable UUID id) {
        return ResponseEntity.ok(orderService.getRestaurantOrders(id, SecurityUtils.currentUser()));
    }
}
