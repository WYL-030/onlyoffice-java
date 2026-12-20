-- 使用 SQL*Plus 或支持斜线结束 PL/SQL 块的客户端。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_lib_folder (
        folder_id VARCHAR2(36 CHAR) NOT NULL,
        parent_id VARCHAR2(36 CHAR) NOT NULL,
        folder_name VARCHAR2(80 CHAR) NOT NULL,
        name_key VARCHAR2(64 CHAR) NOT NULL,
        updated_at NUMBER(19) NOT NULL,
        CONSTRAINT pk_oo_lib_folder PRIMARY KEY (folder_id),
        CONSTRAINT uq_oo_lib_folder_name UNIQUE (parent_id, name_key),
        CONSTRAINT fk_oo_lib_folder_parent FOREIGN KEY (parent_id) REFERENCES oo_lib_folder (folder_id)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/

MERGE INTO oo_lib_folder target
USING (SELECT 'root' AS folder_id FROM dual) seed
ON (target.folder_id = seed.folder_id)
WHEN NOT MATCHED THEN INSERT (folder_id, parent_id, folder_name, name_key, updated_at)
VALUES ('root', 'root', 'Root', 'root', 0);

BEGIN
    EXECUTE IMMEDIATE 'CREATE TABLE oo_lib_file_loc (
        document_id VARCHAR2(36 CHAR) NOT NULL,
        folder_id VARCHAR2(36 CHAR) NOT NULL,
        CONSTRAINT pk_oo_lib_file_loc PRIMARY KEY (document_id),
        CONSTRAINT fk_oo_lib_file_folder FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id)
    )';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'CREATE INDEX ix_oo_lib_loc_folder ON oo_lib_file_loc (folder_id)';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -955 THEN RAISE; END IF;
END;
/
COMMIT;
