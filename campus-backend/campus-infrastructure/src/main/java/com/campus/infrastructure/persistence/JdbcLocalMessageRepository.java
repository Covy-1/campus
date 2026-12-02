package com.campus.infrastructure.persistence;

import com.campus.domain.errand.ports.LocalMessageRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcLocalMessageRepository implements LocalMessageRepository {

    private final JdbcTemplate jdbc;

    public JdbcLocalMessageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 登记待发消息。撞 uk_msg_key 说明这一轮已经登记过，返回 false 而不是抛异常——
     * 重复登记是预期情况（消息重投、请求重试），不该让业务事务回滚。
     */
    @Override
    public boolean enqueue(long id, String msgKey, String topic, String payload, Instant deliverAt) {
        return enqueueForCampus(id, 0, msgKey, topic, payload, deliverAt);
    }

    @Override
    public boolean enqueueForCampus(long id, long campusId, String msgKey, String topic, String payload, Instant deliverAt) {
        try {
            jdbc.update("""
                INSERT INTO local_message (id, campus_id, msg_key, topic, payload, deliver_at, status, next_retry_at)
                VALUES (?, ?, ?, ?, ?, ?, 'PENDING', NOW(3))
                """, id, campusId == 0 ? null : campusId, msgKey, topic, payload, Timestamp.from(deliverAt));
            return true;
        } catch (DuplicateKeyException ex) { return false; }
    }

    private static final String READY = """
            SELECT id, msg_key, topic, payload, deliver_at, retry_count
            FROM local_message
            WHERE status = 'PENDING' AND next_retry_at <= NOW(3)
              AND (claim_until IS NULL OR claim_until <= NOW(3))
            """;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Optional<Claim> claimNext() {
        return claim(READY + " ORDER BY next_retry_at, id LIMIT 1 FOR UPDATE SKIP LOCKED");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Optional<Claim> claimByKey(String msgKey) {
        return claim(READY + " AND msg_key = ? FOR UPDATE SKIP LOCKED", msgKey);
    }

    private Optional<Claim> claim(String sql, Object... parameters) {
        String token = UUID.randomUUID().toString();
        var result = jdbc.query(sql, (rs, n) -> new Claim(
                rs.getLong("id"), rs.getString("msg_key"), rs.getString("topic"),
                rs.getString("payload"), rs.getTimestamp("deliver_at").toInstant(),
                rs.getInt("retry_count"), token), parameters).stream().findFirst();
        result.ifPresent(message -> jdbc.update("""
                UPDATE local_message
                SET claim_token = ?, claim_until = TIMESTAMPADD(SECOND, 90, NOW(3))
                WHERE id = ?
                """, token, message.id()));
        return result;
    }

    @Override
    public boolean markSent(Claim claim) {
        return jdbc.update("""
                UPDATE local_message SET status = 'SENT', claim_token = NULL, claim_until = NULL
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, claim.id(), claim.token()) == 1;
    }

    @Override
    public boolean markRetry(Claim claim, int maxRetry) {
        return jdbc.update("""
                UPDATE local_message
                SET status = CASE WHEN retry_count + 1 >= ? THEN 'DEAD' ELSE 'PENDING' END,
                    next_retry_at = TIMESTAMPADD(SECOND, LEAST(POW(2, retry_count + 1), 300), NOW(3)),
                    retry_count = retry_count + 1, claim_token = NULL, claim_until = NULL
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, maxRetry, claim.id(), claim.token()) == 1;
    }
}
