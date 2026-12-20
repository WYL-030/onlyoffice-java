-- 固定用户与目录的收藏关系，实际目录移除时清理收藏。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_lib_folder_fav (
    user_key VARCHAR(64) NOT NULL,
    folder_id VARCHAR(36) NOT NULL,
    favored_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_lib_folder_fav PRIMARY KEY (user_key, folder_id),
    CONSTRAINT fk_oo_lib_folder_fav FOREIGN KEY (folder_id) REFERENCES oo_lib_folder (folder_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS ix_oo_lib_folder_fav_folder ON oo_lib_folder_fav (folder_id);
