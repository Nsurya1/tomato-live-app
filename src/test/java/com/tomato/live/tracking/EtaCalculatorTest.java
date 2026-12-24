package com.tomato.live.tracking;

import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.restaurant.RestaurantEntity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EtaCalculatorTest {

    @Test
    void returnsZeroForDeliveredOrder() {
        OrderEntity order = new OrderEntity();
        order.setStatus(OrderStatus.DELIVERED);
        RestaurantEntity rest = new RestaurantEntity();
        rest.setLat(28.6139);
        rest.setLng(77.2090);
        order.setRestaurant(rest);
        order.setDeliveryLat(28.6300);
        order.setDeliveryLng(77.2200);

        int eta = EtaCalculator.calculateEtaMinutes(order, 28.62, 77.21, 25.0, 25.0);
        assertThat(eta).isZero();
    }

    @Test
    void calculatesPositiveEtaDuringTransit() {
        OrderEntity order = new OrderEntity();
        order.setStatus(OrderStatus.PICKED_UP);
        RestaurantEntity rest = new RestaurantEntity();
        rest.setLat(28.6139);
        rest.setLng(77.2090);
        order.setRestaurant(rest);
        order.setDeliveryLat(28.6500);
        order.setDeliveryLng(77.2300);

        int eta = EtaCalculator.calculateEtaMinutes(order, 28.6139, 77.2090, 25.0, 25.0);
        assertThat(eta).isGreaterThan(0);
    }
}
