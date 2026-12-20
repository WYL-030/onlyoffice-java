-- 记录已授权 Word 差异的个人备注和编辑版本。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_comparison_review_note (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    change_id VARCHAR(24) NOT NULL,
    note_body VARCHAR(1000) NOT NULL,
    note_version VARCHAR(36) NOT NULL,
    CONSTRAINT pk_oo_compare_review_note PRIMARY KEY (user_key, pair_key, change_id)
);
