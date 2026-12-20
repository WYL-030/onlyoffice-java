/** 配对设置与直达链接共用表名长度及一对一校验。@author WangYunL */
export function normalizeWorkbookSheetPairs(value) {
    const validName = name => typeof name === 'string' && name.length > 0 && name.length <= 31;
    if (!Array.isArray(value) || value.length > 80
        || !value.every(pair => validName(pair?.original) && validName(pair?.revised))) return null;
    for (const side of ['original', 'revised']) {
        if (new Set(value.map(pair => pair[side].toLowerCase())).size !== value.length) return null;
    }
    return value.map(({ original, revised }) => ({ original, revised }));
}

export const workbookSheetPairPresetMaxBytes = 64 * 1024;

/** 设置文件只保存两侧表名与范围开关，可在不同工作簿之间复用。@author WangYunL */
export function parseWorkbookSheetPairPreset(text) {
    try {
        const { version, sheetPairs, selectedSheetsOnly } = JSON.parse(text.replace(/^\uFEFF/, ''));
        if (version !== 1 || typeof selectedSheetsOnly !== 'boolean') return null;
        const pairs = normalizeWorkbookSheetPairs(sheetPairs);
        return pairs?.length ? { sheetPairs: pairs, selectedSheetsOnly } : null;
    } catch {
        return null;
    }
}
