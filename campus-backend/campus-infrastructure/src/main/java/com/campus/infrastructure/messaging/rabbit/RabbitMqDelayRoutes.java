package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.errand.ports.CacheEvictDelayPort;

import java.util.Set;

public record RabbitMqDelayRoutes(String queuePrefix, String confirmTimeoutTopic, String fundEventTopic) {
    private static final String AUTO_SETTLE_TOPIC = "errand-auto-settle";

    public RabbitMqDelayRoutes(String queuePrefix, String confirmTimeoutTopic) {
        this(queuePrefix, confirmTimeoutTopic, "errand-fund-event");
    }

    public RabbitMqDelayRoutes {
        if (queuePrefix.isBlank() || confirmTimeoutTopic.isBlank() || fundEventTopic.isBlank()) {
            throw new IllegalArgumentException("RabbitMQ routes require a queue prefix and named topics");
        }
        Set.of(confirmTimeoutTopic, fundEventTopic, AUTO_SETTLE_TOPIC, CacheEvictDelayPort.TOPIC_CACHE_EVICT);
    }

    public String confirmTimeoutQueue() {
        return queuePrefix + ".confirm-timeout";
    }

    public String autoSettleQueue() {
        return queuePrefix + ".auto-settle";
    }

    public String cacheEvictQueue() {
        return queuePrefix + ".cache-evict";
    }

    public String fundExchange() {
        return queuePrefix + ".fund";
    }

    public String fundQueue() {
        return queuePrefix + ".fund-notifications";
    }

    public String failedFundQueue() {
        return queuePrefix + ".fund-failed";
    }

    String queueFor(String topic) {
        if (confirmTimeoutTopic.equals(topic)) return confirmTimeoutQueue();
        if (AUTO_SETTLE_TOPIC.equals(topic)) return autoSettleQueue();
        if (CacheEvictDelayPort.TOPIC_CACHE_EVICT.equals(topic)) return cacheEvictQueue();
        throw new IllegalArgumentException("Unknown RabbitMQ topic: " + topic);
    }
}
