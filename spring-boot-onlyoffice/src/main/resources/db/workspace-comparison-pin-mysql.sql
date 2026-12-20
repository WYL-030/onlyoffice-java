-- 在已包含最近比较表的工作台应用库中运行，可重复执行。作者 WangYunL
SET @oo_pin_sql = IF(
    EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
        AND table_name = 'oo_comparison_recent' AND column_name = 'pinned_at'),
    'SELECT 1', 'ALTER TABLE oo_comparison_recent ADD COLUMN pinned_at BIGINT'
);
PREPARE oo_pin_migration FROM @oo_pin_sql;
EXECUTE oo_pin_migration;
DEALLOCATE PREPARE oo_pin_migration;
