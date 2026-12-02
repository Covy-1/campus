-- S3 缓存压测造数：100 个 PUBLISHED 任务，固定 id 段 [920000000001, 920000000100]
--
-- S3 是读场景压测，只需要 errand 表数据（详情接口不读资金表）。
-- 压测前登记这些任务 ID，使数据进入布隆过滤器的正常命中路径。

SET @base = 920000000000;

DELETE FROM errand WHERE id > @base AND id <= @base + 1000;

INSERT INTO errand (id, campus_id, publisher_id, grabber_id, type, title,
                    reward_amount, slot_total, slot_taken, status, round, version)
WITH RECURSIVE seq(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 100
)
SELECT @base + n, 1, 1001, NULL, 'DELIVERY', CONCAT('bench_s3_', n),
       1000, 1, 0, 'PUBLISHED', 0, 1
FROM seq;

SELECT CONCAT('已造 100 个 PUBLISHED 任务，id 段 [', @base + 1, ', ', @base + 100, ']') AS seeded;
