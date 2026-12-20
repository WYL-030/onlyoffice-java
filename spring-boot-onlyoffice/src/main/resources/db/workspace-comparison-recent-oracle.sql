-- 在工作台应用 schema 通过 SQL*Plus、SQLcl 或支持斜线结束块的客户端运行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_comparison_recent (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        pair_key VARCHAR2(64 CHAR) NOT NULL,
        original_file_id VARCHAR2(36 CHAR) NOT NULL,
        original_revision_id VARCHAR2(64 CHAR),
        revised_file_id VARCHAR2(36 CHAR) NOT NULL,
        revised_revision_id VARCHAR2(64 CHAR),
        opened_at NUMBER(19) NOT NULL,
        CONSTRAINT pk_oo_comparison_recent PRIMARY KEY (user_key, pair_key)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'CREATE INDEX ix_oo_comparison_recent_time ON oo_comparison_recent (user_key, opened_at DESC, pair_key)';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
