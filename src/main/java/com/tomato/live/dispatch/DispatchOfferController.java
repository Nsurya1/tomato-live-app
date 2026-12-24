package com.tomato.live.dispatch;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Dispatch & Offers", description = "Rider dispatch offers and atomic acceptance endpoints")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class DispatchOfferController {

    private final DispatchService dispatchService;

    public DispatchOfferController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping("/{id}/offers")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "List active pending offers for the authenticated rider")
    public ResponseEntity<DispatchDtos.RiderOffersResponse> getOffers(@PathVariable UUID id) {
        return ResponseEntity.ok(dispatchService.getPendingOffers(id, SecurityUtils.currentUser()));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "Atomically accept a pending dispatch offer with capacity and double-assignment protection")
    public ResponseEntity<DispatchDtos.AcceptOfferResponse> acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId
    ) {
        return ResponseEntity.ok(dispatchService.acceptOffer(id, offerId, SecurityUtils.currentUser()));
    }

    @PostMapping("/{id}/offers/{offerId}/reject")
    @PreAuthorize("hasAnyRole('RIDER','ADMIN')")
    @Operation(summary = "Reject a pending dispatch offer and trigger reassignment")
    public ResponseEntity<DispatchDtos.RejectOfferResponse> rejectOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId
    ) {
        return ResponseEntity.ok(dispatchService.rejectOffer(id, offerId, SecurityUtils.currentUser()));
    }
}
