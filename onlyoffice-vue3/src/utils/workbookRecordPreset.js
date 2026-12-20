export const maxWorkbookRow = 1048576;
export const workbookRecordPresetMaxBytes = 512 * 1024;

function boundedText(value, limit) { return typeof value === 'string' && value.length > 0 && value.length <= limit; }

function recordRange(value) {
    if (!boundedText(value?.sheet, 31)) return null;
    const { sheet, headerRow, lastRow } = value;
    if (!Number.isInteger(headerRow) || headerRow < 1 || headerRow >= maxWorkbookRow) return null;
    if (lastRow !== null && (!Number.isInteger(lastRow) || lastRow <= headerRow || lastRow > maxWorkbookRow)) return null;
    return { sheet, headerRow, lastRow };
}

/** 链接和复用文件共用服务端支持的编号匹配设置范围。@author WangYunL */
export function normalizeWorkbookRecordSettings(value) {
    const original = recordRange(value?.original);
    const revised = recordRange(value?.revised);
    const keyFields = value?.keyFields;
    const ignoreKeyCase = value?.ignoreKeyCase;
    const matchNumericText = value?.matchNumericText;
    const compareFields = value?.compareFields;
    if (!original || !revised || !Array.isArray(keyFields) || keyFields.length < 1 || keyFields.length > 3
        || !keyFields.every(field => boundedText(field, 160)) || new Set(keyFields).size !== keyFields.length
        || (ignoreKeyCase !== undefined && typeof ignoreKeyCase !== 'boolean')
        || (matchNumericText !== undefined && typeof matchNumericText !== 'boolean')) return null;
    if (compareFields !== undefined && (!Array.isArray(compareFields) || !compareFields.length || compareFields.length > 512
        || !compareFields.every(field => boundedText(field, 160)) || new Set(compareFields).size !== compareFields.length)) return null;
    return { original, revised, keyFields: [...keyFields], ...(ignoreKeyCase ? { ignoreKeyCase: true } : {}),
        ...(matchNumericText ? { matchNumericText: true } : {}),
        ...(compareFields ? { compareFields: [...compareFields] } : {}) };
}

export function parseWorkbookRecordPreset(text) {
    if (typeof text !== 'string' || text.length > workbookRecordPresetMaxBytes) return null;
    try {
        const { version, records } = JSON.parse(text.replace(/^\uFEFF/, ''));
        return version === 1 ? normalizeWorkbookRecordSettings(records) : null;
    } catch {
        return null;
    }
}
