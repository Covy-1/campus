package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.errand.ports.CacheEvictDelayPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitMqCacheEvictAdapter implements CacheEvictDelayPort {
    private final RabbitMqDelayMessageAdapter publisher;

    public RabbitMqCacheEvictAdapter(RabbitMqDelayMessageAdapter publisher) {
        this.publisher = publisher;
    }

    @Override
    public void scheduleEvict(long errandId, Instant deliverAt) {
        String payload = "{\"errandId\":" + errandId + "}";
        publisher.send(TOPIC_CACHE_EVICT, "evict:" + errandId, payload, deliverAt);
    }
}
