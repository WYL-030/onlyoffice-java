-- 在已安装共享目录表的工作台应用库执行，可重复运行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_lib_folder_fav (
    user_key VARCHAR(64) NOT NULL,
    folder_id VARCHAR(36) NOT NULL,
    favored_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_lib_folder_fav PRIMARY KEY (user_key, folder_id),
    CONSTRAINT fk_oo_lib_folder_fav FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id) ON DELETE CASCADE,
    INDEX ix_oo_lib_folder_fav_folder (folder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
