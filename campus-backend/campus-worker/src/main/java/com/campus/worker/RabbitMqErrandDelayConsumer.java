package com.campus.worker;

import com.campus.application.usecase.AutoSettleErrandUseCase;
import com.campus.application.usecase.TimeoutTransferUseCase;
import com.campus.domain.errand.ports.ErrandCachePort;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitMqErrandDelayConsumer {
    private static final Logger log = LoggerFactory.getLogger(RabbitMqErrandDelayConsumer.class);

    private final TimeoutTransferUseCase timeoutUseCase;
    private final AutoSettleErrandUseCase autoSettleUseCase;
    private final ErrandCachePort cache;

    public RabbitMqErrandDelayConsumer(TimeoutTransferUseCase timeoutUseCase, AutoSettleErrandUseCase autoSettleUseCase,
                                       ErrandCachePort cache) {
        this.timeoutUseCase = timeoutUseCase;
        this.autoSettleUseCase = autoSettleUseCase;
        this.cache = cache;
    }

    @RabbitListener(queues = "#{rabbitMqDelayRoutes.confirmTimeoutQueue()}", ackMode = "MANUAL")
    public void onConfirmTimeout(Message message, Channel channel) throws IOException {
        consume(message, channel, body -> {
            long errandId = readErrandId(body);
            long round = ErrandDelayPayload.extractLong(body, "round");
            if (round < 0 || round > Integer.MAX_VALUE) {
                throw new ErrandDelayPayload.InvalidPayloadException("Invalid confirm timeout round");
            }
            var outcome = timeoutUseCase.handleTimeout(errandId, (int) round);
            log.info("RabbitMQ 确认超时 errandId={} round={} outcome={}", errandId, round, outcome);
        });
    }

    @RabbitListener(queues = "#{rabbitMqDelayRoutes.autoSettleQueue()}", ackMode = "MANUAL")
    public void onAutoSettle(Message message, Channel channel) throws IOException {
        consume(message, channel, body -> {
            long errandId = readErrandId(body);
            var result = autoSettleUseCase.settleIfDue(errandId);
            log.info("RabbitMQ 自动结算 errandId={} result={}", errandId, result);
        });
    }

    @RabbitListener(queues = "#{rabbitMqDelayRoutes.cacheEvictQueue()}", ackMode = "MANUAL")
    public void onCacheEvict(Message message, Channel channel) throws IOException {
        consume(message, channel, body -> cache.evict(readErrandId(body)));
    }

    private static long readErrandId(String body) {
        long errandId = ErrandDelayPayload.extractLong(body, "errandId");
        if (errandId <= 0) {
            throw new ErrandDelayPayload.InvalidPayloadException("Invalid delayed errand id");
        }
        return errandId;
    }

    private static void consume(Message message, Channel channel, Consumer<String> handler) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        String messageId = message.getMessageProperties().getMessageId();
        try {
            handler.accept(new String(message.getBody(), StandardCharsets.UTF_8));
        } catch (ErrandDelayPayload.InvalidPayloadException invalid) {
            log.warn("丢弃格式非法的 RabbitMQ 延迟消息 messageId={}", messageId, invalid);
        } catch (RuntimeException failure) {
            log.warn("RabbitMQ 延迟消息执行失败，交由队列重试 messageId={}", messageId, failure);
            channel.basicReject(tag, true);
            return;
        }
        channel.basicAck(tag, false);
    }
}
