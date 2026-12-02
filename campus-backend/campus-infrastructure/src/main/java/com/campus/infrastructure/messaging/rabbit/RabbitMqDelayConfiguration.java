package com.campus.infrastructure.messaging.rabbit;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateConfigurer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitMqDelayConfiguration {
    @Bean
    RabbitMqDelayRoutes rabbitMqDelayRoutes(
            @Value("${campus.mq.rabbitmq.queue-prefix:${CAMPUS_RABBITMQ_QUEUE_PREFIX:campus.delay}}") String queuePrefix,
            @Value("${campus.mq.topic.confirm-timeout:errand-confirm-timeout}") String confirmTimeoutTopic,
            @Value("${campus.mq.topic.fund-event:errand-fund-event}") String fundEventTopic) {
        return new RabbitMqDelayRoutes(queuePrefix, confirmTimeoutTopic, fundEventTopic);
    }

    @Bean
    Declarables rabbitMqDelayQueues(RabbitMqDelayRoutes routes) {
        var exchange = new FanoutExchange(routes.fundExchange());
        var fund = retryQueue(routes.fundQueue())
                .deadLetterExchange("").deadLetterRoutingKey(routes.failedFundQueue())
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .withArgument("x-overflow", "reject-publish")
                .build();
        return new Declarables(delayQueue(routes.confirmTimeoutQueue()), delayQueue(routes.autoSettleQueue()),
                delayQueue(routes.cacheEvictQueue()), exchange, fund,
                QueueBuilder.durable(routes.failedFundQueue()).quorum().build());
    }

    @Bean
    @ConditionalOnProperty(name = "campus.ws.enabled", havingValue = "true", matchIfMissing = true)
    Queue rabbitMqFundPushQueue() {
        return QueueBuilder.nonDurable("campus-fund-push." + UUID.randomUUID())
                .exclusive().autoDelete().build();
    }

    @Bean
    @ConditionalOnProperty(name = "campus.ws.enabled", havingValue = "true", matchIfMissing = true)
    Binding rabbitMqFundPushBinding(@Qualifier("rabbitMqFundPushQueue") Queue queue, RabbitMqDelayRoutes routes) {
        return BindingBuilder.bind(queue).to(new FanoutExchange(routes.fundExchange()));
    }

    private static Queue delayQueue(String name) {
        return retryQueue(name).build();
    }

    private static QueueBuilder retryQueue(String name) {
        return QueueBuilder.durable(name).quorum()
                .deliveryLimit(6)
                .withArgument("x-delayed-retry-type", "failed")
                .withArgument("x-delayed-retry-min", 1000)
                .withArgument("x-delayed-retry-max", 30000);
    }

    @Bean
    RabbitTemplate rabbitMqDelayTemplate(RabbitTemplateConfigurer configurer, ConnectionFactory connectionFactory) {
        if (!connectionFactory.isPublisherConfirms() || !connectionFactory.isPublisherReturns()) {
            throw new IllegalStateException("RabbitMQ delay publishing requires correlated confirms and publisher returns");
        }
        RabbitTemplate template = new RabbitTemplate();
        configurer.configure(template, connectionFactory);
        template.setMandatory(true);
        return template;
    }
}
