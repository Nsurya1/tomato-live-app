package com.tomato.live.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.OrderEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class DispatchOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(DispatchOutboxPublisher.class);

    private final OutboxEventRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;
    private final long offerTimeoutMs;
    private final long retryDelayMs;

    public DispatchOutboxPublisher(
            OutboxEventRepository outboxRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            AppProperties appProperties
    ) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.offerTimeoutMs = appProperties.dispatch().offerTimeoutSeconds() * 1000L;
        this.retryDelayMs = appProperties.dispatch().retryDelaySeconds() * 1000L;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderReady(OrderEvents.OrderReadyEvent event) {
        publishOutboxById(event.outboxEventId());
    }

    @Scheduled(fixedDelayString = "${app.dispatch.outbox-poll-interval-ms:2000}")
    public void pollPendingOutboxEvents() {
        List<OutboxEventEntity> pending = outboxRepository.findTop50ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);
        for (OutboxEventEntity event : pending) {
            publishSingle(event);
        }
    }

    public void enqueueDispatch(UUID orderId, int attemptNumber) {
        DispatchDtos.DispatchMessage msg = new DispatchDtos.DispatchMessage(
                orderId, attemptNumber, Instant.now().toEpochMilli()
        );
        rabbitTemplate.convertAndSend(
                RabbitDispatchConfig.DISPATCH_EXCHANGE,
                RabbitDispatchConfig.DISPATCH_ROUTING_KEY,
                msg
        );
    }

    public void enqueueDelayedRetry(UUID orderId, int nextAttemptNumber) {
        DispatchDtos.DispatchMessage msg = new DispatchDtos.DispatchMessage(
                orderId, nextAttemptNumber, Instant.now().toEpochMilli()
        );
        MessagePostProcessor ttlProcessor = m -> {
            m.getMessageProperties().setExpiration(Long.toString(retryDelayMs));
            return m;
        };
        rabbitTemplate.convertAndSend(
                RabbitDispatchConfig.DISPATCH_EXCHANGE,
                RabbitDispatchConfig.DISPATCH_RETRY_ROUTING_KEY,
                msg,
                ttlProcessor
        );
    }

    public void enqueueOfferExpiryCheck(UUID offerId, UUID orderId, int attemptNumber) {
        DispatchDtos.OfferExpiryMessage msg = new DispatchDtos.OfferExpiryMessage(offerId, orderId, attemptNumber);
        MessagePostProcessor ttlProcessor = m -> {
            m.getMessageProperties().setExpiration(Long.toString(offerTimeoutMs));
            return m;
        };
        rabbitTemplate.convertAndSend(
                RabbitDispatchConfig.DISPATCH_EXCHANGE,
                RabbitDispatchConfig.OFFER_EXPIRY_DELAY_ROUTING_KEY,
                msg,
                ttlProcessor
        );
    }

    protected void publishOutboxById(UUID outboxId) {
        requiresNewTx.executeWithoutResult(status ->
                outboxRepository.findById(outboxId)
                        .filter(e -> e.getStatus() == OutboxStatus.PENDING)
                        .ifPresent(this::publishSingle)
        );
    }

    private void publishSingle(OutboxEventEntity event) {
        try {
            if ("ORDER_READY".equals(event.getEventType())) {
                var node = objectMapper.readTree(event.getPayload());
                UUID orderId = UUID.fromString(node.get("orderId").asText());
                int attempt = node.has("attemptNumber") ? node.get("attemptNumber").asInt() : 1;
                enqueueDispatch(orderId, attempt);
            }
            event.setStatus(OutboxStatus.PUBLISHED);
            event.setPublishedAt(Instant.now());
            outboxRepository.save(event);
        } catch (Exception ex) {
            event.setRetryCount(event.getRetryCount() + 1);
            if (event.getRetryCount() >= 10) {
                event.setStatus(OutboxStatus.FAILED);
            }
            outboxRepository.save(event);
            log.warn("Failed to publish outbox event {} (attempt {}): {}",
                    event.getId(), event.getRetryCount(), ex.getMessage());
        }
    }
}
