-- 个人模板的元数据和 Office 内容一起保存。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_document_template (
    template_id VARCHAR(36) PRIMARY KEY,
    user_key VARCHAR(64) NOT NULL,
    template_name VARCHAR(200) NOT NULL,
    file_type VARCHAR(4) NOT NULL,
    byte_size BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    template_content BLOB NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_oo_template_owner ON oo_document_template (user_key, created_at, template_id);
