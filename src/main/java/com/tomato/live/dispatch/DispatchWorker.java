package com.tomato.live.dispatch;

import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchService dispatchService;

    public DispatchWorker(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @RabbitListener(queues = RabbitDispatchConfig.DISPATCH_QUEUE)
    public void onDispatchRequested(
            DispatchDtos.DispatchMessage payload,
            Message message,
            Channel channel
    ) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        try {
            dispatchService.dispatchOrder(payload.orderId(), payload.attemptNumber());
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("Dispatch processing failed for order {} (attempt {}): {}",
                    payload.orderId(), payload.attemptNumber(), ex.getMessage(), ex);
            channel.basicNack(deliveryTag, false, false);
        }
    }

    @RabbitListener(queues = RabbitDispatchConfig.OFFER_EXPIRED_QUEUE)
    public void onOfferExpired(
            DispatchDtos.OfferExpiryMessage payload,
            Message message,
            Channel channel
    ) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        try {
            dispatchService.handleOfferExpiry(payload.offerId());
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("Offer expiry processing failed for offer {}: {}", payload.offerId(), ex.getMessage(), ex);
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
