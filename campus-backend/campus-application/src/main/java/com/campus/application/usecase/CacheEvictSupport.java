package com.campus.application.usecase;

import com.campus.domain.errand.ports.CacheEvictDelayPort;
import com.campus.domain.errand.ports.ErrandCachePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 在事务提交后失效缓存，避免并发读在提交前把旧值重新写入。
 * 延迟删除覆盖慢读回填的窗口；TTL 和一致性检查为失效失败提供兜底。
 */
@Component
public class CacheEvictSupport {

    private static final Logger log = LoggerFactory.getLogger(CacheEvictSupport.class);

    private final ErrandCachePort cache;
    private final CacheEvictDelayPort delayPort;
    private final long doubleDeleteMillis;
    private final boolean doubleDeleteEnabled;

    private final AtomicLong evictFailureCount = new AtomicLong();

    public CacheEvictSupport(ErrandCachePort cache,
                             CacheEvictDelayPort delayPort,
                             @Value("${campus.cache.double-delete-ms:500}") long doubleDeleteMillis,
                             @Value("${campus.cache.double-delete-enabled:true}") boolean doubleDeleteEnabled) {
        this.cache = cache;
        this.delayPort = delayPort;
        this.doubleDeleteMillis = doubleDeleteMillis;
        this.doubleDeleteEnabled = doubleDeleteEnabled;
    }

    /** 在当前事务提交后失效缓存。 */
    public void evictAfterCommit(long errandId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            // 没有事务上下文（比如从消费者直接调用）：立即删
            doEvict(errandId);
            scheduleDoubleDelete(errandId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                doEvict(errandId);
                scheduleDoubleDelete(errandId);
            }
        });
    }

    private void doEvict(long errandId) {
        try {
            cache.evict(errandId);
        } catch (RuntimeException e) {
            // 失败不抛：资金/状态已经提交，不能因为删缓存失败而让接口报错。
            // 但必须计数 + 告警，否则就是静默不一致
            evictFailureCount.incrementAndGet();
            log.error("缓存失效失败 errandId={}，累计失败 {} 次", errandId, evictFailureCount.get(), e);
        }
    }

    private void scheduleDoubleDelete(long errandId) {
        if (!doubleDeleteEnabled) {
            return;
        }
        try {
            delayPort.scheduleEvict(errandId, Instant.now().plusMillis(doubleDeleteMillis));
        } catch (RuntimeException e) {
            log.warn("延迟双删登记失败 errandId={}，靠 TTL 与校验 job 兜底", errandId, e);
        }
    }

    public long evictFailureCount() {
        return evictFailureCount.get();
    }
}
