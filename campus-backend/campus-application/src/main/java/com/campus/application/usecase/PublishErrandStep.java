package com.campus.application.usecase;

import com.campus.domain.errand.model.Errand;
import com.campus.domain.errand.model.ErrandStatus;
import com.campus.domain.errand.ports.ErrandRepository;
import com.campus.domain.errand.ports.PublishRequestRepository;

import com.campus.domain.wallet.model.AccountType;
import com.campus.domain.wallet.model.EscrowOrder;
import com.campus.domain.wallet.model.LedgerEntry;
import com.campus.domain.wallet.model.WalletAccount;
import com.campus.domain.wallet.ports.WalletRepository;
import com.campus.shared.BizException;
import com.campus.shared.ErrorCode;
import com.campus.shared.Money;
import com.campus.shared.SnowflakeIdGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 发布任务用例：一个本地事务内完成资金托管与任务发布。
 *
 * 这是模块化单体最大的红利——托管扣款、复式记账、托管单、任务状态
 * 全在同一个数据库事务里，不需要任何分布式事务。
 * 拆微服务后这一段就必须改成 Seata TCC 或 Saga 补偿（见架构文档第 12 节）。
 *
 * 事务边界画在应用层而不是领域层：领域对象只负责业务规则，
 * 不知道"事务"这个技术概念的存在。
 */
@Service
public class PublishErrandStep {

    private static final long ESCROW_ACCOUNT_OWNER = -1L;

    private final ErrandRepository errandRepository;
    private final WalletRepository walletRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final PublishRequestRepository requests;

    record Outcome(PublishErrandUseCase.Result result, boolean replayed) {}

    public PublishErrandStep(ErrandRepository errandRepository,
                                WalletRepository walletRepository,
                             SnowflakeIdGenerator idGenerator,
                             PublishRequestRepository requests) {
        this.errandRepository = errandRepository;
        this.walletRepository = walletRepository;
        this.idGenerator = idGenerator;
        this.requests = requests;
    }

    /**
     * rollbackFor 必须显式写 Exception.class：
     * Spring 默认只对 RuntimeException 回滚，checked 异常不会触发回滚，
     * 这是 @Transactional 六种失效场景里最常见的一种。
     */
    @Transactional(rollbackFor = Exception.class)
    public Outcome publish(PublishErrandUseCase.Command cmd) {
        if (!isRequestId(cmd.requestId())) {
            throw new BizException(ErrorCode.INVALID_REQUEST, "发布请求必须带 X-Request-Id UUID");
        }
        long errandId = idGenerator.nextId();
        String hash = payloadHash(cmd);
        var request = requests.register(cmd.publisherId(), cmd.requestId(), hash, errandId);
        if (!request.payloadHash().equals(hash)) {
            throw new BizException(ErrorCode.REQUEST_CONFLICT, "发布请求标识已绑定其他参数");
        }
        if (request.errandId() != errandId) {
            return new Outcome(new PublishErrandUseCase.Result(request.errandId(), ErrandStatus.PUBLISHED, cmd.rewardCents()), true);
        }
        if (cmd.slotTotal() != 1) throw new IllegalArgumentException("当前任务仅支持一名跑腿");
        Money reward = Money.ofCents(cmd.rewardCents());

        WalletAccount publisherAccount = walletRepository
                .findByOwner(cmd.publisherId(), AccountType.USER)
                .orElseThrow(() -> new BizException(ErrorCode.ACCOUNT_NOT_FOUND, "publisher=" + cmd.publisherId()));
        WalletAccount escrowAccount = walletRepository
                .findByOwner(ESCROW_ACCOUNT_OWNER, AccountType.ESCROW)
                .orElseThrow(() -> new BizException(ErrorCode.ACCOUNT_NOT_FOUND, "escrow account missing"));

        var balances = walletRepository.lockBalances(publisherAccount.id(), escrowAccount.id());

        // 1. 冻结发单人余额：带条件 CAS，affectedRows=0 即余额不足或并发冲突
        int frozen = walletRepository.casDebit(publisherAccount.id(), reward);
        if (frozen == 0) {
            throw new BizException(ErrorCode.INSUFFICIENT_BALANCE,
                    "publisher=" + cmd.publisherId() + " required=" + reward);
        }

        if (walletRepository.casCredit(escrowAccount.id(), reward) != 1) {
            throw new BizException(ErrorCode.ACCOUNT_NOT_FOUND, "escrow account missing");
        }

        // 2. 复式记账：发单人账户借记，托管账户贷记，金额相等
        String bizNo = LedgerEntry.escrowBizNo(errandId);
        walletRepository.insertLedger(new LedgerEntry(
                idGenerator.nextId(), bizNo, publisherAccount.id(), cmd.publisherId(),
                LedgerEntry.Direction.DEBIT, reward,
                balances.get(publisherAccount.id()).minus(reward), LedgerEntry.RefType.ESCROW, errandId));
        walletRepository.insertLedger(new LedgerEntry(
                idGenerator.nextId(), bizNo, escrowAccount.id(), cmd.publisherId(),
                LedgerEntry.Direction.CREDIT, reward,
                balances.get(escrowAccount.id()).plus(reward), LedgerEntry.RefType.ESCROW, errandId));

        // 3. 托管单置 HELD
        walletRepository.insertEscrow(EscrowOrder.held(
                idGenerator.nextId(), cmd.campusId(), errandId, cmd.publisherId(), reward));

        // 4. 任务落库并发布。先 DRAFT 再 CAS 到 PUBLISHED，
        //    这样状态机的 DRAFT -> PUBLISHED 流转在数据库里也有真实痕迹
        Errand errand = Errand.draft(errandId, cmd.campusId(), cmd.publisherId(),
                cmd.type(), cmd.title(), reward, cmd.slotTotal());
        errandRepository.insert(errand);

        long versionBeforePublish = errand.version();
        errand.publish(versionBeforePublish);
        int published = errandRepository.casPublish(errandId, versionBeforePublish);
        if (published == 0) {
            throw new BizException(ErrorCode.STALE_VERSION, "publish failed, errandId=" + errandId);
        }
        errandRepository.appendStatusLog(errandId, ErrandStatus.DRAFT, ErrandStatus.PUBLISHED,
                0, cmd.publisherId());

        return new Outcome(new PublishErrandUseCase.Result(errandId, ErrandStatus.PUBLISHED, reward.cents()), false);
    }

    private static boolean isRequestId(String requestId) {
        if (requestId == null) return false;
        try {
            return UUID.fromString(requestId).toString().equals(requestId);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static String payloadHash(PublishErrandUseCase.Command cmd) {
        String payload = cmd.campusId() + "\n" + cmd.type() + "\n" + cmd.rewardCents()
                + "\n" + cmd.slotTotal() + "\n" + cmd.title();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
