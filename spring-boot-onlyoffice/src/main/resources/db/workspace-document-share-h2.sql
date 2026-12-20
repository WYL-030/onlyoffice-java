-- 普通文档的链接管理，链接凭证只保留摘要。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_document_share (
    share_id VARCHAR(36) PRIMARY KEY,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    watermark_text VARCHAR(48) NOT NULL,
    download_allowed SMALLINT NOT NULL,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    revoked_at BIGINT
);
-- 自动兼容已经存在的分享记录，空值表示无需口令。作者 WangYunL
ALTER TABLE oo_document_share ADD COLUMN IF NOT EXISTS access_code_hash VARCHAR(64);
CREATE INDEX IF NOT EXISTS ix_oo_share_owner ON oo_document_share (user_key, created_at, share_id);
CREATE INDEX IF NOT EXISTS ix_oo_share_expiry ON oo_document_share (expires_at, revoked_at);
