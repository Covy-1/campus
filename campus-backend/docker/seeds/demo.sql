-- 登录页演示用户：1001 发单人（余额 1000 元）、2001/2002 跑腿、9001 仲裁员。
-- 重复执行只补缺失账户，不覆盖已有余额；批量压测用户由 bench/scripts/seed.sql 单独创建。
INSERT INTO wallet_account (id, owner_id, owner_type, available, frozen, version) VALUES
  (1001, 1001, 'USER', 100000, 0, 0),
  (2001, 2001, 'USER', 0, 0, 0),
  (2002, 2002, 'USER', 0, 0, 0),
  (9001, 9001, 'USER', 0, 0, 0)
ON DUPLICATE KEY UPDATE id = id;
