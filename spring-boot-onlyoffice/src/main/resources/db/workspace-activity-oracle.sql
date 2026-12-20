-- 在应用专用 Oracle 19c schema 执行一次。@author WangYunL
CREATE TABLE oo_document_activity (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    document_id VARCHAR2(36 CHAR) NOT NULL,
    favorite NUMBER(1) DEFAULT 0 NOT NULL CHECK (favorite IN (0, 1)),
    opened_at NUMBER(19),
    CONSTRAINT pk_oo_document_activity PRIMARY KEY (user_key, document_id)
);
CREATE INDEX ix_oo_activity_recent ON oo_document_activity (user_key, opened_at);
