-- 在工作台 Oracle schema 用 SQL*Plus 或 SQLcl 执行，可重复安装。作者 WangYunL，2026-12-19。
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_pdf_form_draft (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        source_id VARCHAR2(36 CHAR) NOT NULL,
        source_digest VARCHAR2(64 CHAR) NOT NULL,
        revision VARCHAR2(32 CHAR) NOT NULL,
        updated_at NUMBER(19, 0) NOT NULL,
        field_json CLOB NOT NULL,
        CONSTRAINT pk_oo_pdf_form_draft PRIMARY KEY (user_key, source_id)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
