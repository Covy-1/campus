package com.campus.worker;

import com.campus.application.usecase.AutoSettleErrandUseCase;
import com.campus.application.usecase.DelayTaskPolicy;
import com.campus.application.usecase.TimeoutTransferUseCase;
import com.campus.domain.errand.ports.CacheEvictDelayPort;
import com.campus.domain.errand.ports.DelayMessagePort;
import com.campus.domain.errand.ports.ErrandCachePort;
import com.campus.domain.notify.ports.NotificationRepository;
import com.campus.domain.notify.ports.RealtimeNotifier;
import com.campus.shared.EnvironmentSecrets;
import com.campus.shared.SnowflakeIdGenerator;
import com.campus.infrastructure.messaging.rabbit.RabbitMqCacheEvictAdapter;
import com.campus.infrastructure.messaging.rabbit.RabbitMqFundPushConsumer;
import com.campus.infrastructure.messaging.rabbit.RabbitMqDelayConfiguration;
import com.campus.infrastructure.messaging.rabbit.RabbitMqDelayMessageAdapter;
import com.campus.infrastructure.messaging.rabbit.RabbitMqDelayRoutes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "rabbitmq.integration", matches = "true")
class RabbitMqDelayIT {
    @Test
    void nativeDelayAndRetryReachTheExistingUseCases() throws InterruptedException {
        String prefix = "campus.rabbit-it." + UUID.randomUUID();
        var timeoutUseCase = mock(TimeoutTransferUseCase.class);
        var settleUseCase = mock(AutoSettleErrandUseCase.class);
        var cache = mock(ErrandCachePort.class);
        var notifications = mock(NotificationRepository.class);
        var live = mock(RealtimeNotifier.class);
        var timeoutSeen = new AtomicReference<Instant>();
        var settlementFirstAttempt = new AtomicReference<Instant>();
        var settlementRetried = new AtomicReference<Instant>();
        var timeoutHandled = new CountDownLatch(1);
        var settlementHandled = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        long timeoutId = 9007199254740993L;
        long settlementId = timeoutId + 1;

        when(timeoutUseCase.handleTimeout(timeoutId, 3)).thenAnswer(call -> {
            timeoutSeen.set(Instant.now());
            timeoutHandled.countDown();
            return TimeoutTransferUseCase.Outcome.SKIPPED;
        });
        when(settleUseCase.settleIfDue(settlementId)).thenAnswer(call -> {
            if (attempts.incrementAndGet() == 1) {
                settlementFirstAttempt.set(Instant.now());
                throw new IllegalArgumentException("simulated use case failure");
            }
            settlementRetried.set(Instant.now());
            settlementHandled.countDown();
            return AutoSettleErrandUseCase.Outcome.SKIPPED;
        });

        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("rabbit-delay-it", Map.of(
                    "spring.rabbitmq.host", System.getProperty("it.rabbitmq.host", "127.0.0.1"),
                    "spring.rabbitmq.port", System.getProperty("it.rabbitmq.port", "5672"),
                    "spring.rabbitmq.username", System.getProperty("it.rabbitmq.username", "guest"),
                    "spring.rabbitmq.password", EnvironmentSecrets.required("CAMPUS_RABBITMQ_TEST_PASSWORD"),
                    "spring.rabbitmq.publisher-confirm-type", "correlated",
                    "spring.rabbitmq.publisher-returns", "true",
                    "campus.mq.enabled", "true",
                    "campus.mq.rabbitmq.queue-prefix", prefix)));
            context.registerBean(TimeoutTransferUseCase.class, () -> timeoutUseCase);
            context.registerBean(AutoSettleErrandUseCase.class, () -> settleUseCase);
            context.registerBean(ErrandCachePort.class, () -> cache);
            context.registerBean(NotificationRepository.class, () -> notifications);
            context.registerBean(RealtimeNotifier.class, () -> live);
            context.registerBean(SnowflakeIdGenerator.class, () -> new SnowflakeIdGenerator(77));
            context.register(RabbitAutoConfiguration.class, RabbitMqDelayConfiguration.class,
                    RabbitMqDelayMessageAdapter.class, RabbitMqErrandDelayConsumer.class,
                    RabbitMqCacheEvictAdapter.class, RabbitMqFundNotificationConsumer.class, RabbitMqFundPushConsumer.class);
            context.refresh();

            var routes = context.getBean(RabbitMqDelayRoutes.class);
            var admin = context.getBean(RabbitAdmin.class);
            try {
                var adapter = context.getBean(DelayMessagePort.class);
                Instant deliversAt = Instant.now().plusSeconds(3);
                adapter.send(DelayTaskPolicy.TOPIC_CONFIRM_TIMEOUT, DelayTaskPolicy.timeoutKey(timeoutId, 3),
                        DelayTaskPolicy.payload(timeoutId, 3, 0), deliversAt);
                adapter.send(DelayTaskPolicy.TOPIC_AUTO_SETTLE, DelayTaskPolicy.autoSettleKey(settlementId),
                        DelayTaskPolicy.autoSettlePayload(settlementId), Instant.now().minusSeconds(1));

                assertTrue(timeoutHandled.await(15, TimeUnit.SECONDS), "native delay did not deliver the timeout");
                assertFalse(timeoutSeen.get().isBefore(deliversAt.minusMillis(50)), "timeout was delivered early");
                assertTrue(settlementHandled.await(15, TimeUnit.SECONDS), "failed settlement was not redelivered");
                assertEquals(2, attempts.get());
                assertTrue(Duration.between(settlementFirstAttempt.get(), settlementRetried.get()).toMillis() >= 750,
                        "redelivery must respect the quorum retry delay");
                verify(timeoutUseCase).handleTimeout(timeoutId, 3);

                context.getBean(CacheEvictDelayPort.class).scheduleEvict(timeoutId, Instant.now().plusMillis(250));
                verify(cache, timeout(5000)).evict(timeoutId);

                String fundKey = "settle:" + timeoutId;
                adapter.send(routes.fundEventTopic(), fundKey, """
                        {"bizNo":"%s","type":"SETTLED","errandId":%s,"publisherId":1001,
                         "runnerId":2001,"amountCents":950,"commissionCents":50}
                        """.formatted(fundKey, timeoutId), Instant.now());
                verify(notifications, timeout(5000)).insertIfAbsent(anyLong(), eq(fundKey + ":pub"),
                        eq(1001L), eq(timeoutId), eq("SETTLED"), anyString());
                verify(notifications, timeout(5000)).insertIfAbsent(anyLong(), eq(fundKey + ":runner"),
                        eq(2001L), eq(timeoutId), eq("SETTLED"), anyString());
                verify(live, timeout(5000)).notificationArrived(eq(1001L), eq(timeoutId), eq("SETTLED"), anyString());

                var rabbit = context.getBean("rabbitMqDelayTemplate", RabbitTemplate.class);
                adapter.send(routes.fundEventTopic(), "malformed", "{}", Instant.now());
                assertNotNull(rabbit.receive(routes.failedFundQueue(), 5000), "invalid funds event must reach the failed queue");

                var missing = new RabbitMqDelayRoutes(prefix + ".missing", DelayTaskPolicy.TOPIC_CONFIRM_TIMEOUT);
                var unroutable = new RabbitMqDelayMessageAdapter(context.getBean("rabbitMqDelayTemplate", RabbitTemplate.class), missing);
                assertThrows(IllegalStateException.class, () ->
                        unroutable.send(DelayTaskPolicy.TOPIC_CONFIRM_TIMEOUT, "missing", "{}", Instant.now()));
            } finally {
                context.getBean(RabbitListenerEndpointRegistry.class).stop();
                admin.deleteQueue(routes.confirmTimeoutQueue());
                admin.deleteQueue(routes.autoSettleQueue());
                admin.deleteQueue(routes.cacheEvictQueue());
                admin.deleteQueue(routes.fundQueue());
                admin.deleteQueue(routes.failedFundQueue());
                admin.deleteExchange(routes.fundExchange());
            }
        }
    }
}
