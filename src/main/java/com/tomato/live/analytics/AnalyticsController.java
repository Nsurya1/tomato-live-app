package com.tomato.live.analytics;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.dispatch.DispatchAttemptEntity;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.rider.RiderDtos;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@Tag(name = "Operations & Admin", description = "Delay analytics, dispatch metrics, and admin inspection")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
@PreAuthorize("hasRole('ADMIN')")
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RiderService riderService;

    public AnalyticsController(
            AnalyticsService analyticsService,
            OrderRepository orderRepository,
            RiderRepository riderRepository,
            RiderService riderService
    ) {
        this.analyticsService = analyticsService;
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.riderService = riderService;
    }

    @GetMapping("/analytics/overview")
    @Operation(summary = "Platform operational overview and dispatch latency metrics")
    public ResponseEntity<Map<String, Object>> overview() {
        return ResponseEntity.ok(analyticsService.getOverview());
    }

    @GetMapping("/analytics/delays")
    @Operation(summary = "Delay counts grouped by operational DelayCategory")
    public ResponseEntity<Map<String, Object>> delays() {
        return ResponseEntity.ok(analyticsService.getDelayBreakdown());
    }

    @GetMapping("/admin/riders")
    @Operation(summary = "List all riders with status and capacity utilization")
    public ResponseEntity<List<RiderDtos.RiderResponse>> listRiders() {
        return ResponseEntity.ok(riderRepository.findAll().stream().map(riderService::toResponse).toList());
    }

    @GetMapping("/admin/orders/summary")
    @Operation(summary = "List recent order summaries for operations monitoring")
    public ResponseEntity<List<Map<String, Object>>> listOrderSummaries() {
        List<OrderEntity> orders = orderRepository.findAll().stream()
                .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
                .limit(200)
                .toList();
        return ResponseEntity.ok(orders.stream().map(o -> Map.<String, Object>of(
                "id", o.getId(),
                "status", o.getStatus().name(),
                "total", o.getTotal(),
                "paymentStatus", o.getPaymentStatus().name(),
                "assignedRiderId", o.getAssignedRider() != null ? o.getAssignedRider().getId().toString() : "",
                "delayReason", o.getDelayReason() != null ? o.getDelayReason().name() : ""
        )).toList());
    }

    @GetMapping("/admin/dispatch-attempts")
    @Operation(summary = "List recent dispatch attempt audit records")
    public ResponseEntity<List<DispatchAttemptEntity>> dispatchAttempts() {
        return ResponseEntity.ok(analyticsService.getRecentDispatchAttempts());
    }
}
