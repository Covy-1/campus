package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.errand.ports.DelayMessagePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitMqDelayMessageAdapter implements DelayMessagePort {
    private static final Logger log = LoggerFactory.getLogger(RabbitMqDelayMessageAdapter.class);
    private final RabbitTemplate template;
    private final RabbitMqDelayRoutes routes;

    public RabbitMqDelayMessageAdapter(@Qualifier("rabbitMqDelayTemplate") RabbitTemplate template,
                                       RabbitMqDelayRoutes routes) {
        this.template = template;
        this.routes = routes;
    }

    @Override
    public void send(String topic, String msgKey, String payload, Instant deliverAt) {
        boolean fund = routes.fundEventTopic().equals(topic);
        var message = MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(msgKey);
        if (!fund) message.setHeader("x-opt-delivery-time", deliverAt.toEpochMilli());

        Message payloadMessage = message.build();
        var correlation = new CorrelationData();
        template.send("", fund ? routes.fundQueue() : routes.queueFor(topic), payloadMessage, correlation);
        try {
            var confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
            if (!confirm.isAck() || correlation.getReturned() != null) {
                throw new IllegalStateException("RabbitMQ did not accept and route delayed message " + msgKey);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for RabbitMQ confirmation of " + msgKey, exception);
        } catch (ExecutionException | TimeoutException exception) {
            throw new IllegalStateException("RabbitMQ confirmation failed for message " + msgKey, exception);
        }

        // 资金落库通知已由持久队列确认，在线推送走独立广播。
        if (fund) {
            try {
                template.send(routes.fundExchange(), "", payloadMessage);
            } catch (RuntimeException failure) {
                log.debug("RabbitMQ 资金实时广播失败 messageId={}", msgKey, failure);
            }
        }
    }
}
