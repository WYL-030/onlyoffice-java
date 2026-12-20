-- 为既有最近比较增加个人置顶时间，可重复执行。作者 WangYunL
ALTER TABLE oo_comparison_recent ADD COLUMN IF NOT EXISTS pinned_at BIGINT;
