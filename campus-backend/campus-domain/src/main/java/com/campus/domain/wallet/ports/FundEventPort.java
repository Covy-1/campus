package com.campus.domain.wallet.ports;

/** 执行资金事务并为成功提交的资金变更登记通知事件。 */
public interface FundEventPort {

    /**
     * 执行本地事务，使提交的资金变更具备可恢复的通知记录。
     *
     * @param event      要发布的资金事件
     * @param localWork  本地事务逻辑，返回 true 表示提交、false 表示回滚
     * @return localWork 的返回值
     */
    boolean publishInTransaction(FundEvent event, LocalWork localWork);

    /** 资金事件。bizNo 同时是 MQ 侧的消息 key 与回查依据 */
    record FundEvent(String bizNo, String type, long errandId, long publisherId,
                     long runnerId, long amountCents, long commissionCents) {}

    @FunctionalInterface
    interface LocalWork {
        boolean execute();
    }
}
