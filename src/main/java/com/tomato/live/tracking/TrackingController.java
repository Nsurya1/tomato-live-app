package com.tomato.live.tracking;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Live Tracking", description = "Server-Sent Events (SSE) real-time order and rider tracking stream")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class TrackingController {

    private final TrackingService trackingService;

    public TrackingController(TrackingService trackingService) {
        this.trackingService = trackingService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(
            summary = "Subscribe to real-time SSE tracking updates for an order",
            description = "Emits `tracking` events immediately, on rider location updates, and on order status transitions, plus periodic `heartbeat` events. Supports Authorization Bearer header or `?token=` query param for browser EventSource."
    )
    public SseEmitter trackOrder(@PathVariable UUID id) {
        return trackingService.subscribe(id, SecurityUtils.currentUser());
    }
}
