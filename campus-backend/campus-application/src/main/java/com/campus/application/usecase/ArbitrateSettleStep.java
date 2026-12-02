package com.campus.application.usecase;

import com.campus.domain.credit.model.CreditEvent;
import com.campus.domain.credit.model.CreditEventType;
import com.campus.domain.credit.ports.CreditRepository;
import com.campus.domain.errand.model.Errand;
import com.campus.domain.errand.model.ErrandStatus;
import com.campus.domain.errand.ports.ErrandRepository;
import com.campus.domain.wallet.model.*;
import com.campus.domain.wallet.ports.WalletRepository;
import com.campus.shared.Money;
import com.campus.shared.SnowflakeIdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * 仲裁裁给跑腿时的事务性资金步骤。
 *
 * 单独拆成一个 Bean 而不是写在 ArbitrateErrandUseCase 里，是为了避开
 * @Transactional 同类自调用失效——事务步骤由独立 Bean 执行，以经过 Spring 事务代理。
 */
@Component
public class ArbitrateSettleStep {

    private static final Logger log = LoggerFactory.getLogger(ArbitrateSettleStep.class);
    private static final long ESCROW_ACCOUNT_OWNER = -1L;
    private static final long COMMISSION_ACCOUNT_OWNER = -2L;

    private final ErrandRepository errandRepository;
    private final WalletRepository walletRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final CreditRepository creditRepository;
    private final double commissionRate;

    public ArbitrateSettleStep(ErrandRepository errandRepository,
                              WalletRepository walletRepository,
                              SnowflakeIdGenerator idGenerator,
                              CreditRepository creditRepository,
                              @Value("${campus.settle.commission-rate:0.05}") double commissionRate) {
        this.errandRepository = errandRepository;
        this.walletRepository = walletRepository;
        this.idGenerator = idGenerator;
        this.creditRepository = creditRepository;
        this.commissionRate = commissionRate;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean settleFromDispute(long errandId, Errand errand, EscrowOrder escrow,
                                     String bizNo, long operatorId) {
        // 闸门 1：托管单 HELD -> RELEASED
        if (walletRepository.casEscrowStatus(errand.campusId(), errandId,
                EscrowOrder.EscrowStatus.HELD, EscrowOrder.EscrowStatus.RELEASED) == 0) {
            log.info("仲裁结算幂等：escrow 已非 HELD errandId={}", errandId);
            return rollbackConflict();
        }
        // 闸门 2：任务 DISPUTED -> SETTLED
        if (errandRepository.casSettleFromDispute(errandId, errand.version()) == 0) {
            log.info("仲裁结算幂等：errand 已非 DISPUTED errandId={}", errandId);
            return rollbackConflict();
        }
        errandRepository.appendStatusLog(errandId, ErrandStatus.DISPUTED, ErrandStatus.SETTLED,
                errand.round(), operatorId);

        long total = escrow.amount().cents();
        long commissionCents = (long) Math.floor(total * commissionRate);
        Money runnerAmount = Money.ofCents(total - commissionCents);
        Money commissionAmount = Money.ofCents(commissionCents);

        WalletAccount escrowAccount = walletRepository
                .findByOwner(ESCROW_ACCOUNT_OWNER, AccountType.ESCROW).orElseThrow();
        WalletAccount runnerAccount = walletRepository
                .findByOwner(errand.grabberId(), AccountType.USER).orElseThrow();
        WalletAccount commissionAccount = walletRepository
                .findByOwner(COMMISSION_ACCOUNT_OWNER, AccountType.COMMISSION).orElseThrow();

        var balances = walletRepository.lockBalances(escrowAccount.id(), runnerAccount.id(), commissionAccount.id());

        if (walletRepository.casDebit(escrowAccount.id(), escrow.amount()) != 1) return rollbackConflict();
        if (walletRepository.casCredit(runnerAccount.id(), runnerAmount) != 1) return rollbackConflict();
        if (commissionCents > 0
                && walletRepository.casCredit(commissionAccount.id(), commissionAmount) != 1) return rollbackConflict();

        // 闸门 3：bizNo 唯一索引
        walletRepository.insertLedger(new LedgerEntry(
                idGenerator.nextId(), bizNo, escrowAccount.id(), errand.publisherId(),
                LedgerEntry.Direction.DEBIT, escrow.amount(),
                balances.get(escrowAccount.id()).minus(escrow.amount()),
                LedgerEntry.RefType.SETTLE, errandId));
        walletRepository.insertLedger(new LedgerEntry(
                idGenerator.nextId(), bizNo, runnerAccount.id(), errand.grabberId(),
                LedgerEntry.Direction.CREDIT, runnerAmount,
                balances.get(runnerAccount.id()).plus(runnerAmount),
                LedgerEntry.RefType.SETTLE, errandId));
        if (commissionCents > 0) {
            walletRepository.insertLedger(new LedgerEntry(
                    idGenerator.nextId(), bizNo, commissionAccount.id(), COMMISSION_ACCOUNT_OWNER,
                    LedgerEntry.Direction.CREDIT, commissionAmount,
                    balances.get(commissionAccount.id()).plus(commissionAmount),
                    LedgerEntry.RefType.SETTLE, errandId));
        }
        // 仲裁支持跑腿：跑腿无过错，按正常结算计分（同事务）
        creditRepository.applyEvent(new CreditEvent(
                idGenerator.nextId(), CreditEvent.settleBizNo(errandId), errand.grabberId(),
                CreditEventType.SETTLE, CreditEventType.SETTLE.delta(), "ERRAND", errandId,
                java.time.Instant.now()));
        return true;
    }

    private boolean rollbackConflict() {
        // 方法由独立 Step 的 Spring 代理调用；正常返回冲突也必须撤销整笔事务。
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return false;
    }
}
