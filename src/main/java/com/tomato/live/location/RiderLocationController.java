package com.tomato.live.location;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Rider Location", description = "High-frequency Redis GEO rider location pings")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class RiderLocationController {

    private final RiderLocationService locationService;

    public RiderLocationController(RiderLocationService locationService) {
        this.locationService = locationService;
    }

    @PostMapping("/{id}/location")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "Submit rider GPS location ping (expected every 5 seconds)")
    public ResponseEntity<LocationDtos.LocationAckResponse> updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody LocationDtos.LocationPingRequest request
    ) {
        return ResponseEntity.ok(
                locationService.recordLocationPing(id, request, SecurityUtils.currentUser())
        );
    }
}
