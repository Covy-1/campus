package com.campus.domain.errand.ports;

/** 发布请求与结果在同一个数据库事务内提交。 */
public interface PublishRequestRepository {
    record Registration(long errandId, String payloadHash) {}

    Registration register(long publisherId, String requestId, String payloadHash, long proposedErrandId);
}
