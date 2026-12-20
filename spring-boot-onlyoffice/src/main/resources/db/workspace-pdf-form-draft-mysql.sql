-- 在工作台专用 MySQL 库执行，个人草稿与提交记录均使用 InnoDB 事务。作者 WangYunL，2026-12-19。
CREATE TABLE IF NOT EXISTS oo_pdf_form_draft (
    user_key VARCHAR(64) NOT NULL,
    source_id VARCHAR(36) NOT NULL,
    source_digest VARCHAR(64) NOT NULL,
    revision VARCHAR(32) NOT NULL,
    updated_at BIGINT NOT NULL,
    field_json MEDIUMTEXT NOT NULL,
    CONSTRAINT pk_oo_pdf_form_draft PRIMARY KEY (user_key, source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
