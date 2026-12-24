package com.tomato.live.dispatch;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.RiderLocationService;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.rider.RiderEntity;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.support.DelayCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RiderOfferRepository offerRepository;
    private final RiderAssignmentRepository assignmentRepository;
    private final DispatchAttemptRepository attemptRepository;
    private final RiderLocationService locationService;
    private final DispatchOutboxPublisher outboxPublisher;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate requiresNewTx;
    private final AppProperties.Dispatch dispatchProps;

    public DispatchService(
            OrderRepository orderRepository,
            RiderRepository riderRepository,
            RiderOfferRepository offerRepository,
            RiderAssignmentRepository assignmentRepository,
            DispatchAttemptRepository attemptRepository,
            RiderLocationService locationService,
            DispatchOutboxPublisher outboxPublisher,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager,
            AppProperties appProperties
    ) {
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.offerRepository = offerRepository;
        this.assignmentRepository = assignmentRepository;
        this.attemptRepository = attemptRepository;
        this.locationService = locationService;
        this.outboxPublisher = outboxPublisher;
        this.eventPublisher = eventPublisher;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.dispatchProps = appProperties.dispatch();
    }

    public void dispatchOrder(UUID orderId, int attemptNumber) {
        long startedMs = System.currentTimeMillis();

        Optional<OrderEntity> orderOpt = orderRepository.findWithAssociationsById(orderId);
        if (orderOpt.isEmpty()) {
            return;
        }
        OrderEntity order = orderOpt.get();
        if (order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
            recordAttempt(orderId, attemptNumber, null, null, 0, "ALREADY_ASSIGNED",
                    "Order status is " + order.getStatus(), elapsedMs(startedMs));
            return;
        }
        if (offerRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)) {
            return;
        }

        double restLat = order.getRestaurant().getLat();
        double restLng = order.getRestaurant().getLng();

        Set<UUID> triedRiders = new HashSet<>(offerRepository.findTriedRiderIdsByOrderId(orderId));
        Instant now = Instant.now();

        LocationDtos.NearbyRiderCandidate selected = findBestEligibleCandidate(
                restLat, restLng, triedRiders, now
        );

        // If every nearby rider was already tried once in this wave and we still have retries, allow retrying them
        if (selected == null && !triedRiders.isEmpty() && attemptNumber <= dispatchProps.maxRetries()) {
            selected = findBestEligibleCandidate(restLat, restLng, Set.of(), now);
        }

        if (selected == null) {
            handleNoRiderFound(orderId, attemptNumber, elapsedMs(startedMs));
            return;
        }

        final LocationDtos.NearbyRiderCandidate chosen = selected;
        try {
            RiderOfferEntity createdOffer = requiresNewTx.execute(status ->
                    createOfferTransactionally(orderId, chosen, attemptNumber, elapsedMs(startedMs))
            );
            if (createdOffer != null) {
                try {
                    outboxPublisher.enqueueOfferExpiryCheck(createdOffer.getId(), orderId, attemptNumber);
                } catch (Exception ex) {
                    log.debug("Offer expiry delayed message enqueue failed (sweeper will handle): {}", ex.getMessage());
                }
            }
        } catch (DataIntegrityViolationException ex) {
            log.info("Concurrent offer already created for order {}", orderId);
        }
    }

    private LocationDtos.NearbyRiderCandidate findBestEligibleCandidate(
            double restLat,
            double restLng,
            Set<UUID> excludedRiders,
            Instant now
    ) {
        double radius = dispatchProps.searchRadiusKm();
        double maxRadius = dispatchProps.maxRadiusKm();

        while (radius <= maxRadius) {
            List<LocationDtos.NearbyRiderCandidate> nearby = locationService.findNearbyOnlineRiders(
                    restLat, restLng, radius, dispatchProps.maxCandidates()
            );

            if (!nearby.isEmpty()) {
                List<UUID> candidateIds = nearby.stream()
                        .map(LocationDtos.NearbyRiderCandidate::riderId)
                        .filter(id -> !excludedRiders.contains(id))
                        .toList();

                if (!candidateIds.isEmpty()) {
                    Map<UUID, RiderEntity> eligibleMap = riderRepository.findEligibleByIds(candidateIds).stream()
                            .collect(Collectors.toMap(RiderEntity::getId, Function.identity()));

                    for (LocationDtos.NearbyRiderCandidate candidate : nearby) {
                        UUID rId = candidate.riderId();
                        if (excludedRiders.contains(rId) || !eligibleMap.containsKey(rId)) {
                            continue;
                        }
                        if (offerRepository.existsByRiderIdAndStatusAndExpiresAtAfter(rId, OfferStatus.PENDING, now)) {
                            continue;
                        }
                        return candidate;
                    }
                }
            }

            if (radius >= maxRadius) {
                break;
            }
            radius = Math.min(maxRadius, radius * 2.0);
        }
        return null;
    }

    private RiderOfferEntity createOfferTransactionally(
            UUID orderId,
            LocationDtos.NearbyRiderCandidate candidate,
            int attemptNumber,
            long latencyMs
    ) {
        OrderEntity order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
            return null;
        }
        if (offerRepository.existsByOrderIdAndStatus(orderId, OfferStatus.PENDING)) {
            return null;
        }

        RiderEntity rider = riderRepository.findByIdForUpdate(candidate.riderId()).orElse(null);
        if (rider == null || rider.getActiveOrderCount() >= rider.getCapacity()) {
            return null;
        }
        Instant now = Instant.now();
        if (offerRepository.existsByRiderIdAndStatusAndExpiresAtAfter(rider.getId(), OfferStatus.PENDING, now)) {
            return null;
        }

        RiderOfferEntity offer = new RiderOfferEntity();
        offer.setOrder(order);
        offer.setRider(rider);
        offer.setStatus(OfferStatus.PENDING);
        offer.setDistanceMeters(candidate.distanceMeters());
        offer.setAttemptNumber(attemptNumber);
        offer.setOfferedAt(now);
        offer.setExpiresAt(now.plusSeconds(dispatchProps.offerTimeoutSeconds()));
        offer = offerRepository.saveAndFlush(offer);

        order.setDispatchRetryCount(attemptNumber);
        orderRepository.save(order);

        recordAttempt(orderId, attemptNumber, rider.getId(), offer.getId(), 1, "OFFER_SENT", null, latencyMs);
        log.info("Offer {} sent to rider {} for order {} (dist={}m, attempt={})",
                offer.getId(), rider.getId(), orderId, Math.round(candidate.distanceMeters()), attemptNumber);
        return offer;
    }

    private void handleNoRiderFound(UUID orderId, int attemptNumber, long latencyMs) {
        requiresNewTx.executeWithoutResult(status -> {
            orderRepository.findByIdForUpdate(orderId).ifPresent(order -> {
                if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null) {
                    order.setDelayReason(DelayCategory.RIDER_UNAVAILABLE);
                    order.setDispatchRetryCount(attemptNumber);
                    orderRepository.save(order);
                }
            });
            recordAttempt(orderId, attemptNumber, null, null, 0, "NO_RIDERS_FOUND",
                    "No eligible online riders with available capacity", latencyMs);
        });

        if (attemptNumber < dispatchProps.maxRetries()) {
            try {
                outboxPublisher.enqueueDelayedRetry(orderId, attemptNumber + 1);
            } catch (Exception ex) {
                log.warn("Failed to schedule delayed dispatch retry for order {}: {}", orderId, ex.getMessage());
            }
        }
    }

    @Transactional(readOnly = true)
    public DispatchDtos.RiderOffersResponse getPendingOffers(UUID riderId, AuthenticatedUser principal) {
        if (!principal.isAdmin() && !riderId.equals(principal.actorId())) {
            throw ApiException.forbidden("You cannot view offers for another rider");
        }
        List<DispatchDtos.OfferItemResponse> items = offerRepository
                .findByRiderIdAndStatusAndExpiresAtAfterOrderByOfferedAtDesc(
                        riderId, OfferStatus.PENDING, Instant.now()
                ).stream()
                .map(o -> new DispatchDtos.OfferItemResponse(
                        o.getId(),
                        o.getOrder().getId(),
                        o.getDistanceMeters(),
                        o.getExpiresAt(),
                        o.getStatus()
                ))
                .toList();
        return new DispatchDtos.RiderOffersResponse(items);
    }

    @Transactional
    public DispatchDtos.AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId, AuthenticatedUser principal) {
        if (!principal.isAdmin() && !riderId.equals(principal.actorId())) {
            throw ApiException.forbidden("You cannot accept an offer on behalf of another rider");
        }

        RiderOfferEntity preCheck = offerRepository.findById(offerId)
                .orElseThrow(() -> ApiException.notFound("Offer not found"));
        if (!preCheck.getRider().getId().equals(riderId)) {
            throw ApiException.forbidden("Offer does not belong to this rider");
        }

        Instant now = Instant.now();
        // Persist expiration in separate transaction if past deadline before throwing 409
        Integer expiredRows = requiresNewTx.execute(tx -> offerRepository.expireIfPastDeadline(offerId, now));
        if (expiredRows != null && expiredRows > 0) {
            throw ApiException.conflict(ErrorCode.OFFER_EXPIRED, "Offer has expired");
        }

        UUID orderId = preCheck.getOrder().getId();

        // Canonical lock ordering prevents deadlocks: orders -> riders -> rider_offers
        OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));
        RiderEntity rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> ApiException.notFound("Rider not found"));
        RiderOfferEntity offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> ApiException.notFound("Offer not found"));

        if (!offer.getRider().getId().equals(riderId)) {
            throw ApiException.forbidden("Offer does not belong to this rider");
        }
        if (offer.getStatus() == OfferStatus.EXPIRED) {
            throw ApiException.conflict(ErrorCode.OFFER_EXPIRED, "Offer has expired");
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw ApiException.conflict(ErrorCode.OFFER_NOT_PENDING, "Offer is no longer pending: " + offer.getStatus());
        }
        if (order.getAssignedRider() != null) {
            throw ApiException.conflict(ErrorCode.ORDER_ALREADY_ASSIGNED, "Order is already assigned to another rider");
        }
        if (order.getStatus() != OrderStatus.READY) {
            throw ApiException.conflict(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Order is not in READY state: " + order.getStatus());
        }
        if (rider.getActiveOrderCount() >= rider.getCapacity()) {
            throw ApiException.conflict(ErrorCode.RIDER_CAPACITY_EXCEEDED, "Rider has reached maximum capacity");
        }

        int newActiveCount = rider.getActiveOrderCount() + 1;
        rider.setActiveOrderCount(newActiveCount);
        if (newActiveCount >= rider.getCapacity()) {
            rider.setStatus(com.tomato.live.rider.RiderStatus.BUSY);
        }
        riderRepository.saveAndFlush(rider);

        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setRespondedAt(now);
        offerRepository.save(offer);

        offerRepository.cancelOtherPendingOffersForOrder(orderId, offerId, now);

        RiderAssignmentEntity assignment = new RiderAssignmentEntity();
        assignment.setOrder(order);
        assignment.setRider(rider);
        assignment.setOffer(offer);
        assignment.setStatus(AssignmentStatus.ACTIVE);
        assignment.setAssignedAt(now);
        assignment = assignmentRepository.saveAndFlush(assignment);

        order.setAssignedRider(rider);
        if (order.getDelayReason() == DelayCategory.RIDER_UNAVAILABLE
                || order.getDelayReason() == DelayCategory.RIDER_ACCEPTANCE_TIMEOUT) {
            order.setDelayReason(null);
        }
        orderRepository.save(order);

        recordAttempt(orderId, offer.getAttemptNumber(), riderId, offerId, 1, "OFFER_ACCEPTED", null, 0L);

        eventPublisher.publishEvent(new OrderEvents.OrderAssignmentChangedEvent(orderId, riderId, true));
        eventPublisher.publishEvent(new OrderEvents.OrderStatusChangedEvent(orderId, order.getStatus(), riderId));

        return new DispatchDtos.AcceptOfferResponse(
                assignment.getId(),
                offerId,
                orderId,
                riderId,
                assignment.getStatus(),
                assignment.getAssignedAt()
        );
    }

    @Transactional
    public DispatchDtos.RejectOfferResponse rejectOffer(UUID riderId, UUID offerId, AuthenticatedUser principal) {
        if (!principal.isAdmin() && !riderId.equals(principal.actorId())) {
            throw ApiException.forbidden("You cannot reject an offer on behalf of another rider");
        }

        RiderOfferEntity offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> ApiException.notFound("Offer not found"));
        if (!offer.getRider().getId().equals(riderId)) {
            throw ApiException.forbidden("Offer does not belong to this rider");
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw ApiException.conflict(ErrorCode.OFFER_NOT_PENDING, "Offer is no longer pending");
        }

        offer.setStatus(OfferStatus.REJECTED);
        offer.setRespondedAt(Instant.now());
        offerRepository.save(offer);

        UUID orderId = offer.getOrder().getId();
        int nextAttempt = offer.getAttemptNumber() + 1;
        recordAttempt(orderId, offer.getAttemptNumber(), riderId, offerId, 1, "OFFER_REJECTED", null, 0L);

        try {
            outboxPublisher.enqueueDispatch(orderId, nextAttempt);
        } catch (Exception ex) {
            log.warn("Failed to re-enqueue dispatch after rejection for order {}: {}", orderId, ex.getMessage());
        }

        return new DispatchDtos.RejectOfferResponse(offerId, orderId, OfferStatus.REJECTED);
    }

    public void handleOfferExpiry(UUID offerId) {
        Instant now = Instant.now();
        UUID[] orderIdHolder = new UUID[1];
        int[] nextAttemptHolder = new int[1];

        Boolean expired = requiresNewTx.execute(tx -> {
            int updated = offerRepository.expireIfPastDeadline(offerId, now);
            if (updated == 0) {
                return false;
            }
            RiderOfferEntity offer = offerRepository.findById(offerId).orElse(null);
            if (offer == null) {
                return false;
            }
            UUID orderId = offer.getOrder().getId();
            orderIdHolder[0] = orderId;
            nextAttemptHolder[0] = offer.getAttemptNumber() + 1;

            orderRepository.findByIdForUpdate(orderId).ifPresent(order -> {
                if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null) {
                    order.setDelayReason(DelayCategory.RIDER_ACCEPTANCE_TIMEOUT);
                    orderRepository.save(order);
                }
            });
            recordAttempt(orderId, offer.getAttemptNumber(), offer.getRider().getId(),
                    offerId, 1, "OFFER_EXPIRED", "Rider did not respond within timeout", 0L);
            return true;
        });

        if (Boolean.TRUE.equals(expired) && orderIdHolder[0] != null) {
            try {
                outboxPublisher.enqueueDispatch(orderIdHolder[0], nextAttemptHolder[0]);
            } catch (Exception ex) {
                log.warn("Failed to re-enqueue dispatch after offer expiry {}: {}", offerId, ex.getMessage());
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.dispatch.offer-sweep-interval-ms:2000}")
    public void sweepExpiredOffers() {
        List<UUID> expiredIds = offerRepository.findExpiredPendingOfferIds(Instant.now());
        for (UUID offerId : expiredIds) {
            handleOfferExpiry(offerId);
        }
    }

    private void recordAttempt(
            UUID orderId,
            int attemptNumber,
            UUID riderId,
            UUID offerId,
            int candidateCount,
            String outcome,
            String failureReason,
            long latencyMs
    ) {
        DispatchAttemptEntity attempt = new DispatchAttemptEntity();
        attempt.setOrderId(orderId);
        attempt.setAttemptNumber(attemptNumber);
        attempt.setSelectedRiderId(riderId);
        attempt.setOfferId(offerId);
        attempt.setCandidateCount(candidateCount);
        attempt.setOutcome(outcome);
        attempt.setFailureReason(failureReason);
        attempt.setLatencyMs(latencyMs);
        attemptRepository.save(attempt);
    }

    private long elapsedMs(long startedMs) {
        return Math.max(0L, System.currentTimeMillis() - startedMs);
    }
}
