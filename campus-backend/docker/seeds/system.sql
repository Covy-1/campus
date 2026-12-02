-- 系统户：托管账户与佣金账户
INSERT INTO wallet_account (id, owner_id, owner_type, available, frozen, version) VALUES
  (1, -1, 'ESCROW', 0, 0, 0),
  (2, -2, 'COMMISSION', 0, 0, 0)
ON DUPLICATE KEY UPDATE id = id;
