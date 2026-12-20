-- 在工作台应用库执行，可重复运行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_library_saved_view (
    user_key VARCHAR(64) NOT NULL,
    view_id VARCHAR(36) NOT NULL,
    view_name VARCHAR(48) NOT NULL,
    name_key VARCHAR(64) NOT NULL,
    settings_json VARCHAR(2000) NOT NULL,
    CONSTRAINT pk_oo_library_saved_view PRIMARY KEY (user_key, view_id),
    CONSTRAINT uq_oo_library_saved_view UNIQUE (user_key, name_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
