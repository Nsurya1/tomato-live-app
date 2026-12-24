package com.tomato.live.location;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.validation.GeoValidation;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.RiderAssignmentRepository;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RiderLocationService {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationService.class);

    public static final String RIDERS_GEO_KEY = "riders:geo";
    public static final String RIDERS_LAST_SEEN_KEY = "riders:last_seen";
    private static final String RIDER_STATE_PREFIX = "rider:state:";
    private static final String RIDER_ACTIVE_ORDERS_PREFIX = "rider:active_orders:";

    private final StringRedisTemplate redisTemplate;
    private final RiderRepository riderRepository;
    private final RiderAssignmentRepository assignmentRepository;
    private final RiderLocationRepository locationHistoryRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate requiresNewTx;
    private final long offlineThresholdMs;
    private final long historySampleIntervalMs;

    private final ConcurrentHashMap<UUID, Long> lastHistoryPersistMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> knownOnline = new ConcurrentHashMap<>();

    public RiderLocationService(
            StringRedisTemplate redisTemplate,
            RiderRepository riderRepository,
            RiderAssignmentRepository assignmentRepository,
            RiderLocationRepository locationHistoryRepository,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager,
            AppProperties appProperties
    ) {
        this.redisTemplate = redisTemplate;
        this.riderRepository = riderRepository;
        this.assignmentRepository = assignmentRepository;
        this.locationHistoryRepository = locationHistoryRepository;
        this.eventPublisher = eventPublisher;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.offlineThresholdMs = appProperties.location().offlineThresholdSeconds() * 1000L;
        this.historySampleIntervalMs = appProperties.location().historySampleIntervalSeconds() * 1000L;
    }

    public LocationDtos.LocationAckResponse recordLocationPing(
            UUID riderId,
            LocationDtos.LocationPingRequest request,
            AuthenticatedUser principal
    ) {
        if (!principal.isAdmin() && !riderId.equals(principal.actorId())) {
            throw ApiException.forbidden("You cannot submit location updates for another rider");
        }
        GeoValidation.validateCoordinates(request.lat(), request.lng());

        Instant now = Instant.now();
        long nowMs = now.toEpochMilli();
        Instant pingTs = request.timestamp() != null ? request.timestamp() : now;

        storeLocationInRedis(riderId, request.lat(), request.lng(), request.heading(), request.speed(), nowMs);

        // Only update PostgreSQL rider status on OFFLINE -> ONLINE transition (not on every 5s ping)
        if (!Boolean.TRUE.equals(knownOnline.put(riderId, Boolean.TRUE))) {
            requiresNewTx.executeWithoutResult(status ->
                    riderRepository.markOnlineIfOffline(riderId, pingTs, request.lat(), request.lng())
            );
        }

        // Throttled optional breadcrumb persistence
        maybePersistSampledHistory(riderId, request, pingTs, nowMs);

        List<UUID> activeOrders = getActiveOrdersForRider(riderId);
        if (!activeOrders.isEmpty()) {
            eventPublisher.publishEvent(new RiderLocationUpdatedEvent(
                    riderId,
                    request.lat(),
                    request.lng(),
                    request.heading(),
                    request.speed(),
                    pingTs,
                    activeOrders
            ));
        }

        return new LocationDtos.LocationAckResponse(riderId, request.lat(), request.lng(), now, true);
    }

    public void seedRiderLocation(UUID riderId, double lat, double lng) {
        GeoValidation.validateCoordinates(lat, lng);
        long nowMs = Instant.now().toEpochMilli();
        storeLocationInRedis(riderId, lat, lng, 0.0, 25.0, nowMs);
        knownOnline.put(riderId, Boolean.TRUE);
    }

    public void storeLocationInRedis(
            UUID riderId,
            double lat,
            double lng,
            Double heading,
            Double speed,
            long seenEpochMs
    ) {
        String member = riderId.toString();
        redisTemplate.opsForGeo().add(RIDERS_GEO_KEY, new Point(lng, lat), member);
        redisTemplate.opsForZSet().add(RIDERS_LAST_SEEN_KEY, member, (double) seenEpochMs);

        Map<String, String> state = new HashMap<>();
        state.put("lat", Double.toString(lat));
        state.put("lng", Double.toString(lng));
        state.put("heading", heading != null ? Double.toString(heading) : "0");
        state.put("speed", speed != null ? Double.toString(speed) : "0");
        state.put("lastSeenMs", Long.toString(seenEpochMs));
        state.put("online", "true");
        redisTemplate.opsForHash().putAll(RIDER_STATE_PREFIX + member, state);
    }

    public Optional<LocationDtos.RiderLocationSnapshot> getLatestLocation(UUID riderId) {
        String key = RIDER_STATE_PREFIX + riderId;
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        try {
            double lat = Double.parseDouble(String.valueOf(entries.get("lat")));
            double lng = Double.parseDouble(String.valueOf(entries.get("lng")));
            Double heading = entries.get("heading") != null ? Double.parseDouble(String.valueOf(entries.get("heading"))) : null;
            Double speed = entries.get("speed") != null ? Double.parseDouble(String.valueOf(entries.get("speed"))) : null;
            long lastSeenMs = Long.parseLong(String.valueOf(entries.get("lastSeenMs")));
            boolean online = Boolean.parseBoolean(String.valueOf(entries.get("online")))
                    && (Instant.now().toEpochMilli() - lastSeenMs) <= offlineThresholdMs;

            return Optional.of(new LocationDtos.RiderLocationSnapshot(
                    riderId, lat, lng, heading, speed, lastSeenMs, online
            ));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    public List<LocationDtos.NearbyRiderCandidate> findNearbyOnlineRiders(
            double lat,
            double lng,
            double radiusKm,
            int maxCandidates
    ) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().radius(
                RIDERS_GEO_KEY,
                new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS)),
                RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                        .includeDistance()
                        .includeCoordinates()
                        .sortAscending()
                        .limit(maxCandidates)
        );

        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        long cutoffMs = Instant.now().toEpochMilli() - offlineThresholdMs;
        List<LocationDtos.NearbyRiderCandidate> candidates = new ArrayList<>();

        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results.getContent()) {
            String member = result.getContent().getName();
            Double score = redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, member);
            if (score == null || score.longValue() < cutoffMs) {
                continue;
            }
            try {
                UUID riderId = UUID.fromString(member);
                double distanceMeters = result.getDistance() != null
                        ? result.getDistance().in(Metrics.KILOMETERS).getValue() * 1000.0
                        : 0.0;
                Point point = result.getContent().getPoint();
                double rLat = point != null ? point.getY() : lat;
                double rLng = point != null ? point.getX() : lng;
                candidates.add(new LocationDtos.NearbyRiderCandidate(riderId, distanceMeters, rLat, rLng));
            } catch (IllegalArgumentException ignored) {
                // Skip malformed member IDs
            }
        }
        return candidates;
    }

    @Scheduled(fixedDelayString = "${app.location.offline-sweep-interval-ms:5000}")
    @Transactional
    public void markStaleRidersOffline() {
        long cutoffMs = Instant.now().toEpochMilli() - offlineThresholdMs;
        Set<String> staleMembers = redisTemplate.opsForZSet()
                .rangeByScore(RIDERS_LAST_SEEN_KEY, Double.NEGATIVE_INFINITY, (double) cutoffMs);

        if (staleMembers == null || staleMembers.isEmpty()) {
            return;
        }

        List<UUID> staleIds = new ArrayList<>();
        for (String member : staleMembers) {
            redisTemplate.opsForGeo().remove(RIDERS_GEO_KEY, member);
            redisTemplate.opsForZSet().remove(RIDERS_LAST_SEEN_KEY, member);
            redisTemplate.opsForHash().put(RIDER_STATE_PREFIX + member, "online", "false");
            try {
                UUID riderId = UUID.fromString(member);
                staleIds.add(riderId);
                knownOnline.put(riderId, Boolean.FALSE);
            } catch (IllegalArgumentException ignored) {
            }
        }

        if (!staleIds.isEmpty()) {
            int updated = riderRepository.markOfflineBatch(staleIds);
            log.debug("Marked {} stale riders OFFLINE (cutoffMs={})", updated, cutoffMs);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderAssignmentChanged(OrderEvents.OrderAssignmentChangedEvent event) {
        String key = RIDER_ACTIVE_ORDERS_PREFIX + event.riderId();
        if (event.active()) {
            redisTemplate.opsForSet().add(key, event.orderId().toString());
        } else {
            redisTemplate.opsForSet().remove(key, event.orderId().toString());
        }
    }

    public List<UUID> getActiveOrdersForRider(UUID riderId) {
        String key = RIDER_ACTIVE_ORDERS_PREFIX + riderId;
        Set<String> cached = redisTemplate.opsForSet().members(key);
        if (cached != null && !cached.isEmpty()) {
            return cached.stream().map(UUID::fromString).toList();
        }
        return assignmentRepository.findActiveOrderIdsByRiderId(riderId);
    }

    private void maybePersistSampledHistory(
            UUID riderId,
            LocationDtos.LocationPingRequest req,
            Instant pingTs,
            long nowMs
    ) {
        Long last = lastHistoryPersistMs.get(riderId);
        if (last != null && (nowMs - last) < historySampleIntervalMs) {
            return;
        }
        lastHistoryPersistMs.put(riderId, nowMs);
        riderRepository.findById(riderId).ifPresent(rider -> {
            RiderLocationEntity entity = new RiderLocationEntity();
            entity.setRider(rider);
            entity.setLat(req.lat());
            entity.setLng(req.lng());
            entity.setHeading(req.heading());
            entity.setSpeed(req.speed());
            entity.setRecordedAt(pingTs);
            locationHistoryRepository.save(entity);
        });
    }
}
