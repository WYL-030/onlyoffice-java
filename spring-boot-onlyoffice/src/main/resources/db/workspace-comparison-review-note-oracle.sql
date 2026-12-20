-- 在工作台应用 schema 中通过 SQL*Plus 或 SQLcl 运行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_comparison_review_note (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        pair_key VARCHAR2(64 CHAR) NOT NULL,
        change_id VARCHAR2(24 CHAR) NOT NULL,
        note_body VARCHAR2(1000 CHAR) NOT NULL,
        note_version VARCHAR2(36 CHAR) NOT NULL,
        CONSTRAINT pk_oo_compare_review_note PRIMARY KEY (user_key, pair_key, change_id)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
