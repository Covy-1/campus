package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.notify.ports.RealtimeNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
@ConditionalOnProperty(name = "campus.ws.enabled", havingValue = "true", matchIfMissing = true)
public class RabbitMqFundPushConsumer {
    private static final Logger log = LoggerFactory.getLogger(RabbitMqFundPushConsumer.class);
    private final RealtimeNotifier notifier;

    public RabbitMqFundPushConsumer(RealtimeNotifier notifier) {
        this.notifier = notifier;
    }

    @RabbitListener(queues = "#{rabbitMqFundPushQueue.name}")
    public void push(Message message) {
        try {
            var event = FundEventJson.decode(message.getBody());
            String text = FundEventJson.publisherText(event);
            notifier.notificationArrived(event.publisherId(), event.errandId(), event.type(), text);
            if (event.runnerId() > 0) {
                String runnerText = "SETTLED".equals(event.type()) ? FundEventJson.runnerSettlementText(event) : text;
                notifier.notificationArrived(event.runnerId(), event.errandId(), event.type(), runnerText);
            }
        } catch (RuntimeException failure) {
            log.debug("RabbitMQ 资金实时推送失败 messageId={}", message.getMessageProperties().getMessageId(), failure);
        }
    }
}
