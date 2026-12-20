import { parseWorkbookArea } from './workbookComparisonArea.js';
import { readWorkbookThreshold } from './workbookNumericChange.js';

export const workbookFilterPresetMaxBytes = 64 * 1024;
/** 搜索范围随筛选设置保存，旧预设沿用全部范围。@author WangYunL */
export const workbookSearchScopes = { all: '全部范围', content: '内容', formula: '公式', location: '工作表与位置', record: '记录编号' };

function readSheet(value) {
    if (value === null) return null;
    const { workbookScope, original, revised } = value ?? {};
    const validName = name => typeof name === 'string' && name.length <= 31 && name.length > 0;
    if (workbookScope === true && original === null && revised === null) return { workbookScope, original, revised };
    if (workbookScope === false && (original === null || validName(original)) && (revised === null || validName(revised))
        && (original !== null || revised !== null)) return { workbookScope, original, revised };
    throw new Error('筛选预设的工作表范围无效。');
}

function readArea(value) {
    if (value === null) return null;
    const { label, side } = value ?? {};
    const area = typeof label === 'string' && label.length <= 40 ? parseWorkbookArea(label) : null;
    if (!area || !['either', 'original', 'revised'].includes(side)) throw new Error('筛选预设的区域条件无效。');
    return { area, label: label.trim().toUpperCase().replace(/\s*:\s*/g, ':'), side };
}

function readNumeric(value) {
    if (value === null) return null;
    const { label, direction, unit } = value ?? {};
    const threshold = typeof label === 'string' && label.length <= 40 ? readWorkbookThreshold(label) : null;
    if (!threshold || !['either', 'increase', 'decrease'].includes(direction) || !['value', 'percent'].includes(unit)) {
        throw new Error('筛选预设的数值条件无效。');
    }
    return { threshold, label: label.trim(), direction, unit };
}

/** 只接受版本化的筛选说明，坐标和数值门槛由当前筛选逻辑重新解析。@author WangYunL */
export function parseWorkbookFilterPreset(text) {
    return normalizeWorkbookFilterPreset(JSON.parse(text.replace(/^\uFEFF/, '')));
}

export function normalizeWorkbookFilterPreset(preset) {
    const { version, filters } = preset ?? {};
    if (version !== 1 || !filters || typeof filters !== 'object') throw new Error('筛选预设格式无效。');
    const { sheet, kind, order, query, area, numeric, group, searchScope = 'all' } = filters;
    if (typeof kind !== 'string' || !/^[a-z-]{0,48}$/.test(kind) || typeof query !== 'string' || query.length > 200
        || !['source', 'absolute', 'descending', 'ascending'].includes(order)
        || typeof searchScope !== 'string' || !Object.hasOwn(workbookSearchScopes, searchScope)
        || (group !== null && (typeof group?.recordMode !== 'boolean' || typeof group?.key !== 'string'
            || !group.key.length || group.key.length > 32773))) {
        throw new Error('筛选预设的类型、排序、关键词或分组无效。');
    }
    return { sheet: readSheet(sheet), kind, order, query, searchScope, area: readArea(area), numeric: readNumeric(numeric), group };
}

/** 保存两侧表名，不依赖结果内部的临时序号。@author WangYunL */
export function workbookFilterSheet(sheet) {
    return sheet ? {
        workbookScope: Boolean(sheet.workbookScope), original: sheet.originalName ?? null, revised: sheet.revisedName ?? null
    } : null;
}

export function matchesWorkbookFilterSheet(value, sheet) {
    const current = workbookFilterSheet(sheet);
    return current.workbookScope === value.workbookScope
        && current.original?.toLowerCase() === value.original?.toLowerCase()
        && current.revised?.toLowerCase() === value.revised?.toLowerCase();
}
