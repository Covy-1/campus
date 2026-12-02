package com.campus.application.usecase;

/** 延迟任务的主题、有效载荷和幂等键。确认超时与自动结算使用不同的键前缀。 */
public final class DelayTaskPolicy {

    /** 确认超时流转（DELAY 类型 topic） */
    public static final String TOPIC_CONFIRM_TIMEOUT = "errand-confirm-timeout";
    /** 送达后自动结算（DELAY 类型 topic） */
    public static final String TOPIC_AUTO_SETTLE = "errand-auto-settle";

    private DelayTaskPolicy() {
    }

    /** 超时流转幂等键：带 round 才能识别旧轮次消息 */
    public static String timeoutKey(long errandId, int round) {
        return "timeout:" + errandId + ":" + round;
    }

    /** 自动结算幂等键：一个任务只会送达一次，不需要轮次 */
    public static String autoSettleKey(long errandId) {
        return "autosettle:" + errandId;
    }

    /** 消息体只带定位与幂等判定所需字段，不塞业务快照（会过期） */
    public static String payload(long errandId, int round, long version) {
        return String.format("{\"errandId\":%d,\"round\":%d,\"version\":%d}", errandId, round, version);
    }

    /**
     * 自动结算消息体：与超时流转的 payload 字段不同（没有 round/version），
     * 各消费端按自己的消息格式解析。
     */
    public static String autoSettlePayload(long errandId) {
        return String.format("{\"errandId\":%d}", errandId);
    }
}
