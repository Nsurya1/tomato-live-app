package com.tomato.live.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderService;
import com.tomato.live.order.OrderStateMachine;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.JwtService;
import com.tomato.live.support.DelayCategory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class PaymentWebhookService {

    private final HmacSignatureVerifier signatureVerifier;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    public PaymentWebhookService(
            HmacSignatureVerifier signatureVerifier,
            PaymentWebhookEventRepository webhookEventRepository,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            OrderService orderService,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper
    ) {
        this.signatureVerifier = signatureVerifier;
        this.webhookEventRepository = webhookEventRepository;
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PaymentWebhookDtos.WebhookResponse processWebhook(String signatureHeader, String rawBody) {
        long signatureTimestamp = signatureVerifier.verifyAndExtractTimestamp(signatureHeader, rawBody);

        PaymentWebhookDtos.WebhookPayload payload = parsePayload(rawBody);
        validatePayload(payload);

        String eventId = payload.id().trim();
        if (webhookEventRepository.existsByEventId(eventId)) {
            throw ApiException.conflict(
                    ErrorCode.DUPLICATE_WEBHOOK_EVENT,
                    "Payment webhook event already processed: " + eventId
            );
        }

        UUID orderId = parseOrderId(payload.data().orderId());
        OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found for payment webhook: " + orderId));

        BigDecimal webhookAmount = payload.data().amount();
        if (webhookAmount == null || webhookAmount.compareTo(order.getTotal()) != 0) {
            throw ApiException.badRequest(
                    ErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount does not match order total"
            );
        }

        Instant now = Instant.now();
        PaymentEntity payment = paymentRepository.findByOrderId(order.getId())
                .orElseGet(() -> {
                    PaymentEntity p = new PaymentEntity();
                    p.setOrder(order);
                    p.setAmount(order.getTotal());
                    return p;
                });

        String eventType = payload.type().trim().toLowerCase();
        String processingStatus;

        if ("payment.succeeded".equals(eventType)) {
            if (order.getStatus() == OrderStatus.PLACED) {
                OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, true);
                order.setStatus(OrderStatus.ACCEPTED);
                order.setAcceptedAt(now);
                order.setPaymentStatus(PaymentStatus.SUCCEEDED);
                if (order.getDelayReason() == DelayCategory.PAYMENT_DELAY) {
                    order.setDelayReason(null);
                }
                orderRepository.save(order);
                orderService.recordHistory(order, OrderStatus.PLACED, OrderStatus.ACCEPTED,
                        null, "PAYMENT_WEBHOOK", "Payment verified via event " + eventId);
                eventPublisher.publishEvent(new OrderEvents.OrderStatusChangedEvent(order.getId(), OrderStatus.ACCEPTED, null));
            }
            payment.setStatus(PaymentStatus.SUCCEEDED);
            payment.setPaidAt(now);
            payment.setLastEventId(eventId);
            paymentRepository.save(payment);
            processingStatus = "PROCESSED_SUCCEEDED";
        } else if ("payment.failed".equals(eventType)) {
            if (order.getStatus() == OrderStatus.PLACED) {
                order.setPaymentStatus(PaymentStatus.FAILED);
                order.setDelayReason(DelayCategory.PAYMENT_DELAY);
                orderRepository.save(order);
            }
            payment.setStatus(PaymentStatus.FAILED);
            payment.setLastEventId(eventId);
            paymentRepository.save(payment);
            processingStatus = "PROCESSED_FAILED";
        } else {
            throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR, "Unsupported webhook event type: " + payload.type());
        }

        PaymentWebhookEventEntity eventEntity = new PaymentWebhookEventEntity();
        eventEntity.setEventId(eventId);
        eventEntity.setEventType(eventType);
        eventEntity.setOrderId(order.getId());
        eventEntity.setAmount(webhookAmount);
        eventEntity.setSignatureTimestamp(signatureTimestamp);
        eventEntity.setPayloadHash(JwtService.sha256Hex(rawBody));
        eventEntity.setProcessingStatus(processingStatus);
        eventEntity.setProcessedAt(now);
        webhookEventRepository.saveAndFlush(eventEntity);

        return new PaymentWebhookDtos.WebhookResponse(
                eventId,
                eventType,
                order.getId(),
                order.getStatus().name(),
                payment.getStatus().name(),
                now
        );
    }

    private PaymentWebhookDtos.WebhookPayload parsePayload(String rawBody) {
        try {
            return objectMapper.readValue(rawBody, PaymentWebhookDtos.WebhookPayload.class);
        } catch (JsonProcessingException ex) {
            throw ApiException.badRequest(ErrorCode.BAD_REQUEST, "Invalid webhook JSON body");
        }
    }

    private void validatePayload(PaymentWebhookDtos.WebhookPayload payload) {
        if (payload == null || !StringUtils.hasText(payload.id()) || !StringUtils.hasText(payload.type())
                || payload.data() == null || !StringUtils.hasText(payload.data().orderId())) {
            throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR, "Webhook payload missing required fields");
        }
    }

    private UUID parseOrderId(String rawOrderId) {
        try {
            return UUID.fromString(rawOrderId.trim());
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR, "Invalid order_id UUID format");
        }
    }
}
