-- 在应用专用 schema 执行一次，字段长度按字符计算。作者 WangYunL
CREATE TABLE oo_document_share (
    share_id VARCHAR2(36 CHAR) NOT NULL,
    token_hash VARCHAR2(64 CHAR) NOT NULL,
    user_key VARCHAR2(64 CHAR) NOT NULL,
    document_id VARCHAR2(36 CHAR) NOT NULL,
    display_name VARCHAR2(200 CHAR) NOT NULL,
    watermark_text VARCHAR2(48 CHAR) NOT NULL,
    download_allowed NUMBER(1, 0) NOT NULL,
    created_at NUMBER(19, 0) NOT NULL,
    expires_at NUMBER(19, 0) NOT NULL,
    revoked_at NUMBER(19, 0),
    access_code_hash VARCHAR2(64 CHAR),
    CONSTRAINT pk_oo_document_share PRIMARY KEY (share_id),
    CONSTRAINT uk_oo_document_share_token UNIQUE (token_hash)
);
CREATE INDEX ix_oo_share_owner ON oo_document_share (user_key, created_at, share_id);
CREATE INDEX ix_oo_share_expiry ON oo_document_share (expires_at, revoked_at);
