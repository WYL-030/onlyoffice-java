-- 在应用专用 schema 执行一次。作者 WangYunL
CREATE TABLE oo_pdf_reading_bookmark (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    document_id VARCHAR2(36 CHAR) NOT NULL,
    document_revision VARCHAR2(40 CHAR) NOT NULL,
    page_number NUMBER(10, 0) NOT NULL,
    label VARCHAR2(80 CHAR) NOT NULL,
    CONSTRAINT pk_oo_pdf_reading_bookmark PRIMARY KEY (user_key, document_id, document_revision, page_number)
);
