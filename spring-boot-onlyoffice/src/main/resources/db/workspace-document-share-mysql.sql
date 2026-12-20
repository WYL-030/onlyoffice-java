-- 在应用专用库执行一次，分享 PDF 文件存放于工作台数据目录。作者 WangYunL
CREATE TABLE oo_document_share (
    share_id VARCHAR(36) PRIMARY KEY,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    watermark_text VARCHAR(48) NOT NULL,
    download_allowed SMALLINT NOT NULL,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    revoked_at BIGINT,
    access_code_hash VARCHAR(64),
    INDEX ix_oo_share_owner (user_key, created_at, share_id),
    INDEX ix_oo_share_expiry (expires_at, revoked_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
