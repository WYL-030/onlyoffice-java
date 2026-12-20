-- 在工作台应用库用支持斜线结束 PL/SQL 块的客户端执行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_library_saved_view (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        view_id VARCHAR2(36 CHAR) NOT NULL,
        view_name VARCHAR2(48 CHAR) NOT NULL,
        name_key VARCHAR2(64 CHAR) NOT NULL,
        settings_json VARCHAR2(2000 CHAR) NOT NULL,
        CONSTRAINT pk_oo_library_saved_view PRIMARY KEY (user_key, view_id),
        CONSTRAINT uq_oo_library_saved_view UNIQUE (user_key, name_key)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
