package com.tomato.live.support;

import com.tomato.live.auth.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.dispatch.RiderOfferRepository;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.RiderLocationService;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.payment.PaymentStatus;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.tracking.EtaCalculator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class SupportToolsService {

    private final OrderRepository orderRepository;
    private final RiderLocationService locationService;
    private final RiderOfferRepository offerRepository;
    private final AppProperties appProperties;

    public SupportToolsService(
            OrderRepository orderRepository,
            RiderLocationService locationService,
            RiderOfferRepository offerRepository,
            AppProperties appProperties
    ) {
        this.orderRepository = orderRepository;
        this.locationService = locationService;
        this.offerRepository = offerRepository;
        this.appProperties = appProperties;
    }

    @Transactional(readOnly = true)
    public SupportDtos.OrderDetailsToolResult getOrderDetails(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = requireAuthorizedOrder(orderId, principal);
        return new SupportDtos.OrderDetailsToolResult(
                order.getId(),
                order.getStatus(),
                order.getTotal(),
                order.getRestaurant().getName(),
                order.getPaymentStatus().name(),
                order.getAssignedRider() != null ? order.getAssignedRider().getId() : null,
                order.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public OrderStatus getOrderStatus(UUID orderId, AuthenticatedUser principal) {
        return requireAuthorizedOrder(orderId, principal).getStatus();
    }

    @Transactional(readOnly = true)
    public SupportDtos.RiderLocationToolResult getRiderLocation(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = requireAuthorizedOrder(orderId, principal);
        if (order.getAssignedRider() == null) {
            return new SupportDtos.RiderLocationToolResult(
                    orderId, null, null, null, null, false, false,
                    "No rider has been assigned to this order yet."
            );
        }
        UUID riderId = order.getAssignedRider().getId();
        LocationDtos.RiderLocationSnapshot loc = locationService.getLatestLocation(riderId).orElse(null);
        if (loc == null) {
            return new SupportDtos.RiderLocationToolResult(
                    orderId, riderId, null, null, null, false, false,
                    "Rider live location is currently unavailable."
            );
        }
        return new SupportDtos.RiderLocationToolResult(
                orderId, riderId, loc.lat(), loc.lng(), loc.speed(), loc.online(), true,
                loc.online() ? "Live GPS signal active." : "Rider location ping is stale (>60s)."
        );
    }

    @Transactional(readOnly = true)
    public SupportDtos.EtaToolResult calculateOrderETA(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = requireAuthorizedOrder(orderId, principal);
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return new SupportDtos.EtaToolResult(orderId, null, false, "Order was cancelled.");
        }
        if (order.getStatus() == OrderStatus.DELIVERED) {
            return new SupportDtos.EtaToolResult(orderId, 0, true, "Order has already been delivered.");
        }
        Double lat = null;
        Double lng = null;
        Double speed = null;
        if (order.getAssignedRider() != null) {
            LocationDtos.RiderLocationSnapshot loc = locationService
                    .getLatestLocation(order.getAssignedRider().getId()).orElse(null);
            if (loc != null) {
                lat = loc.lat();
                lng = loc.lng();
                speed = loc.speed();
            }
        }
        int eta = EtaCalculator.calculateEtaMinutes(
                order, lat, lng, speed, appProperties.tracking().defaultSpeedKmph()
        );
        return new SupportDtos.EtaToolResult(orderId, eta, true, "Estimated from current status and distance.");
    }

    @Transactional(readOnly = true)
    public SupportDtos.DelayReasonToolResult getOrderDelayReason(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = requireAuthorizedOrder(orderId, principal);
        Instant now = Instant.now();

        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.UNKNOWN, false,
                    "Order is already " + order.getStatus() + ".");
        }

        if (order.getStatus() == OrderStatus.PLACED) {
            long waitMin = Duration.between(order.getCreatedAt(), now).toMinutes();
            if (order.getPaymentStatus() == PaymentStatus.FAILED || waitMin >= 5) {
                return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.PAYMENT_DELAY, true,
                        "Order is waiting for successful payment confirmation (" + waitMin + " min elapsed).");
            }
            return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.PAYMENT_DELAY, false,
                    "Payment confirmation is in progress.");
        }

        if (order.getStatus() == OrderStatus.ACCEPTED && order.getAcceptedAt() != null) {
            long prepElapsed = Duration.between(order.getAcceptedAt(), now).toMinutes();
            if (prepElapsed > order.getEstimatedPrepMinutes() + 5) {
                return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.RESTAURANT_PREPARATION_DELAY, true,
                        "Restaurant preparation has taken " + prepElapsed + " minutes (estimated "
                                + order.getEstimatedPrepMinutes() + " min).");
            }
            return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.UNKNOWN, false,
                    "Restaurant is preparing your order on schedule.");
        }

        if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null) {
            long expiredCount = offerRepository.countByOrderIdAndStatus(orderId, OfferStatus.EXPIRED);
            if (expiredCount > 0 || order.getDelayReason() == DelayCategory.RIDER_ACCEPTANCE_TIMEOUT) {
                return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.RIDER_ACCEPTANCE_TIMEOUT, true,
                        "Dispatch timed out waiting for " + expiredCount + " rider offer(s) and is reassigning.");
            }
            if (order.getDelayReason() == DelayCategory.RIDER_UNAVAILABLE) {
                return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.RIDER_UNAVAILABLE, true,
                        "No available riders are currently nearby; automatic dispatch retries are running.");
            }
            return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.UNKNOWN, false,
                    "Order is ready and awaiting rider assignment.");
        }

        if (order.getAssignedRider() != null) {
            LocationDtos.RiderLocationSnapshot loc = locationService
                    .getLatestLocation(order.getAssignedRider().getId()).orElse(null);
            if (loc == null || !loc.online()) {
                return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.LOCATION_STALE, true,
                        "The assigned rider's live GPS location has not updated in over 60 seconds.");
            }
            if (order.getStatus() == OrderStatus.PICKED_UP && order.getPickedUpAt() != null) {
                long transitMin = Duration.between(order.getPickedUpAt(), now).toMinutes();
                if ((loc.speed() != null && loc.speed() < 10.0 && transitMin > 10) || transitMin > 30) {
                    return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.TRAFFIC_DELAY, true,
                            "Rider appears delayed in traffic (" + transitMin + " min since pickup).");
                }
            }
        }

        return new SupportDtos.DelayReasonToolResult(orderId, DelayCategory.UNKNOWN, false,
                "No significant delay detected for your order.");
    }

    public UUID resolveTargetOrderId(UUID requestedOrderId, AuthenticatedUser principal) {
        if (requestedOrderId != null) {
            requireAuthorizedOrder(requestedOrderId, principal);
            return requestedOrderId;
        }
        if (principal.role() != Role.CUSTOMER || principal.actorId() == null) {
            throw ApiException.badRequest(com.tomato.live.common.exception.ErrorCode.VALIDATION_ERROR,
                    "orderId is required for non-customer support queries");
        }
        return orderRepository.findTopByCustomerIdOrderByCreatedAtDesc(principal.actorId())
                .map(OrderEntity::getId)
                .orElse(null);
    }

    private OrderEntity requireAuthorizedOrder(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = orderRepository.findWithAssociationsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));
        if (!principal.isAdmin()) {
            boolean owns = principal.role() == Role.CUSTOMER
                    && order.getCustomer().getId().equals(principal.actorId());
            if (!owns) {
                throw ApiException.forbidden("You do not have permission to access this order");
            }
        }
        return order;
    }
}
