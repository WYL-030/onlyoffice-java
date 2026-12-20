-- 在工作台应用库执行，可重复运行。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_workbook_print_preset (
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    preset_key VARCHAR(64) NOT NULL,
    preset_name VARCHAR(48) NOT NULL,
    settings_json VARCHAR(4000) NOT NULL,
    saved_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_wb_print_preset PRIMARY KEY (user_key, document_id, preset_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
