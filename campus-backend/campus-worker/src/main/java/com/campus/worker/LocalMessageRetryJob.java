package com.campus.worker;

import com.campus.application.usecase.LocalMessageDispatch;
import com.campus.domain.errand.ports.DelayMessagePort;
import com.campus.domain.errand.ports.LocalMessageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 本地消息表重发 job。
 *
 * 本地消息表方案的完整性就靠这个 job：业务事务里登记了 PENDING 消息，
 * 但发送那一刻可能失败（MQ 不可用、网络抖动、应用崩溃）。
 * 有了它，"业务成功但消息丢了"这种黑洞就不存在了——
 * 消息状态是数据库里可查询的事实，不是靠祈祷。
 */
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class LocalMessageRetryJob {

    private static final Logger log = LoggerFactory.getLogger(LocalMessageRetryJob.class);
    private static final int BATCH_LIMIT = 100;

    private final LocalMessageRepository localMessageRepository;
    private final DelayMessagePort delayMessagePort;

    public LocalMessageRetryJob(LocalMessageRepository localMessageRepository,
                                DelayMessagePort delayMessagePort) {
        this.localMessageRepository = localMessageRepository;
        this.delayMessagePort = delayMessagePort;
    }

    @Scheduled(fixedDelayString = "${campus.message.retry-interval-ms:10000}")
    public void retry() {
        int claimed = 0;
        int sent = 0;
        for (; claimed < BATCH_LIMIT; claimed++) {
            var next = localMessageRepository.claimNext();
            if (next.isEmpty()) break;
            if (!LocalMessageDispatch.send(localMessageRepository, delayMessagePort, next.get())) {
                claimed++;
                break;
            }
            sent++;
        }
        if (claimed > 0) log.info("消息重发完成 领取={} 成功={}", claimed, sent);
    }
}
