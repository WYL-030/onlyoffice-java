-- 在应用专用 schema 执行一次。作者 WangYunL
CREATE TABLE oo_document_template (
    template_id VARCHAR2(36 CHAR) NOT NULL,
    user_key VARCHAR2(64 CHAR) NOT NULL,
    template_name VARCHAR2(200 CHAR) NOT NULL,
    file_type VARCHAR2(4 CHAR) NOT NULL,
    byte_size NUMBER(19, 0) NOT NULL,
    created_at NUMBER(19, 0) NOT NULL,
    template_content BLOB NOT NULL,
    CONSTRAINT pk_oo_document_template PRIMARY KEY (template_id)
);
CREATE INDEX ix_oo_template_owner ON oo_document_template (user_key, created_at, template_id);
