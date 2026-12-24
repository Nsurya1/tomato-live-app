package com.tomato.live.tracking;

import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderStatus;

import java.time.Duration;
import java.time.Instant;

public final class EtaCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private EtaCalculator() {
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }

    public static int calculateEtaMinutes(
            OrderEntity order,
            Double riderLat,
            Double riderLng,
            Double riderSpeedKmph,
            double defaultSpeedKmph
    ) {
        OrderStatus status = order.getStatus();
        if (status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED) {
            return 0;
        }

        double speed = (riderSpeedKmph != null && riderSpeedKmph >= 5.0 && riderSpeedKmph <= 80.0)
                ? riderSpeedKmph
                : defaultSpeedKmph;

        double restLat = order.getRestaurant().getLat();
        double restLng = order.getRestaurant().getLng();
        double destLat = order.getDeliveryLat();
        double destLng = order.getDeliveryLng();

        if (status == OrderStatus.PICKED_UP) {
            double fromLat = riderLat != null ? riderLat : restLat;
            double fromLng = riderLng != null ? riderLng : restLng;
            double distKm = haversineKm(fromLat, fromLng, destLat, destLng);
            return Math.max(1, (int) Math.ceil((distKm / speed) * 60.0));
        }

        double restToCustKm = haversineKm(restLat, restLng, destLat, destLng);
        double deliveryMinutes = (restToCustKm / speed) * 60.0;

        double riderToRestMinutes = 0.0;
        if (riderLat != null && riderLng != null) {
            double riderToRestKm = haversineKm(riderLat, riderLng, restLat, restLng);
            riderToRestMinutes = (riderToRestKm / speed) * 60.0;
        } else {
            riderToRestMinutes = 5.0;
        }

        double prepRemainingMinutes = 0.0;
        if (status == OrderStatus.PLACED || status == OrderStatus.ACCEPTED) {
            Instant start = order.getAcceptedAt() != null ? order.getAcceptedAt() : order.getCreatedAt();
            long elapsedMin = start != null ? Math.max(0, Duration.between(start, Instant.now()).toMinutes()) : 0;
            prepRemainingMinutes = Math.max(2.0, order.getEstimatedPrepMinutes() - elapsedMin);
        }

        double total = Math.max(prepRemainingMinutes, riderToRestMinutes) + deliveryMinutes;
        return Math.max(1, (int) Math.ceil(total));
    }
}
