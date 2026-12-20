-- 在工作台 schema 执行一次，文件正文由原文件库继续持有。作者 WangYunL
CREATE TABLE oo_document_tag (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    tag_id VARCHAR2(36 CHAR) NOT NULL,
    tag_name VARCHAR2(64 CHAR) NOT NULL,
    name_key VARCHAR2(64 CHAR) NOT NULL,
    tag_color VARCHAR2(12 CHAR) NOT NULL,
    CONSTRAINT pk_oo_document_tag PRIMARY KEY (user_key, tag_id),
    CONSTRAINT uq_oo_tag_owner_name UNIQUE (user_key, name_key)
);

CREATE TABLE oo_doc_tag_link (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    tag_id VARCHAR2(36 CHAR) NOT NULL,
    document_id VARCHAR2(36 CHAR) NOT NULL,
    CONSTRAINT pk_oo_doc_tag_link PRIMARY KEY (user_key, tag_id, document_id),
    CONSTRAINT fk_oo_doc_tag_owner FOREIGN KEY (user_key, tag_id)
        REFERENCES oo_document_tag (user_key, tag_id) ON DELETE CASCADE
);
