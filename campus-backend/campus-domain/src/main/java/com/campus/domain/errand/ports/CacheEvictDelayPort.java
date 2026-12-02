package com.campus.domain.errand.ports;

import java.time.Instant;

/**
 * 延迟缓存失效的投递契约，由业务用例和消息适配器共享。
 * 延迟失效用于清理事务提交后被并发读取回填的旧快照。
 */
public interface CacheEvictDelayPort {

    /** 延迟双删的 topic（DELAY 类型） */
    String TOPIC_CACHE_EVICT = "errand-cache-evict";

    void scheduleEvict(long errandId, Instant deliverAt);
}
