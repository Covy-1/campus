package com.campus.application.usecase;

import com.campus.domain.credit.ports.CreditRepository;
import org.springframework.stereotype.Service;

/**
 * 信用分快照校准。
 *
 * 业务事务增量更新 credit_score；Worker 每日触发此用例，
 * 按信用事件 30 天窗口重算快照，移除窗口外事件的历史贡献。
 */
@Service
public class CreditCalibrationUseCase {

    private final CreditRepository creditRepository;

    public CreditCalibrationUseCase(CreditRepository creditRepository) {
        this.creditRepository = creditRepository;
    }

    public int calibrate(int windowDays, int limit) {
        return creditRepository.calibrateScores(Math.max(windowDays, 1), Math.max(limit, 1));
    }
}
