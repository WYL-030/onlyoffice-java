-- PDF 对比续看绑定账号、有序来源和两个文件版本。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_pdf_comparison_position (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    page_pair VARCHAR(24) NOT NULL,
    CONSTRAINT pk_oo_pdf_comparison_pos PRIMARY KEY (user_key, pair_key)
);
