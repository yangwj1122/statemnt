-- 销售业绩提成表若仅按业务 DDL 创建，需补充统计年月，否则无法按「年月」删除旧数据、查询结果。
-- 在已有表上执行（空表或能接受默认值时可一次加 NOT NULL）：

ALTER TABLE `sales_performance_commission`
  ADD COLUMN `stat_year` INT NOT NULL DEFAULT 1970 COMMENT '统计年' AFTER `id`,
  ADD COLUMN `stat_month` INT NOT NULL DEFAULT 1 COMMENT '统计月1-12' AFTER `stat_year`;

CREATE INDEX `idx_stat_ym` ON `sales_performance_commission` (`stat_year`, `stat_month`);

-- 若表中已有真实数据，请先不加 NOT NULL，UPDATE 后再改约束。
