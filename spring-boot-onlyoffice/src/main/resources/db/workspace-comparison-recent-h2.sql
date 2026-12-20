-- 按用户保存 Word 比较的左右标识、可选归档摘要和最近打开时间。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_comparison_recent (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    original_file_id VARCHAR(36) NOT NULL,
    original_revision_id VARCHAR(64),
    revised_file_id VARCHAR(36) NOT NULL,
    revised_revision_id VARCHAR(64),
    opened_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_comparison_recent PRIMARY KEY (user_key, pair_key)
);

CREATE INDEX IF NOT EXISTS ix_oo_comparison_recent_time ON oo_comparison_recent (user_key, opened_at DESC, pair_key);
