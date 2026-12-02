package com.campus.it;

import com.campus.application.usecase.GrabErrandUseCase;
import com.campus.application.usecase.PublishErrandUseCase;
import com.campus.domain.errand.model.ErrandType;
import com.campus.domain.errand.ports.CacheEvictDelayPort;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** 验证抢单提交后登记延迟缓存失效。 */
@SpringBootTest(properties = {"campus.mq.enabled=false"})
class CacheEvictionSchedulingIT {

    /** 记录型投递端口：替换 Noop 适配器，用来断言双删的接线 */
    @TestConfiguration
    static class RecordingConfig {
        @Bean
        @Primary
        RecordingCacheEvictDelayPort recordingCacheEvictDelayPort() {
            return new RecordingCacheEvictDelayPort();
        }
    }

    static class RecordingCacheEvictDelayPort implements CacheEvictDelayPort {
        final List<Record> records = new CopyOnWriteArrayList<>();
        record Record(long errandId, Instant deliverAt, Instant scheduledAt) {}

        @Override
        public void scheduleEvict(long errandId, Instant deliverAt) {
            records.add(new Record(errandId, deliverAt, Instant.now()));
        }
    }

    @Autowired PublishErrandUseCase publishUseCase;
    @Autowired GrabErrandUseCase grabUseCase;
    @Autowired RecordingCacheEvictDelayPort delayPort;
    @Autowired JdbcTemplate jdbc;

    @BeforeAll
    static void requireMiddleware() {
        Assumptions.assumeTrue(MiddlewareAvailable.check(), "中间件未启动，跳过");
    }

    @BeforeEach
    void reset() {
        jdbc.update("UPDATE wallet_account SET available = 100000, frozen = 0 WHERE owner_id = 1001 AND owner_type = 'USER'");
        jdbc.update("UPDATE wallet_account SET available = 5000, frozen = 0 WHERE owner_id = 2001 AND owner_type = 'USER'");
        delayPort.records.clear();
    }

    @Test
    @DisplayName("抢单后登记一次延迟约 500ms 的缓存失效")
    void grab_schedules_one_delayed_eviction() {
        var pub = publishUseCase.publish(new PublishErrandUseCase.Command(
                1L, 1001L, ErrandType.DELIVERY,
                "延迟缓存失效_" + UUID.randomUUID().toString().substring(0, 6), 1000L, 1));
        long id = pub.errandId();

        grabUseCase.grab(new GrabErrandUseCase.Command(id, 2001L, UUID.randomUUID().toString(), 0));

        var records = delayPort.records;
        assertEquals(1, records.size(), "抢单成功后应恰好登记一次延迟双删");
        var r = records.get(0);
        assertEquals(id, r.errandId());
        long delayMs = Duration.between(r.scheduledAt(), r.deliverAt()).toMillis();
        assertTrue(delayMs >= 400 && delayMs <= 700,
                "第二次删除应延迟约 500ms，实际 " + delayMs + "ms");
    }
}
