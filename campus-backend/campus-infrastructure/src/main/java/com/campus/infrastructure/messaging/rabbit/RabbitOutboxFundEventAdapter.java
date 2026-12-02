package com.campus.infrastructure.messaging.rabbit;

import com.campus.domain.errand.ports.LocalMessageRepository;
import com.campus.domain.wallet.ports.FundEventPort;
import com.campus.shared.SnowflakeIdGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class RabbitOutboxFundEventAdapter implements FundEventPort {
    private final LocalMessageRepository messages;
    private final SnowflakeIdGenerator ids;
    private final RabbitMqDelayRoutes routes;
    private final TransactionTemplate transactions;

    public RabbitOutboxFundEventAdapter(LocalMessageRepository messages, SnowflakeIdGenerator ids,
                                        RabbitMqDelayRoutes routes, PlatformTransactionManager manager) {
        this.messages = messages;
        this.ids = ids;
        this.routes = routes;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public boolean publishInTransaction(FundEvent event, LocalWork localWork) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (!localWork.execute()) {
                status.setRollbackOnly();
                return false;
            }
            if (!messages.enqueue(ids.nextId(), event.bizNo(), routes.fundEventTopic(),
                    FundEventJson.encode(event), Instant.now())) {
                throw new IllegalStateException("Fund event was not registered: " + event.bizNo());
            }
            return true;
        }));
    }
}
