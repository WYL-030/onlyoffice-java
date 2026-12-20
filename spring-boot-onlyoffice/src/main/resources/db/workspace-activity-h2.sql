-- 文件库个人收藏与最近打开。@author WangYunL
CREATE TABLE IF NOT EXISTS oo_document_activity (
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    favorite SMALLINT DEFAULT 0 NOT NULL CHECK (favorite IN (0, 1)),
    opened_at BIGINT,
    CONSTRAINT pk_oo_document_activity PRIMARY KEY (user_key, document_id)
);
CREATE INDEX IF NOT EXISTS ix_oo_activity_recent ON oo_document_activity (user_key, opened_at);
