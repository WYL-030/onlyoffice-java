-- 在工作台应用库执行，可重复运行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_workbook_filter_preset (
    user_key VARCHAR(64) NOT NULL,
    preset_key VARCHAR(64) NOT NULL,
    preset_name VARCHAR(48) NOT NULL,
    settings_json MEDIUMTEXT NOT NULL,
    saved_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_wb_filter_preset PRIMARY KEY (user_key, preset_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
