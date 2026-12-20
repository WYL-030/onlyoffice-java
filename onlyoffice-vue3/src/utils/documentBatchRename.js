const maximumNameLength = 200;
const unsafeName = /[\\/:*?"<>|\p{Cc}\p{Cs}]/u;
const reservedStem = /^(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?: *\..*)?$/iu;
// 控制字符另行校验，合法名称只需对齐服务端的普通空格裁剪。@author WangYunL
const trimName = text => text.replace(/^ +| +$/gu, '');

/** 起始编号使用整数，文件序号在其基础上按选择顺序递增。@author WangYunL */
export function validDocumentRenameStart(value) {
    const start = Number(value);
    return Number.isInteger(start) && start >= 1 && start <= 999999;
}

/** 与文件管理接口保持相同的完整文件名和扩展名规则。@author WangYunL */
export function previewDocumentRename(file, rule, index) {
    const split = file.name.lastIndexOf('.');
    const extension = file.name.slice(split);
    const stem = file.name.slice(0, split);
    const result = { id: file.id, before: file.name, name: file.name, status: 'unchanged' };
    let candidate;
    if (rule.mode === 'replace') {
        if (!rule.search || !stem.includes(rule.search)) return result;
        candidate = stem.split(rule.search).join(rule.replacement);
    } else if (rule.mode === 'affix') {
        if (!rule.prefix && !rule.suffix) return result;
        candidate = rule.prefix + stem + rule.suffix;
    } else {
        if (!validDocumentRenameStart(rule.start)) return result;
        candidate = String(Number(rule.start) + index).padStart(3, '0') + ' - ' + stem;
    }
    const next = trimName(candidate);
    result.name = next + extension;
    if (unsafeName.test(candidate) || !next || next.endsWith('.') || reservedStem.test(next) ||
        result.name.length > maximumNameLength) {
        result.status = 'invalid';
    } else if (result.name !== result.before) {
        result.status = 'ready';
    }
    return result;
}
