-- 在 Oracle 工作台 schema 中执行一次。作者 WangYunL
CREATE TABLE oo_pdf_comparison_position (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    pair_key VARCHAR2(64 CHAR) NOT NULL,
    page_pair VARCHAR2(24 CHAR) NOT NULL,
    CONSTRAINT pk_oo_pdf_comparison_pos PRIMARY KEY (user_key, pair_key)
);
