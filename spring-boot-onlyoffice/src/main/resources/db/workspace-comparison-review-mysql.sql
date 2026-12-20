-- 在工作台数据库执行一次，与其他个人记录使用同一数据源。作者 WangYunL
CREATE TABLE oo_comparison_review (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    change_id VARCHAR(24) NOT NULL,
    CONSTRAINT pk_oo_comparison_review PRIMARY KEY (user_key, pair_key, change_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
