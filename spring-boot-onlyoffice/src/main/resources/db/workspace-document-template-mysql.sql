-- 在应用专用库执行一次。个人模板与活动表使用同一连接。作者 WangYunL
CREATE TABLE oo_document_template (
    template_id VARCHAR(36) PRIMARY KEY,
    user_key VARCHAR(64) NOT NULL,
    template_name VARCHAR(200) NOT NULL,
    file_type VARCHAR(4) NOT NULL,
    byte_size BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    template_content LONGBLOB NOT NULL,
    INDEX ix_oo_template_owner (user_key, created_at, template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
