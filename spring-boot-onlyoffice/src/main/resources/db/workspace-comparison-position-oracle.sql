-- 在已包含最近比较表的工作台 schema 中通过 SQL*Plus 或 SQLcl 运行。作者 WangYunL
BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE oo_comparison_recent ADD (position_change_id VARCHAR2(24 CHAR))';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -1430 THEN RAISE; END IF;
END;
/

BEGIN
    EXECUTE IMMEDIATE 'ALTER TABLE oo_comparison_recent ADD (position_fingerprint VARCHAR2(64 CHAR))';
EXCEPTION WHEN OTHERS THEN
    IF SQLCODE != -1430 THEN RAISE; END IF;
END;
/
