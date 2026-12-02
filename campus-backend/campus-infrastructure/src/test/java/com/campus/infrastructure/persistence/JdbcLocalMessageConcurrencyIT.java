package com.campus.infrastructure.persistence;

import com.campus.domain.wallet.ports.FundEventPort;
import com.campus.infrastructure.messaging.rabbit.RabbitMqDelayRoutes;
import com.campus.infrastructure.messaging.rabbit.RabbitOutboxFundEventAdapter;
import com.campus.shared.SnowflakeIdGenerator;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 在独占 MySQL 库复现两个发送者完成顺序相反的窗口。 */
class JdbcLocalMessageConcurrencyIT {
    private static JdbcTemplate admin, jdbc;
    private static String schema;
    private JdbcLocalMessageRepository messages;
    private TransactionTemplate transaction;

    @BeforeAll static void initialize() throws Exception {
        String host = System.getProperty("it.mysql.host", "127.0.0.1");
        int port = Integer.getInteger("it.mysql.port", 3307);
        boolean available;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 500);
            available = true;
        } catch (Exception unavailable) { available = false; }
        if (Boolean.getBoolean("requireMiddleware")) assertTrue(available, "必须提供真实 MySQL");
        Assumptions.assumeTrue(available, "真实 MySQL 不可用");
        String user = System.getProperty("it.mysql.user", "root");
        String password = com.campus.shared.EnvironmentSecrets.required("SPRING_DATASOURCE_PASSWORD");
        String url = "jdbc:mysql://" + host + ":" + port + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true";
        admin = new JdbcTemplate(new DriverManagerDataSource(url + options, user, password));
        schema = "message_it_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE " + schema);
        var dataSource = new DriverManagerDataSource(url + schema + options, user, password);
        jdbc = new JdbcTemplate(dataSource);
        MySqlTestSchema.initialize(dataSource);
    }

    @AfterAll static void cleanup() {
        if (admin != null && schema != null) admin.execute("DROP DATABASE " + schema);
    }

    @BeforeEach void setup() {
        jdbc.update("DELETE FROM local_message");
        messages = new JdbcLocalMessageRepository(jdbc);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    private String enqueue(long id) {
        String key = "timeout:review:" + id;
        assertTrue(messages.enqueue(id, key, "errand-confirm-timeout", "{}", Instant.now().plusSeconds(300)));
        return key;
    }

    @Test void concurrentWorkersCannotClaimTheSamePendingMessage() throws Exception {
        String key = enqueue(1);
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> { gate.await(); return transaction.execute(tx -> messages.claimByKey(key)); });
            var second = pool.submit(() -> { gate.await(); return transaction.execute(tx -> messages.claimNext()); });
            gate.countDown();
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertTrue(a.isPresent() ^ b.isPresent());
            assertTrue(messages.markSent(a.orElseGet(b::orElseThrow)));
            assertEquals("SENT", status(key));
        }
    }

    @Test void expiredLeaseCanBeRecoveredAndStaleSenderCannotWriteBack() {
        String key = enqueue(2);
        var previous = transaction.execute(tx -> messages.claimByKey(key)).orElseThrow();
        jdbc.update("UPDATE local_message SET claim_until=TIMESTAMPADD(SECOND,-1,NOW(3)) WHERE msg_key=?", key);
        var current = transaction.execute(tx -> messages.claimByKey(key)).orElseThrow();
        assertNotEquals(previous.token(), current.token());
        assertFalse(messages.markSent(previous));
        assertFalse(messages.markRetry(previous, 6));
        assertTrue(messages.markSent(current));
        assertEquals("SENT", status(key));
        assertEquals(0, retries(key));
    }

    @Test void failureConsumesOneAttemptAndDeadMessageStaysDead() {
        String key = enqueue(3);
        for (int failure = 1; failure <= 3; failure++) {
            var claim = transaction.execute(tx -> messages.claimByKey(key)).orElseThrow();
            assertTrue(messages.markRetry(claim, 3));
            assertFalse(messages.markRetry(claim, 3));
            assertEquals(failure, retries(key));
            assertEquals(failure == 3 ? "DEAD" : "PENDING", status(key));
            assertTrue(transaction.execute(tx -> messages.claimByKey(key)).isEmpty());
            jdbc.update("UPDATE local_message SET next_retry_at=NOW(3) WHERE msg_key=?", key);
        }
        assertTrue(transaction.execute(tx -> messages.claimByKey(key)).isEmpty());
    }

    @Test void fundsAndOutboxCommitOrRollBackTogetherWithoutBroker() {
        jdbc.update("INSERT INTO wallet_account (id,owner_id,owner_type,available) VALUES (99,99,'USER',1000)");
        var adapter = new RabbitOutboxFundEventAdapter(messages, new SnowflakeIdGenerator(77),
                new RabbitMqDelayRoutes("test", "errand-confirm-timeout"),
                transaction.getTransactionManager());
        var event = new FundEventPort.FundEvent("settle:77", "SETTLED", 77, 99, 98, 950, 50);
        assertFalse(adapter.publishInTransaction(event, () -> Boolean.TRUE.equals(transaction.execute(tx -> {
            jdbc.update("UPDATE wallet_account SET available=0 WHERE id=99");
            tx.setRollbackOnly();
            return false;
        }))));
        assertEquals(1000L, jdbc.queryForObject("SELECT available FROM wallet_account WHERE id=99", Long.class));
        assertEquals(0, countEvent(event.bizNo()));

        assertTrue(adapter.publishInTransaction(event, () -> Boolean.TRUE.equals(transaction.execute(tx ->
                jdbc.update("UPDATE wallet_account SET available=500 WHERE id=99") == 1))));
        assertEquals(500L, jdbc.queryForObject("SELECT available FROM wallet_account WHERE id=99", Long.class));
        assertEquals(1, countEvent(event.bizNo()));
        assertEquals("PENDING", status(event.bizNo()));

        assertThrows(IllegalStateException.class, () -> adapter.publishInTransaction(event, () ->
                jdbc.update("UPDATE wallet_account SET available=0 WHERE id=99") == 1));
        assertEquals(500L, jdbc.queryForObject("SELECT available FROM wallet_account WHERE id=99", Long.class));
        assertEquals(1, countEvent(event.bizNo()));
    }

    private int countEvent(String key) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM local_message WHERE msg_key=?", Integer.class, key);
    }

    private String status(String key) {
        return jdbc.queryForObject("SELECT status FROM local_message WHERE msg_key=?", String.class, key);
    }
    private int retries(String key) {
        return jdbc.queryForObject("SELECT retry_count FROM local_message WHERE msg_key=?", Integer.class, key);
    }
}
