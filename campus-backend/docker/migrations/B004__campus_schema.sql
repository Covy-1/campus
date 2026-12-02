-- Campus schema for new installations.
-- Monetary amounts are stored as integer cents.
SET NAMES utf8mb4;

CREATE TABLE errand (
  id            BIGINT       NOT NULL COMMENT '雪花 ID',
  campus_id     BIGINT       NOT NULL COMMENT '校区 ID',
  publisher_id  BIGINT       NOT NULL COMMENT '发单人',
  grabber_id    BIGINT       NULL     COMMENT '当前抢中者',
  type          VARCHAR(16)  NOT NULL COMMENT 'DELIVERY/BUY/QUEUE/OTHER',
  title         VARCHAR(64)  NOT NULL,
  reward_amount BIGINT       NOT NULL COMMENT '悬赏金额，单位分',
  slot_total    INT          NOT NULL DEFAULT 1 COMMENT '名额总数',
  slot_taken    INT          NOT NULL DEFAULT 0 COMMENT '已占名额',
  status        VARCHAR(16)  NOT NULL,
  round         INT          NOT NULL DEFAULT 0 COMMENT '流转轮次',
  version       BIGINT       NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  locked_at     DATETIME(3)  NULL     COMMENT '本轮抢中时间',
  delivered_at  DATETIME(3)  NULL     COMMENT '送达时间，自动结算扫描用',
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  confirm_deadline DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_campus_status (campus_id, status, created_at),
  KEY idx_timeout_scan (status, locked_at),
  KEY idx_autosettle_scan (status, delivered_at),
  KEY idx_publisher (publisher_id, created_at),
  CONSTRAINT ck_slot CHECK (slot_taken >= 0 AND slot_taken <= slot_total),
  KEY idx_confirm_deadline (status, confirm_deadline, id),
  KEY idx_grab_audit (campus_id, status, id),
  KEY idx_errand_runner_status (grabber_id, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跑腿任务';

CREATE TABLE errand_status_log (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  campus_id   BIGINT      NOT NULL COMMENT '校区 ID',
  errand_id   BIGINT      NOT NULL,
  from_status VARCHAR(16) NOT NULL,
  to_status   VARCHAR(16) NOT NULL,
  round       INT         NOT NULL DEFAULT 0,
  operator_id BIGINT      NOT NULL,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_campus_errand_log (campus_id, errand_id, id),
  KEY idx_errand (errand_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='状态流转事件溯源';

CREATE TABLE grab_record (
  id         BIGINT      NOT NULL,
  campus_id  BIGINT      NOT NULL COMMENT '校区 ID',
  errand_id  BIGINT      NOT NULL,
  runner_id  BIGINT      NOT NULL,
  seq        INT         NOT NULL COMMENT '第几个名额，从 1 开始；候选记录为 0',
  round      INT         NOT NULL DEFAULT 0,
  result     VARCHAR(16) NOT NULL COMMENT 'GRABBED/CANDIDATE/EXPIRED',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  request_record_id BIGINT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_errand_round_seq (errand_id, round, seq),
  UNIQUE KEY uk_errand_round_user (errand_id, round, runner_id),
  KEY idx_campus_errand (campus_id, errand_id),
  KEY idx_runner (runner_id, created_at),
  UNIQUE KEY uk_grab_request_record (request_record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='抢单记录';

CREATE TABLE wallet_account (
  id         BIGINT      NOT NULL,
  owner_id   BIGINT      NOT NULL COMMENT '用户 ID；系统户用固定值',
  owner_type VARCHAR(16) NOT NULL COMMENT 'USER/ESCROW/COMMISSION',
  available  BIGINT      NOT NULL DEFAULT 0 COMMENT '可用余额，单位分',
  frozen     BIGINT      NOT NULL DEFAULT 0 COMMENT '冻结余额，单位分',
  version    BIGINT      NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_owner (owner_id, owner_type),
  CONSTRAINT ck_balance CHECK (available >= 0 AND frozen >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='钱包账户（余额快照）';

CREATE TABLE wallet_ledger (
  id            BIGINT      NOT NULL,
  biz_no        VARCHAR(64) NOT NULL COMMENT '业务幂等号，如 escrow:{errandId}',
  account_id    BIGINT      NOT NULL,
  user_id       BIGINT      NOT NULL COMMENT '用户 ID',
  direction     VARCHAR(8)  NOT NULL COMMENT 'DEBIT/CREDIT',
  amount        BIGINT      NOT NULL COMMENT '单位分，恒为正',
  balance_after BIGINT      NOT NULL COMMENT '记账后余额，对账追溯用',
  ref_type      VARCHAR(24) NOT NULL,
  ref_id        BIGINT      NOT NULL,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_biz_direction (biz_no, account_id, direction),
  KEY idx_account_time (account_id, created_at),
  KEY idx_ref (ref_type, ref_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='资金流水（事实来源，复式记账）';

CREATE TABLE escrow_order (
  id           BIGINT      NOT NULL,
  campus_id    BIGINT      NOT NULL COMMENT '校区 ID',
  errand_id    BIGINT      NOT NULL,
  publisher_id BIGINT      NOT NULL,
  amount       BIGINT      NOT NULL COMMENT '单位分',
  status       VARCHAR(16) NOT NULL COMMENT 'HELD/RELEASED/REFUNDED',
  created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_errand (errand_id),
  KEY idx_campus_errand (campus_id, errand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='资金托管单';

CREATE TABLE local_message (
  id            BIGINT       NOT NULL,
  msg_key       VARCHAR(96)  NOT NULL COMMENT '幂等键，如 timeout:{errandId}:{round}',
  topic         VARCHAR(64)  NOT NULL,
  payload       JSON         NOT NULL,
  deliver_at    DATETIME(3)  NOT NULL COMMENT '期望投递时间（定时消息）',
  status        VARCHAR(16)  NOT NULL COMMENT 'PENDING/SENT/DEAD',
  retry_count   INT          NOT NULL DEFAULT 0,
  next_retry_at DATETIME(3)  NOT NULL,
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  campus_id BIGINT NULL,
  claim_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
  claim_until DATETIME(3) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_msg_key (msg_key),
  KEY idx_scan (status, next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本地消息表';

CREATE TABLE bench_run (
  run_id      VARCHAR(32) NOT NULL COMMENT '如 20260818-014200',
  kind        VARCHAR(16) NOT NULL COMMENT 'BENCH/IT/E2E',
  scenario    VARCHAR(24) NOT NULL COMMENT 'S1/S4/S5/IT-GRAB/IT-ESCROW',
  started_at  DATETIME(3) NOT NULL,
  finished_at DATETIME(3) NULL,
  status      VARCHAR(16) NOT NULL COMMENT 'RUNNING/PASS/FAIL',
  concurrency INT         NULL,
  summary     JSON        NULL COMMENT '成功数/P99/错误分类等结果摘要',
  env_note    VARCHAR(255) NULL COMMENT '隔离情况等环境标注',
  PRIMARY KEY (run_id),
  KEY idx_scenario_time (scenario, started_at),
  KEY idx_started (started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='压测/测试轮次元信息';

CREATE TABLE bench_run_item (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  run_id      VARCHAR(32) NOT NULL,
  entity_type VARCHAR(16) NOT NULL COMMENT 'ERRAND',
  entity_id   BIGINT      NOT NULL,
  PRIMARY KEY (id),
  KEY idx_run (run_id, entity_type),
  KEY idx_entity (entity_type, entity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='轮次与业务数据的关联';

CREATE TABLE fund_audit_log (
  id         BIGINT       NOT NULL,
  biz_no     VARCHAR(64)  NOT NULL COMMENT '与 wallet_ledger.biz_no 对应',
  action     VARCHAR(24)  NOT NULL COMMENT 'ESCROW/SETTLE/REFUND/ARBITRATE',
  errand_id  BIGINT       NOT NULL,
  operator_id BIGINT      NOT NULL,
  detail     JSON         NULL COMMENT '金额分配明细',
  result     VARCHAR(16)  NOT NULL COMMENT 'SUCCESS/FAILED',
  message    VARCHAR(255) NULL,
  created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_biz (biz_no),
  KEY idx_errand (errand_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='资金审计日志';

CREATE TABLE notification (
  id          BIGINT      NOT NULL,
  msg_key     VARCHAR(96) NOT NULL COMMENT '消费幂等键',
  user_id     BIGINT      NOT NULL COMMENT '接收人',
  errand_id   BIGINT      NOT NULL,
  type        VARCHAR(24) NOT NULL COMMENT 'SETTLED/REFUNDED/ARBITRATED',
  content     VARCHAR(255) NOT NULL,
  read_flag   TINYINT     NOT NULL DEFAULT 0,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_msg_user (msg_key, user_id),
  KEY idx_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内消息';

CREATE TABLE recon_diff (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  check_date  DATE         NOT NULL,
  check_type  VARCHAR(24)  NOT NULL COMMENT 'DEBIT_CREDIT/SNAPSHOT/ESCROW_CLOSURE',
  subject     VARCHAR(64)  NULL COMMENT '差异主体：账户 id 或 errand id',
  expected    BIGINT       NULL,
  actual      BIGINT       NULL,
  detail      VARCHAR(500) NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_date_type_subject (check_date, check_type, subject),
  KEY idx_date (check_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账差异';

CREATE TABLE sync_diff (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  check_time  DATETIME(3)  NOT NULL,
  errand_id   BIGINT       NOT NULL,
  field       VARCHAR(32)  NOT NULL COMMENT '不一致的字段：status/reward_amount/version',
  db_value    VARCHAR(64)  NULL,
  cache_value VARCHAR(64)  NULL,
  fixed       TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已删缓存修正',
  PRIMARY KEY (id),
  KEY idx_time (check_time),
  KEY idx_errand (errand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='缓存一致性差异';

CREATE TABLE credit_score (
  user_id    BIGINT      NOT NULL,
  score      INT         NOT NULL DEFAULT 60 COMMENT '当前信用分，初始 60',
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version    BIGINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='信用分快照';

CREATE TABLE credit_event (
  id         BIGINT      NOT NULL,
  biz_no     VARCHAR(96) NOT NULL COMMENT '幂等键：settle:{errandId} / revert:{errandId}:{round} 等',
  user_id    BIGINT      NOT NULL,
  type       VARCHAR(32) NOT NULL COMMENT 'SETTLE/GRAB_TIMEOUT_REVERT/CANCEL_AFTER_GRAB/DELIVERY_LATE/DISPUTE_LOSE',
  delta      INT         NOT NULL COMMENT '分数变化，可负',
  ref_type   VARCHAR(16) NOT NULL COMMENT '关联业务类型',
  ref_id     BIGINT      NOT NULL COMMENT '关联业务 id',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_biz (biz_no),
  KEY idx_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='信用事件流水';

CREATE TABLE grab_request (
  id BIGINT NOT NULL PRIMARY KEY,
  campus_id BIGINT NOT NULL,
  errand_id BIGINT NOT NULL,
  runner_id BIGINT NOT NULL,
  operation VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_round INT NOT NULL,
  base_errand_version BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL,
  reservation_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  lease_until DATETIME(3) NOT NULL,
  result_code VARCHAR(64) NULL,
  http_status SMALLINT NULL,
  result_json JSON NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  completed_at DATETIME(3) NULL,
  UNIQUE KEY uk_grab_request_scope(campus_id,runner_id,operation,request_id),
  KEY idx_grab_request_expiry(status,lease_until,id),
  KEY idx_grab_request_errand(campus_id,errand_id,status),
  CONSTRAINT ck_grab_request_status CHECK(status IN ('PROCESSING','SUCCEEDED','REJECTED','EXPIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='抢单请求及永久幂等守卫';

CREATE TABLE grab_repair_task (
  id BIGINT NOT NULL PRIMARY KEY,
  campus_id BIGINT NOT NULL,
  errand_id BIGINT NOT NULL,
  event_key VARCHAR(192) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  target_version BIGINT NOT NULL,
  round INT NOT NULL,
  request_db_id BIGINT NULL,
  reservation_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
  payload JSON NOT NULL,
  status VARCHAR(16) NOT NULL,
  next_run_at DATETIME(3) NOT NULL,
  retry_count INT NOT NULL DEFAULT 0,
  worker_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
  locked_until DATETIME(3) NULL,
  last_error VARCHAR(500) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_grab_repair_event(event_key),
  KEY idx_grab_repair_ready(status,next_run_at,id),
  KEY idx_grab_repair_lease(status,locked_until,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='投影和撤销持久补偿任务';

CREATE TABLE grab_audit_cursor (
  job_name VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  campus_id BIGINT NOT NULL,
  task_status VARCHAR(16) NOT NULL,
  last_id BIGINT NOT NULL DEFAULT 0,
  upper_id BIGINT NOT NULL DEFAULT 0,
  cycle_started_at DATETIME(3) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY(job_name,campus_id,task_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按校区和状态的固定上界巡检游标';

CREATE TABLE publish_request (
  publisher_id BIGINT NOT NULL,
  request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  errand_id BIGINT NOT NULL,
  PRIMARY KEY (publisher_id, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE runner_confirmation_guard (
  runner_id BIGINT NOT NULL,
  PRIMARY KEY (runner_id)
) ENGINE=InnoDB;
