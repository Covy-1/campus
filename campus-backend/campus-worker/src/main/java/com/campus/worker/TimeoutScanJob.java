package com.campus.worker;

import com.campus.application.usecase.TimeoutTransferUseCase;
import com.campus.domain.errand.model.Errand;
import com.campus.domain.errand.ports.ErrandRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** 扫描数据库中的到期确认任务，为 RabbitMQ 延迟消息提供补偿。 */
@Component
public class TimeoutScanJob {

    private static final Logger log = LoggerFactory.getLogger(TimeoutScanJob.class);
    private static final int BATCH_LIMIT = 200;

    private final ErrandRepository errandRepository;
    private final TimeoutTransferUseCase timeoutTransferUseCase;
    private final long graceSeconds;

    public TimeoutScanJob(ErrandRepository errandRepository,
                          TimeoutTransferUseCase timeoutTransferUseCase,
                          @Value("${campus.timeout.scan-grace-seconds:2}") long graceSeconds) {
        this.errandRepository = errandRepository;
        this.timeoutTransferUseCase = timeoutTransferUseCase;
        this.graceSeconds = graceSeconds;
    }

    @Scheduled(fixedDelayString = "${campus.timeout.scan-interval-ms:5000}")
    public void scan() {
        long timeout = timeoutTransferUseCase.confirmTimeoutSeconds() + graceSeconds;
        List<Errand> candidates = errandRepository.findConfirmTimeout(timeout, BATCH_LIMIT);
        if (candidates.isEmpty()) {
            return;
        }
        int transferred = 0;
        int reverted = 0;
        int skipped = 0;
        for (Errand errand : candidates) {
            try {
                switch (timeoutTransferUseCase.handleTimeout(errand.id(), errand.round())) {
                    case TRANSFERRED -> transferred++;
                    case REVERTED -> reverted++;
                    case SKIPPED -> skipped++;
                }
            } catch (RuntimeException e) {
                // 单条失败不能中断整批：下一轮扫描还会捞到它
                log.warn("兜底流转失败 errandId={}", errand.id(), e);
            }
        }
        log.info("兜底扫描完成 捞取={} 流转={} 回退={} 跳过={}",
                candidates.size(), transferred, reverted, skipped);
    }
}
