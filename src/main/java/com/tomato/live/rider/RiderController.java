package com.tomato.live.rider;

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
@Tag(name = "Riders", description = "Rider profile and availability state")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class RiderController {

    private final RiderService riderService;

    public RiderController(RiderService riderService) {
        this.riderService = riderService;
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "Get rider profile and current capacity utilization")
    public ResponseEntity<RiderDtos.RiderResponse> getRider(@PathVariable UUID id) {
        return ResponseEntity.ok(riderService.getRider(id, SecurityUtils.currentUser()));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "Update rider availability status")
    public ResponseEntity<RiderDtos.RiderResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody RiderDtos.UpdateRiderStatusRequest request
    ) {
        return ResponseEntity.ok(riderService.updateStatus(id, request, SecurityUtils.currentUser()));
    }
}
