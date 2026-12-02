package com.campus.infrastructure.config;

import com.campus.domain.errand.ports.DelayMessagePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** 消息投递关闭时保留数据库待发记录，由 Worker 扫描处理到期任务。 */
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "false", matchIfMissing = true)
public class NoopDelayMessageAdapter implements DelayMessagePort {

    private static final Logger log = LoggerFactory.getLogger(NoopDelayMessageAdapter.class);

    @Override
    public void send(String topic, String msgKey, String payload, Instant deliverAt) {
        log.debug("[noop-mq] 未启用 MQ，消息仅登记在 local_message，由兜底扫描处理 msgKey={} deliverAt={}",
                msgKey, deliverAt);
    }
}
