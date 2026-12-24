package com.tomato.live.tracking;

import com.tomato.live.auth.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.RiderLocationService;
import com.tomato.live.location.RiderLocationUpdatedEvent;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.security.AuthenticatedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class TrackingService {

    private static final Logger log = LoggerFactory.getLogger(TrackingService.class);

    private final OrderRepository orderRepository;
    private final RiderLocationService locationService;
    private final AppProperties.Tracking trackingProps;

    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();

    public TrackingService(
            OrderRepository orderRepository,
            RiderLocationService locationService,
            AppProperties appProperties
    ) {
        this.orderRepository = orderRepository;
        this.locationService = locationService;
        this.trackingProps = appProperties.tracking();
    }

    @Transactional(readOnly = true)
    public SseEmitter subscribe(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = orderRepository.findWithAssociationsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));

        if (!principal.isAdmin()) {
            boolean ownsOrder = principal.role() == Role.CUSTOMER
                    && order.getCustomer().getId().equals(principal.actorId());
            if (!ownsOrder) {
                throw ApiException.forbidden("You do not have permission to track this order");
            }
        }

        SseEmitter emitter = new SseEmitter(trackingProps.sseTimeoutMs());
        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> removeEmitter(orderId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // Send initial state immediately (also handles reconnect with fresh snapshot)
        TrackingDtos.TrackingEvent initial = buildSnapshot(order, null, null, null, Instant.now());
        sendEvent(orderId, emitter, "tracking", initial);

        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderEvents.OrderStatusChangedEvent event) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(event.orderId());
        if (list == null || list.isEmpty()) {
            return;
        }
        orderRepository.findWithAssociationsById(event.orderId()).ifPresent(order -> {
            TrackingDtos.TrackingEvent payload = buildSnapshot(order, null, null, null, Instant.now());
            broadcast(event.orderId(), "tracking", payload);
        });
    }

    @EventListener
    public void onRiderLocationUpdated(RiderLocationUpdatedEvent event) {
        for (UUID orderId : event.activeOrderIds()) {
            CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(orderId);
            if (list == null || list.isEmpty()) {
                continue;
            }
            orderRepository.findWithAssociationsById(orderId).ifPresent(order -> {
                TrackingDtos.TrackingEvent payload = buildSnapshot(
                        order, event.lat(), event.lng(), event.speed(), event.timestamp()
                );
                broadcast(orderId, "tracking", payload);
            });
        }
    }

    @Scheduled(fixedDelayString = "${app.tracking.heartbeat-interval-ms:15000}")
    public void sendHeartbeats() {
        Map<String, Object> heartbeat = Map.of("timestamp", Instant.now().toString());
        emittersByOrder.forEach((orderId, emitters) -> {
            for (SseEmitter emitter : emitters) {
                sendEvent(orderId, emitter, "heartbeat", heartbeat);
            }
        });
    }

    public TrackingDtos.TrackingEvent buildCurrentSnapshot(OrderEntity order) {
        return buildSnapshot(order, null, null, null, Instant.now());
    }

    private TrackingDtos.TrackingEvent buildSnapshot(
            OrderEntity order,
            Double overrideLat,
            Double overrideLng,
            Double overrideSpeed,
            Instant timestamp
    ) {
        UUID riderId = order.getAssignedRider() != null ? order.getAssignedRider().getId() : null;
        Double lat = overrideLat;
        Double lng = overrideLng;
        Double speed = overrideSpeed;

        if (riderId != null && (lat == null || lng == null)) {
            LocationDtos.RiderLocationSnapshot loc = locationService.getLatestLocation(riderId).orElse(null);
            if (loc != null) {
                lat = loc.lat();
                lng = loc.lng();
                speed = loc.speed();
            } else {
                lat = order.getAssignedRider().getLastLat();
                lng = order.getAssignedRider().getLastLng();
            }
        }

        int eta = EtaCalculator.calculateEtaMinutes(
                order, lat, lng, speed, trackingProps.defaultSpeedKmph()
        );

        return new TrackingDtos.TrackingEvent(
                order.getId(),
                order.getStatus(),
                riderId,
                lat,
                lng,
                eta,
                timestamp != null ? timestamp : Instant.now()
        );
    }

    private void broadcast(UUID orderId, String eventName, Object payload) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(orderId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            sendEvent(orderId, emitter, eventName, payload);
        }
    }

    private void sendEvent(UUID orderId, SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event()
                    .id(UUID.randomUUID().toString())
                    .name(eventName)
                    .data(payload));
        } catch (IOException | IllegalStateException ex) {
            log.debug("Removing disconnected SSE emitter for order {}: {}", orderId, ex.getMessage());
            removeEmitter(orderId, emitter);
        }
    }

    private void removeEmitter(UUID orderId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(orderId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByOrder.remove(orderId, list);
            }
        }
    }
}
