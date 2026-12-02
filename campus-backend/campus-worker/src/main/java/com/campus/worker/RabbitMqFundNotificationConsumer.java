package com.campus.worker;

import com.campus.domain.notify.ports.NotificationRepository;
import com.campus.domain.wallet.ports.FundEventPort.FundEvent;
import com.campus.infrastructure.messaging.rabbit.FundEventJson;
import com.campus.shared.SnowflakeIdGenerator;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitMqFundNotificationConsumer {
    private static final Logger log = LoggerFactory.getLogger(RabbitMqFundNotificationConsumer.class);
    private final NotificationRepository notifications;
    private final SnowflakeIdGenerator ids;

    public RabbitMqFundNotificationConsumer(NotificationRepository notifications, SnowflakeIdGenerator ids) {
        this.notifications = notifications;
        this.ids = ids;
    }

    @RabbitListener(queues = "#{rabbitMqDelayRoutes.fundQueue()}", ackMode = "MANUAL")
    public void consume(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        FundEvent event;
        try {
            event = FundEventJson.decode(message.getBody());
        } catch (IllegalArgumentException invalid) {
            log.warn("RabbitMQ 资金事件格式无效，移入失败队列 messageId={}", message.getMessageProperties().getMessageId());
            channel.basicReject(tag, false);
            return;
        }

        try {
            notifications.insertIfAbsent(ids.nextId(), event.bizNo() + ":pub",
                    event.publisherId(), event.errandId(), event.type(), FundEventJson.publisherText(event));
            if (event.runnerId() > 0 && ("SETTLED".equals(event.type()) || "ARBITRATED".equals(event.type()))) {
                notifications.insertIfAbsent(ids.nextId(), event.bizNo() + ":runner",
                        event.runnerId(), event.errandId(), event.type(), FundEventJson.runnerSettlementText(event));
            }
        } catch (RuntimeException failure) {
            log.warn("RabbitMQ 资金站内消息落库失败，等待重试 bizNo={}", event.bizNo(), failure);
            channel.basicReject(tag, true);
            return;
        }
        channel.basicAck(tag, false);
    }
}
