-- 通用 PDF 表单个人草稿。每个账号对每份源文件保留一条草稿。作者 WangYunL，2026-12-19。
CREATE TABLE IF NOT EXISTS oo_pdf_form_draft (
    user_key VARCHAR(64) NOT NULL,
    source_id VARCHAR(36) NOT NULL,
    source_digest VARCHAR(64) NOT NULL,
    revision VARCHAR(32) NOT NULL,
    updated_at BIGINT NOT NULL,
    field_json CLOB NOT NULL,
    CONSTRAINT pk_oo_pdf_form_draft PRIMARY KEY (user_key, source_id)
);
