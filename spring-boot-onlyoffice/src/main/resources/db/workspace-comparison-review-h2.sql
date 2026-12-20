-- 个人核对状态只记录比较指纹与差异序号。作者 WangYunL
CREATE TABLE IF NOT EXISTS oo_comparison_review (
    user_key VARCHAR(64) NOT NULL,
    pair_key VARCHAR(64) NOT NULL,
    change_id VARCHAR(24) NOT NULL,
    CONSTRAINT pk_oo_comparison_review PRIMARY KEY (user_key, pair_key, change_id)
);
