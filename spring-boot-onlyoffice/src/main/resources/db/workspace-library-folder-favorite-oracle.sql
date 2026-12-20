-- 先安装共享目录表，再用 SQL*Plus 或支持斜线结束 PL/SQL 块的客户端执行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_lib_folder_fav (
        user_key VARCHAR2(64 CHAR) NOT NULL,
        folder_id VARCHAR2(36 CHAR) NOT NULL,
        favored_at NUMBER(19) NOT NULL,
        CONSTRAINT pk_oo_lib_folder_fav PRIMARY KEY (user_key, folder_id),
        CONSTRAINT fk_oo_lib_folder_fav FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id) ON DELETE CASCADE
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'CREATE INDEX ix_oo_lib_folder_fav_folder ON oo_lib_folder_fav (folder_id)';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
