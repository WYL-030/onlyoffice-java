-- Excel 对照筛选预设按账号保存。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_workbook_filter_preset (
    user_key VARCHAR(64) NOT NULL,
    preset_key VARCHAR(64) NOT NULL,
    preset_name VARCHAR(48) NOT NULL,
    settings_json CLOB NOT NULL,
    saved_at BIGINT NOT NULL,
    CONSTRAINT pk_oo_wb_filter_preset PRIMARY KEY (user_key, preset_key)
);
