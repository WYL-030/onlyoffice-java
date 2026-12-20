import { workbookChangeRectangles } from './workbookComparisonArea.js';

function columnName(number) {
    let label = '';
    for (let column = number; column > 0; column = Math.floor((column - 1) / 26)) {
        label = String.fromCharCode(65 + (column - 1) % 26) + label;
    }
    return label + ' 列';
}

/** 每条差异只归入一个组；多列范围、跨表设置和整条记录单独汇总。@author WangYunL */
export function workbookDifferenceGroup(row, sheet, recordMode) {
    if (recordMode) {
        if (row.record?.field) return { key: 'field:' + row.record.field, label: row.record.field };
        return row.record ? { key: 'record', label: '整条记录' } : { key: 'structure', label: '结构或设置' };
    }
    if (sheet?.workbookScope) return { key: 'workbook', label: '工作簿级或跨表' };
    const areas = ['original', 'revised'].flatMap(side => workbookChangeRectangles(row, sheet, side));
    if (!areas.length) return { key: 'structure', label: '无列地址的设置' };
    const column = areas[0].left;
    return areas.every(area => area.left === column && area.right === column)
        ? { key: 'column:' + column, label: columnName(column) }
        : { key: 'range', label: '多列范围' };
}

export function workbookDifferenceGroupCounts(rows, groupFor, sheetLabel) {
    const groups = new Map();
    for (const row of rows) {
        const group = groupFor(row);
        if (!group) continue;
        const key = JSON.stringify([row.sheetId, group.key]);
        if (!groups.has(key)) {
            groups.set(key, { key, sheet: row.sheetId, sheetName: sheetLabel(row.sheetId), group, count: 0 });
        }
        groups.get(key).count++;
    }
    return [...groups.values()].sort((a, b) => b.count - a.count || a.sheet - b.sheet || a.group.label.localeCompare(b.group.label));
}
