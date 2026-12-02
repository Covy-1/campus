package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.wallet.ports.FundEventPort.FundEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;

public final class FundEventJson {
    private static final ObjectMapper JSON = new ObjectMapper();

    private FundEventJson() {
    }

    static String encode(FundEvent event) {
        try {
            return JSON.writeValueAsString(event);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not serialize fund event", failure);
        }
    }

    public static FundEvent decode(byte[] body) {
        try {
            var event = JSON.readValue(body, FundEvent.class);
            if (event == null || event.bizNo() == null || event.bizNo().isBlank() || event.type() == null
                    || event.errandId() <= 0 || event.publisherId() <= 0 || event.runnerId() < 0
                    || event.amountCents() < 0 || event.commissionCents() < 0) {
                throw new IllegalArgumentException("Invalid fund event fields");
            }
            return event;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid fund event JSON", invalid);
        }
    }

    public static String publisherText(FundEvent event) {
        long amount = event.amountCents();
        return switch (event.type()) {
            case "SETTLED" -> "任务已完成结算，跑腿获得 " + amount + " 分";
            case "REFUNDED" -> "任务已退款，" + amount + " 分已退回你的账户";
            case "ARBITRATED" -> "争议已裁决，涉及金额 " + amount + " 分";
            default -> "任务 " + event.errandId() + " 资金状态变动";
        };
    }

    public static String runnerSettlementText(FundEvent event) {
        return "任务结算完成，你获得 " + event.amountCents() + " 分";
    }
}
