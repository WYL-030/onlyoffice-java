-- 已建表的 MySQL 环境在升级前执行一次。旧链接的口令摘要保持为空。作者 WangYunL
ALTER TABLE oo_document_share ADD COLUMN access_code_hash VARCHAR(64) NULL;
