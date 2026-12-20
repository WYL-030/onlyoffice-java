-- 在工作台数据库执行一次。名称唯一性使用服务端归一化后的摘要。作者 WangYunL
CREATE TABLE oo_document_tag (
    user_key VARCHAR(64) NOT NULL,
    tag_id VARCHAR(36) NOT NULL,
    tag_name VARCHAR(64) NOT NULL,
    name_key VARCHAR(64) NOT NULL,
    tag_color VARCHAR(12) NOT NULL,
    CONSTRAINT pk_oo_document_tag PRIMARY KEY (user_key, tag_id),
    CONSTRAINT uq_oo_tag_owner_name UNIQUE (user_key, name_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE oo_doc_tag_link (
    user_key VARCHAR(64) NOT NULL,
    tag_id VARCHAR(36) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    CONSTRAINT pk_oo_doc_tag_link PRIMARY KEY (user_key, tag_id, document_id),
    CONSTRAINT fk_oo_doc_tag_owner FOREIGN KEY (user_key, tag_id)
        REFERENCES oo_document_tag (user_key, tag_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
