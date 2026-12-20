-- 在工作台应用库执行。共享目录的写操作以根记录作为事务锁。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_lib_folder (
    folder_id VARCHAR(36) NOT NULL,
    parent_id VARCHAR(36) NOT NULL,
    folder_name VARCHAR(80) NOT NULL,
    name_key VARCHAR(64) NOT NULL,
    updated_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_lib_folder PRIMARY KEY (folder_id),
    CONSTRAINT uq_oo_lib_folder_name UNIQUE (parent_id, name_key),
    CONSTRAINT fk_oo_lib_folder_parent FOREIGN KEY (parent_id) REFERENCES oo_lib_folder (folder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

INSERT INTO oo_lib_folder (folder_id, parent_id, folder_name, name_key, updated_at)
SELECT 'root', 'root', 'Root', 'root', 0 WHERE NOT EXISTS (SELECT 1 FROM oo_lib_folder WHERE folder_id = 'root');

CREATE TABLE IF NOT EXISTS oo_lib_file_loc (
    document_id VARCHAR(36) NOT NULL,
    folder_id VARCHAR(36) NOT NULL,
    CONSTRAINT pk_oo_lib_file_loc PRIMARY KEY (document_id),
    CONSTRAINT fk_oo_lib_file_folder FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id),
    INDEX ix_oo_lib_loc_folder (folder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
