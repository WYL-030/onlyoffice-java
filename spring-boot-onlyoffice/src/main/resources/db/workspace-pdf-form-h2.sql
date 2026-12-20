-- 提交的 PDF 和表单字段一起持久化。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_pdf_form_submission (
    form_key VARCHAR(32) PRIMARY KEY,
    ticket_hash VARCHAR(64) NOT NULL,
    user_key VARCHAR(64) NOT NULL,
    source_id VARCHAR(36) NOT NULL,
    form_name VARCHAR(200) NOT NULL,
    field_json CLOB NOT NULL,
    pdf_content BLOB NOT NULL,
    submitted_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_oo_form_owner ON oo_pdf_form_submission (user_key, submitted_at, form_key);
