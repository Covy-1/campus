package com.campus.domain.errand.ports;

import java.time.Instant;

/** 提交指定投递时间的任务消息。业务层通过此端口访问消息服务。 */
public interface DelayMessagePort {

    /**
     * 投递一条定时消息。
     *
     * @param msgKey    幂等键，如 timeout:{errandId}:{round}，Broker 侧也用它去重
     * @param payload   消息体（JSON）
     * @param deliverAt 期望投递时间
     */
    void send(String topic, String msgKey, String payload, Instant deliverAt);
}
