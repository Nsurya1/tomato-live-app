package com.tomato.live.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.auth.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;
import com.tomato.live.common.validation.GeoValidation;
import com.tomato.live.customer.CustomerEntity;
import com.tomato.live.customer.CustomerRepository;
import com.tomato.live.dispatch.AssignmentStatus;
import com.tomato.live.dispatch.OutboxEventEntity;
import com.tomato.live.dispatch.OutboxEventRepository;
import com.tomato.live.dispatch.OutboxStatus;
import com.tomato.live.dispatch.RiderAssignmentEntity;
import com.tomato.live.dispatch.RiderAssignmentRepository;
import com.tomato.live.dispatch.RiderOfferRepository;
import com.tomato.live.payment.PaymentEntity;
import com.tomato.live.payment.PaymentRepository;
import com.tomato.live.payment.PaymentStatus;
import com.tomato.live.restaurant.MenuItemEntity;
import com.tomato.live.restaurant.MenuItemRepository;
import com.tomato.live.restaurant.RestaurantEntity;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.security.JwtService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderService {

    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final PaymentRepository paymentRepository;
    private final RiderAssignmentRepository assignmentRepository;
    private final RiderOfferRepository offerRepository;
    private final RiderRepository riderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            IdempotencyRecordRepository idempotencyRepository,
            CustomerRepository customerRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            PaymentRepository paymentRepository,
            RiderAssignmentRepository assignmentRepository,
            RiderOfferRepository offerRepository,
            RiderRepository riderRepository,
            OutboxEventRepository outboxEventRepository,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper
    ) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.customerRepository = customerRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.paymentRepository = paymentRepository;
        this.assignmentRepository = assignmentRepository;
        this.offerRepository = offerRepository;
        this.riderRepository = riderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public OrderDtos.OrderResponse createOrder(
            OrderDtos.CreateOrderRequest request,
            String idempotencyKey,
            AuthenticatedUser principal
    ) {
        GeoValidation.validateCoordinates(request.deliveryLat(), request.deliveryLng());

        CustomerEntity customer = customerRepository.findByUserId(principal.userId())
                .orElseThrow(() -> ApiException.forbidden("Only customer accounts can place orders"));

        String normalizedKey = StringUtils.hasText(idempotencyKey) ? idempotencyKey.trim() : null;
        String requestHash = normalizedKey != null ? computeCanonicalRequestHash(request) : null;

        if (normalizedKey != null) {
            var existing = idempotencyRepository.findByCustomerIdAndIdempotencyKey(customer.getId(), normalizedKey);
            if (existing.isPresent()) {
                IdempotencyRecordEntity record = existing.get();
                if (!record.getRequestHash().equals(requestHash)) {
                    throw ApiException.conflict(
                            ErrorCode.IDEMPOTENCY_CONFLICT,
                            "Idempotency-Key was already used with a different request payload"
                    );
                }
                return deserializeResponse(record.getResponseBody());
            }
        }

        RestaurantEntity restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> ApiException.notFound("Restaurant not found"));
        if (!restaurant.isOpen()) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "Restaurant is currently closed");
        }

        OrderEntity order = new OrderEntity();
        order.setCustomer(customer);
        order.setRestaurant(restaurant);
        order.setStatus(OrderStatus.PLACED);
        order.setPaymentStatus(PaymentStatus.PENDING);
        order.setDeliveryLat(request.deliveryLat());
        order.setDeliveryLng(request.deliveryLng());
        order.setDeliveryAddress(request.deliveryAddress());
        order.setEstimatedPrepMinutes(restaurant.getAvgPrepTimeMinutes());

        BigDecimal serverTotal = BigDecimal.ZERO;
        List<OrderItemEntity> orderItems = new ArrayList<>();

        for (var itemReq : request.items()) {
            MenuItemEntity menuItem = menuItemRepository.findById(itemReq.menuItemId())
                    .orElseThrow(() -> ApiException.notFound("Menu item not found: " + itemReq.menuItemId()));

            if (!menuItem.getRestaurant().getId().equals(restaurant.getId())) {
                throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR,
                        "Menu item does not belong to the selected restaurant: " + itemReq.menuItemId());
            }
            if (!menuItem.isAvailable()) {
                throw ApiException.conflict(ErrorCode.CONFLICT,
                        "Menu item is currently unavailable: " + menuItem.getName());
            }

            BigDecimal unitPrice = menuItem.getPrice().setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(itemReq.quantity()));
            serverTotal = serverTotal.add(lineTotal);

            OrderItemEntity orderItem = new OrderItemEntity();
            orderItem.setOrder(order);
            orderItem.setMenuItem(menuItem);
            orderItem.setItemName(menuItem.getName());
            orderItem.setUnitPrice(unitPrice);
            orderItem.setQuantity(itemReq.quantity());
            orderItem.setLineTotal(lineTotal);
            orderItems.add(orderItem);
        }

        order.setTotal(serverTotal);
        order = orderRepository.save(order);
        orderItemRepository.saveAll(orderItems);

        PaymentEntity payment = new PaymentEntity();
        payment.setOrder(order);
        payment.setAmount(serverTotal);
        payment.setStatus(PaymentStatus.PENDING);
        paymentRepository.save(payment);

        recordHistory(order, null, OrderStatus.PLACED, principal.userId(), principal.role().name(), "Order placed");

        OrderDtos.OrderResponse response = toOrderResponse(order, orderItems);

        if (normalizedKey != null) {
            IdempotencyRecordEntity record = new IdempotencyRecordEntity();
            record.setCustomer(customer);
            record.setIdempotencyKey(normalizedKey);
            record.setRequestHash(requestHash);
            record.setOrderId(order.getId());
            record.setResponseStatus(HttpStatus.CREATED.value());
            record.setResponseBody(serializeResponse(response));
            record.setExpiresAt(Instant.now().plus(IDEMPOTENCY_TTL));
            idempotencyRepository.save(record);
        }

        eventPublisher.publishEvent(new OrderEvents.OrderStatusChangedEvent(order.getId(), OrderStatus.PLACED, null));
        return response;
    }

    @Transactional
    public OrderDtos.OrderResponse updateStatus(
            UUID orderId,
            OrderDtos.UpdateOrderStatusRequest request,
            AuthenticatedUser principal
    ) {
        OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));

        OrderStatus target = request.status();
        OrderStatus current = order.getStatus();

        OrderStateMachine.validateTransition(current, target, false);
        authorizeTransition(order, target, principal);

        Instant now = Instant.now();
        order.setStatus(target);

        switch (target) {
            case READY -> {
                order.setReadyAt(now);
                order = orderRepository.save(order);
                OutboxEventEntity outbox = new OutboxEventEntity();
                outbox.setAggregateType("ORDER");
                outbox.setAggregateId(order.getId());
                outbox.setEventType("ORDER_READY");
                outbox.setPayload(serializeOutboxPayload(order.getId(), 1));
                outbox.setStatus(OutboxStatus.PENDING);
                outbox = outboxEventRepository.save(outbox);
                eventPublisher.publishEvent(new OrderEvents.OrderReadyEvent(order.getId(), outbox.getId()));
            }
            case PICKED_UP -> {
                if (order.getAssignedRider() == null) {
                    throw ApiException.conflict(ErrorCode.CONFLICT,
                            "Order cannot be picked up before a rider is assigned");
                }
                order.setPickedUpAt(now);
                order = orderRepository.save(order);
            }
            case DELIVERED -> {
                order.setDeliveredAt(now);
                order = orderRepository.save(order);
                completeActiveAssignment(order, now);
            }
            case CANCELLED -> {
                order.setCancelledAt(now);
                order.setCancellationReason(request.reason());
                offerRepository.cancelAllPendingOffersForOrder(order.getId(), now);
                cancelActiveAssignmentIfPresent(order, now);
                order = orderRepository.save(order);
            }
            default -> throw ApiException.conflict(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Unsupported status transition target: " + target);
        }

        recordHistory(order, current, target, principal.userId(), principal.role().name(), request.reason());

        UUID riderId = order.getAssignedRider() != null ? order.getAssignedRider().getId() : null;
        eventPublisher.publishEvent(new OrderEvents.OrderStatusChangedEvent(order.getId(), target, riderId));

        return toOrderResponse(order, orderItemRepository.findByOrderId(order.getId()));
    }

    @Transactional(readOnly = true)
    public OrderDtos.OrderResponse getOrder(UUID orderId, AuthenticatedUser principal) {
        OrderEntity order = orderRepository.findWithAssociationsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found"));
        authorizeRead(order, principal);
        return toOrderResponse(order, orderItemRepository.findByOrderId(orderId));
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderResponse> getCustomerOrders(AuthenticatedUser principal) {
        CustomerEntity customer = customerRepository.findByUserId(principal.userId())
                .orElseThrow(() -> ApiException.notFound("Customer profile not found"));
        return orderRepository.findByCustomerIdOrderByCreatedAtDesc(customer.getId()).stream()
                .map(o -> toOrderResponse(o, orderItemRepository.findByOrderId(o.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderResponse> getRestaurantOrders(UUID restaurantId, AuthenticatedUser principal) {
        if (!principal.isAdmin() && !restaurantId.equals(principal.actorId())) {
            throw ApiException.forbidden("You do not own this restaurant");
        }
        return orderRepository.findByRestaurantIdOrderByCreatedAtDesc(restaurantId).stream()
                .map(o -> toOrderResponse(o, orderItemRepository.findByOrderId(o.getId())))
                .toList();
    }

    public void recordHistory(
            OrderEntity order,
            OrderStatus from,
            OrderStatus to,
            UUID userId,
            String role,
            String reason
    ) {
        OrderStatusHistoryEntity h = new OrderStatusHistoryEntity();
        h.setOrder(order);
        h.setFromStatus(from);
        h.setToStatus(to);
        h.setChangedByUserId(userId);
        h.setChangedByRole(role);
        h.setReason(reason);
        statusHistoryRepository.save(h);
    }

    private void authorizeRead(OrderEntity order, AuthenticatedUser principal) {
        if (principal.isAdmin()) {
            return;
        }
        boolean isCustomerOwner = principal.role() == Role.CUSTOMER
                && order.getCustomer().getId().equals(principal.actorId());
        boolean isRestaurantOwner = principal.role() == Role.RESTAURANT
                && order.getRestaurant().getId().equals(principal.actorId());
        boolean isAssignedRider = principal.role() == Role.RIDER
                && order.getAssignedRider() != null
                && order.getAssignedRider().getId().equals(principal.actorId());

        if (!isCustomerOwner && !isRestaurantOwner && !isAssignedRider) {
            throw ApiException.forbidden("You do not have permission to view this order");
        }
    }

    private void authorizeTransition(OrderEntity order, OrderStatus target, AuthenticatedUser principal) {
        if (principal.isAdmin()) {
            return;
        }
        if (target == OrderStatus.READY) {
            if (principal.role() != Role.RESTAURANT || !order.getRestaurant().getId().equals(principal.actorId())) {
                throw ApiException.forbidden("Only the owning restaurant can mark an order READY");
            }
        } else if (target == OrderStatus.PICKED_UP || target == OrderStatus.DELIVERED) {
            if (principal.role() != Role.RIDER
                    || order.getAssignedRider() == null
                    || !order.getAssignedRider().getId().equals(principal.actorId())) {
                throw ApiException.forbidden("Only the assigned rider can mark an order " + target);
            }
        } else if (target == OrderStatus.CANCELLED) {
            if (!OrderStateMachine.isRoleAllowedForCancellation(order.getStatus(), principal.role())) {
                throw ApiException.forbidden("Your role cannot cancel an order in state " + order.getStatus());
            }
            boolean ownerMatch = (principal.role() == Role.CUSTOMER && order.getCustomer().getId().equals(principal.actorId()))
                    || (principal.role() == Role.RESTAURANT && order.getRestaurant().getId().equals(principal.actorId()));
            if (!ownerMatch) {
                throw ApiException.forbidden("You do not own this order");
            }
        }
    }

    private void completeActiveAssignment(OrderEntity order, Instant now) {
        assignmentRepository.findByOrderIdAndStatus(order.getId(), AssignmentStatus.ACTIVE)
                .ifPresent(assignment -> {
                    assignment.setStatus(AssignmentStatus.COMPLETED);
                    assignment.setCompletedAt(now);
                    assignmentRepository.save(assignment);
                    UUID riderId = assignment.getRider().getId();
                    riderRepository.releaseCapacityAtomically(riderId);
                    eventPublisher.publishEvent(new OrderEvents.OrderAssignmentChangedEvent(order.getId(), riderId, false));
                });
    }

    private void cancelActiveAssignmentIfPresent(OrderEntity order, Instant now) {
        assignmentRepository.findByOrderIdAndStatus(order.getId(), AssignmentStatus.ACTIVE)
                .ifPresent(assignment -> {
                    assignment.setStatus(AssignmentStatus.CANCELLED);
                    assignment.setCompletedAt(now);
                    assignmentRepository.save(assignment);
                    UUID riderId = assignment.getRider().getId();
                    riderRepository.releaseCapacityAtomically(riderId);
                    eventPublisher.publishEvent(new OrderEvents.OrderAssignmentChangedEvent(order.getId(), riderId, false));
                });
    }

    private String computeCanonicalRequestHash(OrderDtos.CreateOrderRequest req) {
        List<String> sortedItems = req.items().stream()
                .sorted(Comparator.comparing(i -> i.menuItemId().toString()))
                .map(i -> i.menuItemId() + ":" + i.quantity())
                .toList();
        String canonical = req.restaurantId() + "|" + sortedItems + "|"
                + req.deliveryLat() + "|" + req.deliveryLng() + "|"
                + (req.deliveryAddress() == null ? "" : req.deliveryAddress().trim());
        return JwtService.sha256Hex(canonical);
    }

    private String serializeOutboxPayload(UUID orderId, int attemptNumber) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "orderId", orderId.toString(),
                    "attemptNumber", attemptNumber
            ));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox payload", e);
        }
    }

    private String serializeResponse(OrderDtos.OrderResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency response", e);
        }
    }

    private OrderDtos.OrderResponse deserializeResponse(String json) {
        try {
            return objectMapper.readValue(json, OrderDtos.OrderResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached idempotency response", e);
        }
    }

    public OrderDtos.OrderResponse toOrderResponse(OrderEntity o, List<OrderItemEntity> items) {
        List<OrderDtos.OrderItemResponse> itemDtos = items.stream()
                .map(i -> new OrderDtos.OrderItemResponse(
                        i.getId(),
                        i.getMenuItem().getId(),
                        i.getItemName(),
                        OrderDtos.OrderResponse.normalizeAmount(i.getUnitPrice()),
                        i.getQuantity(),
                        OrderDtos.OrderResponse.normalizeAmount(i.getLineTotal())
                ))
                .toList();

        List<OrderDtos.OrderStatusHistoryResponse> historyDtos = statusHistoryRepository
                .findByOrderIdOrderByCreatedAtAsc(o.getId()).stream()
                .map(h -> new OrderDtos.OrderStatusHistoryResponse(
                        h.getFromStatus(),
                        h.getToStatus(),
                        h.getChangedByRole(),
                        h.getReason(),
                        h.getCreatedAt()
                ))
                .toList();

        return new OrderDtos.OrderResponse(
                o.getId(),
                o.getStatus(),
                OrderDtos.OrderResponse.normalizeAmount(o.getTotal()),
                o.getCustomer().getId(),
                o.getRestaurant().getId(),
                o.getAssignedRider() != null ? o.getAssignedRider().getId() : null,
                o.getPaymentStatus(),
                o.getDeliveryLat(),
                o.getDeliveryLng(),
                o.getDeliveryAddress(),
                o.getEstimatedPrepMinutes(),
                o.getDelayReason(),
                itemDtos,
                historyDtos,
                o.getCreatedAt(),
                o.getUpdatedAt()
        );
    }
}
