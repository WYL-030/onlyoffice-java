-- 在工作台 schema 执行一次。作者 WangYunL
CREATE TABLE oo_comparison_review (
    user_key VARCHAR2(64 CHAR) NOT NULL,
    pair_key VARCHAR2(64 CHAR) NOT NULL,
    change_id VARCHAR2(24 CHAR) NOT NULL,
    CONSTRAINT pk_oo_comparison_review PRIMARY KEY (user_key, pair_key, change_id)
);
