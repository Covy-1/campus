package com.campus.domain.wallet.model;

import com.campus.shared.BizException;
import com.campus.shared.ErrorCode;
import com.campus.shared.Money;

/** 钱包余额快照。资金变动同时写入流水，悬赏托管在发单人与托管账户之间实际记账。 */
public class WalletAccount {

    private final long id;
    private final long ownerId;
    private final AccountType type;
    private Money available;
    private Money frozen;
    private long version;

    public WalletAccount(long id, long ownerId, AccountType type, Money available, Money frozen, long version) {
        this.id = id;
        this.ownerId = ownerId;
        this.type = type;
        this.available = available;
        this.frozen = frozen;
        this.version = version;
    }

    /**
     * 资金转出：available 减少，账户总额随之减少（与 DEBIT 流水一一对应）。
     * 领域层先校验一次尽早失败，真正的并发安全靠 SQL 的
     * "UPDATE ... WHERE available >= amount" 带条件 CAS。
     */
    public void transferOut(Money amount) {
        if (available.compareTo(amount) < 0) {
            throw new BizException(ErrorCode.INSUFFICIENT_BALANCE,
                    "available=" + available + " required=" + amount);
        }
        this.available = this.available.minus(amount);
        this.version++;
    }

    /** 资金转入：available 增加（与 CREDIT 流水一一对应） */
    public void transferIn(Money amount) {
        this.available = this.available.plus(amount);
        this.version++;
    }

    /** 账户总额 = 可用 + 冻结，对账时与流水净额比对 */
    public Money total() {
        return available.plus(frozen);
    }

    public long id() { return id; }
    public long ownerId() { return ownerId; }
    public AccountType type() { return type; }
    public Money available() { return available; }
    public Money frozen() { return frozen; }
    public long version() { return version; }
}
