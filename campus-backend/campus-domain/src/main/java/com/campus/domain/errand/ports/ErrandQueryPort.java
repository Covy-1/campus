package com.campus.domain.errand.ports;

import com.campus.domain.errand.model.Errand;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 任务读模型查询端口，支持列表分页、详情和时间线读取。 */
public interface ErrandQueryPort {

    /** 任务广场：按校区 + 状态查，默认只查 PUBLISHED。走 idx_campus_status */
    List<Errand> list(long campusId, String status, int page, int size);

    /**
     * 任务广场游标分页：按 created_at DESC, id DESC 稳定排序。
     *
     * beforeCreatedAt/beforeId 为空表示第一页；非空时只取游标之后的数据。
     */
    List<CursorItem> listByCursor(long campusId, String status, Instant beforeCreatedAt, Long beforeId, int size);

    /** 我发布的。走 idx_publisher */
    List<Errand> listByPublisher(long publisherId, int page, int size);

    /** 我抢中的（历史所有轮次都算）。走 grab_record.idx_runner 反查 */
    List<Errand> listByRunner(long runnerId, int page, int size);

    /** 状态时间线：事件溯源的展示面 */
    List<StatusChange> statusLog(long campusId, long errandId);

    /**
     * 随机抽样任务 id，供一致性校验 job 使用。
     * ORDER BY RAND() 适用于万级数据；十万级以上改按 id 分段随机。
     */
    List<Long> sampleIds(int limit);

    /** 跑腿在途任务数（已接单未送达）：抢单资格校验用 */
    int countOngoingByRunner(long runnerId);

    record StatusChange(Instant time, String from, String to, int round, long operatorId) {}

    record CursorItem(Errand errand, Instant createdAt) {}
}
