-- 在应用专用 Oracle schema 执行一次。作者 WangYunL
CREATE TABLE oo_pdf_form_submission (
    form_key VARCHAR2(32 CHAR) NOT NULL,
    ticket_hash VARCHAR2(64 CHAR) NOT NULL,
    user_key VARCHAR2(64 CHAR) NOT NULL,
    source_id VARCHAR2(36 CHAR) NOT NULL,
    form_name VARCHAR2(200 CHAR) NOT NULL,
    field_json CLOB NOT NULL,
    pdf_content BLOB NOT NULL,
    submitted_at NUMBER(19, 0) NOT NULL,
    CONSTRAINT pk_oo_pdf_form_submission PRIMARY KEY (form_key)
);
CREATE INDEX ix_oo_form_owner ON oo_pdf_form_submission (user_key, submitted_at, form_key);
