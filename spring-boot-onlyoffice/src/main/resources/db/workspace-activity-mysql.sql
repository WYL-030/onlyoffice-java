-- 在应用专用 MySQL 8 schema 执行一次。@author WangYunL
CREATE TABLE oo_document_activity (
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    favorite SMALLINT NOT NULL DEFAULT 0 CHECK (favorite IN (0, 1)),
    opened_at BIGINT,
    CONSTRAINT pk_oo_document_activity PRIMARY KEY (user_key, document_id),
    INDEX ix_oo_activity_recent (user_key, opened_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
