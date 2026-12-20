-- 在工作台应用库执行，可重复运行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_comparison_recent (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    original_file_id VARCHAR(36) NOT NULL,
    original_revision_id VARCHAR(64),
    revised_file_id VARCHAR(36) NOT NULL,
    revised_revision_id VARCHAR(64),
    opened_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_comparison_recent PRIMARY KEY (user_key, pair_key),
    INDEX ix_oo_comparison_recent_time (user_key, opened_at DESC, pair_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
