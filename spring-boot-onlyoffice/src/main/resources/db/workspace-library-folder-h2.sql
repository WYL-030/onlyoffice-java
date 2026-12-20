-- 共享文件夹只保存目录和文件标识，文件正文继续由文档库持有。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_lib_folder (
    folder_id VARCHAR(36) NOT NULL,
    parent_id VARCHAR(36) NOT NULL,
    folder_name VARCHAR(80) NOT NULL,
    name_key VARCHAR(64) NOT NULL,
    updated_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_lib_folder PRIMARY KEY (folder_id),
    CONSTRAINT uq_oo_lib_folder_name UNIQUE (parent_id, name_key),
    CONSTRAINT fk_oo_lib_folder_parent FOREIGN KEY (parent_id) REFERENCES oo_lib_folder (folder_id)
);

INSERT INTO oo_lib_folder (folder_id, parent_id, folder_name, name_key, updated_at)
SELECT 'root', 'root', 'Root', 'root', 0 WHERE NOT EXISTS (SELECT 1 FROM oo_lib_folder WHERE folder_id = 'root');

CREATE TABLE IF NOT EXISTS oo_lib_file_loc (
    document_id VARCHAR(36) NOT NULL,
    folder_id VARCHAR(36) NOT NULL,
    CONSTRAINT pk_oo_lib_file_loc PRIMARY KEY (document_id),
    CONSTRAINT fk_oo_lib_file_folder FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id)
);

CREATE INDEX IF NOT EXISTS ix_oo_lib_loc_folder ON oo_lib_file_loc (folder_id);
