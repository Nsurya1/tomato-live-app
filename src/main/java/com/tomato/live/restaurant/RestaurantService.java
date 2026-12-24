package com.tomato.live.restaurant;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.security.AuthenticatedUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class RestaurantService {

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantService(
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository
    ) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
    }

    @Transactional(readOnly = true)
    public List<RestaurantDtos.RestaurantResponse> listOpenRestaurants() {
        return restaurantRepository.findByOpenTrue().stream()
                .map(r -> toResponse(r, List.of()))
                .toList();
    }

    @Transactional(readOnly = true)
    public RestaurantDtos.RestaurantResponse getRestaurant(UUID restaurantId) {
        RestaurantEntity restaurant = findOrThrow(restaurantId);
        List<RestaurantDtos.MenuItemResponse> items = menuItemRepository
                .findByRestaurantIdAndAvailableTrue(restaurantId).stream()
                .map(this::toMenuItemResponse)
                .toList();
        return toResponse(restaurant, items);
    }

    @Transactional(readOnly = true)
    public List<RestaurantDtos.MenuItemResponse> getMenu(UUID restaurantId) {
        findOrThrow(restaurantId);
        return menuItemRepository.findByRestaurantIdAndAvailableTrue(restaurantId).stream()
                .map(this::toMenuItemResponse)
                .toList();
    }

    @Transactional
    public RestaurantDtos.MenuItemResponse addMenuItem(
            UUID restaurantId,
            RestaurantDtos.CreateMenuItemRequest request,
            AuthenticatedUser principal
    ) {
        RestaurantEntity restaurant = requireOwnedOrAdmin(restaurantId, principal);

        MenuItemEntity item = new MenuItemEntity();
        item.setRestaurant(restaurant);
        item.setName(request.name().trim());
        item.setDescription(request.description());
        item.setPrice(request.price());
        item.setAvailable(request.available() == null || request.available());
        item = menuItemRepository.save(item);

        return toMenuItemResponse(item);
    }

    @Transactional
    public RestaurantDtos.MenuItemResponse updateMenuItem(
            UUID restaurantId,
            UUID itemId,
            RestaurantDtos.UpdateMenuItemRequest request,
            AuthenticatedUser principal
    ) {
        requireOwnedOrAdmin(restaurantId, principal);

        MenuItemEntity item = menuItemRepository.findById(itemId)
                .filter(m -> m.getRestaurant().getId().equals(restaurantId))
                .orElseThrow(() -> ApiException.notFound("Menu item not found"));

        if (request.name() != null && !request.name().isBlank()) {
            item.setName(request.name().trim());
        }
        if (request.description() != null) {
            item.setDescription(request.description());
        }
        if (request.price() != null) {
            item.setPrice(request.price());
        }
        if (request.available() != null) {
            item.setAvailable(request.available());
        }

        return toMenuItemResponse(menuItemRepository.save(item));
    }

    @Transactional
    public RestaurantDtos.RestaurantResponse updateStatus(
            UUID restaurantId,
            RestaurantDtos.UpdateRestaurantStatusRequest request,
            AuthenticatedUser principal
    ) {
        RestaurantEntity restaurant = requireOwnedOrAdmin(restaurantId, principal);
        restaurant.setOpen(request.open());
        if (request.avgPrepTimeMinutes() != null) {
            restaurant.setAvgPrepTimeMinutes(request.avgPrepTimeMinutes());
        }
        restaurant = restaurantRepository.save(restaurant);
        return toResponse(restaurant, List.of());
    }

    public RestaurantEntity requireOwnedOrAdmin(UUID restaurantId, AuthenticatedUser principal) {
        RestaurantEntity restaurant = findOrThrow(restaurantId);
        if (!principal.isAdmin() && !restaurant.getId().equals(principal.actorId())) {
            throw ApiException.forbidden("You do not own this restaurant");
        }
        return restaurant;
    }

    private RestaurantEntity findOrThrow(UUID restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> ApiException.notFound("Restaurant not found"));
    }

    private RestaurantDtos.MenuItemResponse toMenuItemResponse(MenuItemEntity m) {
        return new RestaurantDtos.MenuItemResponse(
                m.getId(),
                m.getRestaurant().getId(),
                m.getName(),
                m.getDescription(),
                m.getPrice(),
                m.isAvailable()
        );
    }

    private RestaurantDtos.RestaurantResponse toResponse(
            RestaurantEntity r,
            List<RestaurantDtos.MenuItemResponse> items
    ) {
        return new RestaurantDtos.RestaurantResponse(
                r.getId(),
                r.getName(),
                r.getLat(),
                r.getLng(),
                r.getAddress(),
                r.isOpen(),
                r.getAvgPrepTimeMinutes(),
                r.getCreatedAt(),
                items
        );
    }
}
