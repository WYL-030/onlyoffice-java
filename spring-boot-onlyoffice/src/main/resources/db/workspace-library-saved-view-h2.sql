-- 保存个人常用视图，按账号隔离同名规则。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_library_saved_view (
    user_key VARCHAR(64) NOT NULL,
    view_id VARCHAR(36) NOT NULL,
    view_name VARCHAR(48) NOT NULL,
    name_key VARCHAR(64) NOT NULL,
    settings_json VARCHAR(2000) NOT NULL,
    CONSTRAINT pk_oo_library_saved_view PRIMARY KEY (user_key, view_id),
    CONSTRAINT uq_oo_library_saved_view UNIQUE (user_key, name_key)
);
