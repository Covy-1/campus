package com.campus.infrastructure.persistence;

import com.campus.domain.errand.ports.PublishRequestRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPublishRequestRepository implements PublishRequestRepository {
    private final JdbcTemplate jdbc;

    public JdbcPublishRequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Registration register(long publisherId, String requestId, String payloadHash, long proposedErrandId) {
        jdbc.update("""
                INSERT INTO publish_request (publisher_id, request_id, payload_hash, errand_id)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE request_id = publish_request.request_id
                """, publisherId, requestId, payloadHash, proposedErrandId);
        return jdbc.queryForObject("""
                SELECT errand_id, payload_hash FROM publish_request
                WHERE publisher_id = ? AND request_id = ?
                FOR UPDATE
                """, (rs, row) -> new Registration(rs.getLong("errand_id"), rs.getString("payload_hash")),
                publisherId, requestId);
    }
}
