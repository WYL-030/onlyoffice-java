-- 普通 PDF 的个人物理页书签。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_pdf_reading_bookmark (
    user_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(36) NOT NULL,
    document_revision VARCHAR(40) NOT NULL,
    page_number INTEGER NOT NULL,
    label VARCHAR(80) NOT NULL,
    PRIMARY KEY (user_key, document_id, document_revision, page_number)
);
