-- 在工作台应用 schema 通过 SQL*Plus 或 SQLcl 执行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_workbook_print_preset (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        document_id VARCHAR2(36 CHAR) NOT NULL,
        preset_key VARCHAR2(64 CHAR) NOT NULL,
        preset_name VARCHAR2(48 CHAR) NOT NULL,
        settings_json VARCHAR2(4000 BYTE) NOT NULL,
        saved_at NUMBER(19) NOT NULL,
        CONSTRAINT pk_oo_wb_print_preset PRIMARY KEY (user_key, document_id, preset_key)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
