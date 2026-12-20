-- 在应用专用 MySQL 库执行一次。作者 WangYunL
CREATE TABLE oo_pdf_form_submission (
    form_key VARCHAR(32) PRIMARY KEY,
    ticket_hash VARCHAR(64) NOT NULL,
    user_key VARCHAR(64) NOT NULL,
    source_id VARCHAR(36) NOT NULL,
    form_name VARCHAR(200) NOT NULL,
    field_json LONGTEXT NOT NULL,
    pdf_content LONGBLOB NOT NULL,
    submitted_at BIGINT NOT NULL,
    INDEX ix_oo_form_owner (user_key, submitted_at, form_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
