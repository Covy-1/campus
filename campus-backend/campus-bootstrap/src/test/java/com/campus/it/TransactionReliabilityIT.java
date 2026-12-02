package com.campus.it;

import com.campus.application.usecase.ConfirmErrandUseCase;
import com.campus.application.usecase.ErrandLifecycleStep;
import com.campus.application.usecase.PublishErrandUseCase;
import com.campus.application.usecase.SettleErrandUseCase;
import com.campus.domain.errand.model.Errand;
import com.campus.domain.errand.model.ErrandStatus;
import com.campus.domain.errand.model.ErrandType;
import com.campus.domain.errand.ports.ErrandRepository;
import com.campus.shared.BizException;
import com.campus.shared.ErrorCode;
import com.campus.shared.Money;
import com.campus.shared.SnowflakeIdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"campus.mq.enabled=false", "campus.credit.max-ongoing=5"})
@EnabledIfSystemProperty(named = "campus.transaction.integration", matches = "true")
class TransactionReliabilityIT {
    @Autowired PublishErrandUseCase publish;
    @Autowired SettleErrandUseCase settle;
    @Autowired ConfirmErrandUseCase confirm;
    @Autowired ErrandLifecycleStep lifecycle;
    @Autowired ErrandRepository errands;
    @Autowired SnowflakeIdGenerator ids;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void requireIsolatedDatabase() {
        String name = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertNotNull(name);
        assertTrue(name.startsWith("campus_it_"),
                "Use a dedicated Campus integration database");
    }

    @Test
    void simultaneousRetriesReplayOneOrderAndRejectDifferentPayload() throws Exception {
        long publisher = wallet(5000);
        String key = UUID.randomUUID().toString();
        var cmd = command(publisher, 1200, key);
        var results = race(() -> publish.publish(cmd), () -> publish.publish(cmd));
        assertEquals(results.get(0), results.get(1));
        assertEquals(results.getFirst(), publish.publish(cmd));
        assertEquals(3800, balance(publisher));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM errand WHERE publisher_id=?", Long.class, publisher));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM escrow_order WHERE publisher_id=?", Long.class, publisher));
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_ledger WHERE biz_no=?", Long.class,
                "escrow:" + results.getFirst().errandId()));
        assertEquals(ErrorCode.REQUEST_CONFLICT,
                assertThrows(BizException.class, () -> publish.publish(command(publisher, 1300, key))).code());
        long otherPublisher = wallet(5000);
        assertNotEquals(results.getFirst().errandId(), publish.publish(command(otherPublisher, 1200, key)).errandId());
    }

    @Test
    void failedDebitRollsBackRequestSoTheSameKeyCanBeRetried() {
        long publisher = wallet(0);
        String key = UUID.randomUUID().toString();
        var cmd = command(publisher, 1200, key);
        assertEquals(ErrorCode.INSUFFICIENT_BALANCE, assertThrows(BizException.class, () -> publish.publish(cmd)).code());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM publish_request WHERE publisher_id=?", Long.class, publisher));
        jdbc.update("UPDATE wallet_account SET available=2000 WHERE id=?", publisher);
        assertEquals(ErrandStatus.PUBLISHED, publish.publish(cmd).status());
        assertEquals(800, balance(publisher));
    }

    @Test
    void concurrentDebitsAndCreditsRecordTheBalanceAfterEachPosting() throws Exception {
        long publisher = wallet(5000);
        long runner = wallet(500);
        var results = race(
                () -> publish.publish(command(publisher, 1200, UUID.randomUUID().toString())),
                () -> publish.publish(command(publisher, 1200, UUID.randomUUID().toString())));
        assertEquals(2600, balance(publisher));
        assertEquals(List.of(2600L, 3800L), ledgerBalances(publisher));

        long first = results.get(0).errandId();
        long second = results.get(1).errandId();
        jdbc.update("""
                UPDATE errand SET status='DELIVERED', slot_taken=1, grabber_id=?, delivered_at=NOW(3)
                WHERE id IN (?, ?)
                """, runner, first, second);
        var settlements = race(() -> settle.settle(first, publisher), () -> settle.settle(second, publisher));
        assertEquals(List.of(SettleErrandUseCase.Result.SETTLED, SettleErrandUseCase.Result.SETTLED), settlements);
        assertEquals(2780, balance(runner));
        assertEquals(List.of(1640L, 2780L), ledgerBalances(runner));
    }

    @Test
    void lastRunnerSlotIsReservedOnceAndIsAvailableAgainAfterDelivery() throws Exception {
        long runner = wallet(0);
        long pickup = fixture(runner, ErrandStatus.PICKED_UP);
        for (int i = 0; i < 3; i++) fixture(runner, ErrandStatus.ACCEPTED);
        long a = fixture(runner, ErrandStatus.LOCKED);
        long b = fixture(runner, ErrandStatus.LOCKED);
        var results = race(() -> confirm(a, runner), () -> confirm(b, runner));
        assertEquals(1, results.stream().filter(ErrorCode.OK::equals).count());
        assertEquals(1, results.stream().filter(ErrorCode.TOO_MANY_ONGOING::equals).count());
        long winner = results.getFirst() == ErrorCode.OK ? a : b;
        long loser = winner == a ? b : a;
        assertEquals(ErrorCode.OK, confirm(winner, runner), "Idempotent confirmation can replay at capacity");
        assertEquals(ErrandStatus.LOCKED, errands.findById(loser).orElseThrow().status());
        lifecycle.change(pickup, runner, ErrandStatus.DELIVERED);
        assertEquals(ErrorCode.OK, confirm(loser, runner));
    }

    private PublishErrandUseCase.Command command(long publisher, long reward, String key) {
        return new PublishErrandUseCase.Command(1, publisher, ErrandType.DELIVERY, "transaction verification", reward, 1, key);
    }

    private ErrorCode confirm(long errandId, long runner) {
        try {
            confirm.confirm(new ConfirmErrandUseCase.Command(errandId, runner, 0));
            return ErrorCode.OK;
        } catch (BizException e) {
            return e.code();
        }
    }

    private long fixture(long runner, ErrandStatus status) {
        long id = ids.nextId();
        errands.insert(Errand.draft(id, 1, 1001, ErrandType.DELIVERY, "quota fixture", Money.ofCents(1200), 1));
        jdbc.update("""
                UPDATE errand SET status=?, grabber_id=?, slot_taken=1, locked_at=NOW(3),
                    confirm_deadline=TIMESTAMPADD(MINUTE, 5, NOW(3))
                WHERE id=?
                """, status.name(), runner, id);
        return id;
    }

    private long wallet(long startingBalance) {
        long id = ids.nextId();
        jdbc.update("""
                INSERT INTO wallet_account (id,owner_id,owner_type,available,frozen,version)
                VALUES (?,?,'USER',?,0,0)
                """, id, id, startingBalance);
        return id;
    }

    private long balance(long id) {
        return jdbc.queryForObject("SELECT available FROM wallet_account WHERE id=?", Long.class, id);
    }

    private List<Long> ledgerBalances(long id) {
        return jdbc.queryForList("SELECT balance_after FROM wallet_ledger WHERE account_id=? ORDER BY balance_after",
                Long.class, id);
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> { gate.await(); return first.call(); });
            var b = pool.submit(() -> { gate.await(); return second.call(); });
            gate.countDown();
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }
}
