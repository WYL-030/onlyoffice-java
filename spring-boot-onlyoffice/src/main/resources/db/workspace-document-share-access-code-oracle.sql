-- 已建表的 Oracle 环境在升级前执行一次。旧链接的口令摘要保持为空。作者 WangYunL
ALTER TABLE oo_document_share ADD (access_code_hash VARCHAR2(64 CHAR));
