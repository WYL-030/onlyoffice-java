-- 扩展已有最近比较表以保存核验后的续看位置。作者 WangYunL
ALTER TABLE oo_comparison_recent ADD COLUMN IF NOT EXISTS position_change_id VARCHAR(24);
ALTER TABLE oo_comparison_recent ADD COLUMN IF NOT EXISTS position_fingerprint VARCHAR(64);
