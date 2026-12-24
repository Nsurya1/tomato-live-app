package com.tomato.live.restaurant;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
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
@RequestMapping("/api/restaurants")
@Tag(name = "Restaurants", description = "Restaurant discovery, status, and server-priced menu management")
public class RestaurantController {

    private final RestaurantService restaurantService;

    public RestaurantController(RestaurantService restaurantService) {
        this.restaurantService = restaurantService;
    }

    @GetMapping
    @Operation(summary = "List open restaurants")
    public ResponseEntity<List<RestaurantDtos.RestaurantResponse>> listOpen() {
        return ResponseEntity.ok(restaurantService.listOpenRestaurants());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch a restaurant and its available menu")
    public ResponseEntity<RestaurantDtos.RestaurantResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(restaurantService.getRestaurant(id));
    }

    @GetMapping("/{id}/menu")
    @Operation(summary = "Fetch available menu items for a restaurant")
    public ResponseEntity<List<RestaurantDtos.MenuItemResponse>> getMenu(@PathVariable UUID id) {
        return ResponseEntity.ok(restaurantService.getMenu(id));
    }

    @PostMapping("/{id}/menu")
    @PreAuthorize("hasAnyRole('RESTAURANT','ADMIN')")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
    @Operation(summary = "Create a menu item with authoritative server price")
    public ResponseEntity<RestaurantDtos.MenuItemResponse> addMenuItem(
            @PathVariable UUID id,
            @Valid @RequestBody RestaurantDtos.CreateMenuItemRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(restaurantService.addMenuItem(id, request, SecurityUtils.currentUser()));
    }

    @PutMapping("/{id}/menu/{itemId}")
    @PreAuthorize("hasAnyRole('RESTAURANT','ADMIN')")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
    @Operation(summary = "Update an existing menu item")
    public ResponseEntity<RestaurantDtos.MenuItemResponse> updateMenuItem(
            @PathVariable UUID id,
            @PathVariable UUID itemId,
            @Valid @RequestBody RestaurantDtos.UpdateMenuItemRequest request
    ) {
        return ResponseEntity.ok(
                restaurantService.updateMenuItem(id, itemId, request, SecurityUtils.currentUser())
        );
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('RESTAURANT','ADMIN')")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
    @Operation(summary = "Toggle restaurant open state and average preparation time")
    public ResponseEntity<RestaurantDtos.RestaurantResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody RestaurantDtos.UpdateRestaurantStatusRequest request
    ) {
        return ResponseEntity.ok(
                restaurantService.updateStatus(id, request, SecurityUtils.currentUser())
        );
    }
}
