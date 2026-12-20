-- 在 MySQL 工作台数据库中执行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_pdf_comparison_position (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    page_pair VARCHAR(24) NOT NULL,
    CONSTRAINT pk_oo_pdf_comparison_pos PRIMARY KEY (user_key, pair_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
