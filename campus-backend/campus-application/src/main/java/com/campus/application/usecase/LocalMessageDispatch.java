package com.campus.application.usecase;

import com.campus.domain.errand.ports.DelayMessagePort;
import com.campus.domain.errand.ports.LocalMessageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 发布必须使用已提交的领取凭证，Broker I/O 在数据库事务外。 */
public final class LocalMessageDispatch {
    private static final Logger log = LoggerFactory.getLogger(LocalMessageDispatch.class);
    private static final int MAX_RETRY = 6;

    private LocalMessageDispatch() {
    }

    public static boolean send(LocalMessageRepository messages, DelayMessagePort publisher,
                               LocalMessageRepository.Claim claim) {
        try {
            publisher.send(claim.topic(), claim.msgKey(), claim.payload(), claim.deliverAt());
        } catch (RuntimeException failure) {
            messages.markRetry(claim, MAX_RETRY);
            log.warn("本地消息投递失败 msgKey={} attempt={}", claim.msgKey(), claim.retryCount() + 1, failure);
            return false;
        }
        return messages.markSent(claim);
    }
}
