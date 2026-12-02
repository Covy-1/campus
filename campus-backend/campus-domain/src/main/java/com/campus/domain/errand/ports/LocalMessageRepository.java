package com.campus.domain.errand.ports;

import java.time.Instant;
import java.util.Optional;

/** 在同一数据库事务中登记待发消息，并维护发布状态、重试和认领租约。 */
public interface LocalMessageRepository {

    /**
     * 在业务事务内登记待发消息。
     * msg_key 唯一索引保证同一轮只登记一次——幂等三件套的第三件。
     *
     * @return true 登记成功，false 该 msgKey 已存在（重复请求）
     */
    boolean enqueue(long id, String msgKey, String topic, String payload, Instant deliverAt);

    default boolean enqueueForCampus(long id, long campusId, String msgKey, String topic, String payload, Instant deliverAt) {
        return enqueue(id, msgKey, topic, payload, deliverAt);
    }

    /** 每次只领取一条消息，租约到期后允许另一发送者接管。 */
    Optional<Claim> claimNext();

    Optional<Claim> claimByKey(String msgKey);

    boolean markSent(Claim claim);

    boolean markRetry(Claim claim, int maxRetry);

    record Claim(long id, String msgKey, String topic, String payload,
                 Instant deliverAt, int retryCount, String token) {}
}
