package com.tomato.live.dispatch;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitDispatchConfig {

    public static final String DISPATCH_EXCHANGE = "tomato.dispatch.exchange";
    public static final String DISPATCH_DLX = "tomato.dispatch.dlx";

    public static final String DISPATCH_QUEUE = "tomato.dispatch.queue";
    public static final String DISPATCH_ROUTING_KEY = "dispatch.requested";

    public static final String DISPATCH_RETRY_QUEUE = "tomato.dispatch.retry.queue";
    public static final String DISPATCH_RETRY_ROUTING_KEY = "dispatch.retry";

    public static final String OFFER_EXPIRY_DELAY_QUEUE = "tomato.offer.expiry.delay.queue";
    public static final String OFFER_EXPIRY_DELAY_ROUTING_KEY = "offer.expiry.delay";

    public static final String OFFER_EXPIRED_QUEUE = "tomato.offer.expired.queue";
    public static final String OFFER_EXPIRED_ROUTING_KEY = "offer.expired";

    public static final String DISPATCH_DLQ = "tomato.dispatch.dlq";
    public static final String DISPATCH_DLQ_ROUTING_KEY = "dispatch.dead";

    @Bean
    public DirectExchange dispatchExchange() {
        return new DirectExchange(DISPATCH_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange dispatchDlx() {
        return new DirectExchange(DISPATCH_DLX, true, false);
    }

    @Bean
    public Queue dispatchQueue() {
        return QueueBuilder.durable(DISPATCH_QUEUE)
                .deadLetterExchange(DISPATCH_DLX)
                .deadLetterRoutingKey(DISPATCH_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue dispatchRetryQueue() {
        return QueueBuilder.durable(DISPATCH_RETRY_QUEUE)
                .deadLetterExchange(DISPATCH_EXCHANGE)
                .deadLetterRoutingKey(DISPATCH_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue offerExpiryDelayQueue() {
        return QueueBuilder.durable(OFFER_EXPIRY_DELAY_QUEUE)
                .deadLetterExchange(DISPATCH_EXCHANGE)
                .deadLetterRoutingKey(OFFER_EXPIRED_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue offerExpiredQueue() {
        return QueueBuilder.durable(OFFER_EXPIRED_QUEUE)
                .deadLetterExchange(DISPATCH_DLX)
                .deadLetterRoutingKey(DISPATCH_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue dispatchDlq() {
        return QueueBuilder.durable(DISPATCH_DLQ).build();
    }

    @Bean
    public Binding dispatchBinding() {
        return BindingBuilder.bind(dispatchQueue()).to(dispatchExchange()).with(DISPATCH_ROUTING_KEY);
    }

    @Bean
    public Binding dispatchRetryBinding() {
        return BindingBuilder.bind(dispatchRetryQueue()).to(dispatchExchange()).with(DISPATCH_RETRY_ROUTING_KEY);
    }

    @Bean
    public Binding offerExpiryDelayBinding() {
        return BindingBuilder.bind(offerExpiryDelayQueue()).to(dispatchExchange()).with(OFFER_EXPIRY_DELAY_ROUTING_KEY);
    }

    @Bean
    public Binding offerExpiredBinding() {
        return BindingBuilder.bind(offerExpiredQueue()).to(dispatchExchange()).with(OFFER_EXPIRED_ROUTING_KEY);
    }

    @Bean
    public Binding dispatchDlqBinding() {
        return BindingBuilder.bind(dispatchDlq()).to(dispatchDlx()).with(DISPATCH_DLQ_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jacksonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);
        template.setMandatory(true);
        return template;
    }
}
