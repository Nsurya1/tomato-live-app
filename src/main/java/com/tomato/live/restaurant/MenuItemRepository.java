package com.tomato.live.restaurant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItemEntity, UUID> {
    List<MenuItemEntity> findByRestaurantIdAndAvailableTrue(UUID restaurantId);
    List<MenuItemEntity> findByRestaurantId(UUID restaurantId);
}
