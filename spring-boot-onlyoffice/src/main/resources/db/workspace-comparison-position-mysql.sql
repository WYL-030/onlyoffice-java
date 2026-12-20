-- 在已包含最近比较表的工作台应用库中运行，可重复执行。作者 WangYunL
SET @oo_position_sql = IF(
    EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
        AND table_name = 'oo_comparison_recent' AND column_name = 'position_change_id'),
    'SELECT 1', 'ALTER TABLE oo_comparison_recent ADD COLUMN position_change_id VARCHAR(24)'
);
PREPARE oo_position_migration FROM @oo_position_sql;
EXECUTE oo_position_migration;
DEALLOCATE PREPARE oo_position_migration;

SET @oo_position_sql = IF(
    EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
        AND table_name = 'oo_comparison_recent' AND column_name = 'position_fingerprint'),
    'SELECT 1', 'ALTER TABLE oo_comparison_recent ADD COLUMN position_fingerprint VARCHAR(64)'
);
PREPARE oo_position_migration FROM @oo_position_sql;
EXECUTE oo_position_migration;
DEALLOCATE PREPARE oo_position_migration;
