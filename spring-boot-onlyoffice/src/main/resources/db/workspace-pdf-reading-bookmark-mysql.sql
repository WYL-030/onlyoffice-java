-- 在应用专用数据库执行一次。作者 WangYunL
CREATE TABLE oo_pdf_reading_bookmark (
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    document_revision VARCHAR(40) NOT NULL,
    page_number INT NOT NULL,
    label VARCHAR(80) NOT NULL,
    PRIMARY KEY (user_key, document_id, document_revision, page_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
