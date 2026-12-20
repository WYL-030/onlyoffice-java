import { usesOwnSheets } from './workbookCellNavigation.js';

const maxRow = 1048576;
const maxColumn = 16384;
const cell = /^\$?([A-Z]{1,3})\$?([1-9]\d{0,6})$/;
const columns = /^\$?([A-Z]{1,3}):\$?([A-Z]{1,3})$/;
const rows = /^\$?([1-9]\d{0,6}):\$?([1-9]\d{0,6})$/;

function columnNumber(value) {
    return [...value].reduce((total, letter) => total * 26 + letter.charCodeAt(0) - 64, 0);
}

function rectangle(left, top, right, bottom) {
    if (Math.max(left, right) > maxColumn || Math.max(top, bottom) > maxRow) return null;
    return { left: Math.min(left, right), right: Math.max(left, right), top: Math.min(top, bottom), bottom: Math.max(top, bottom) };
}

/** 将内部 A1 地址、行段和列段规范到同一个矩形坐标系。@author WangYunL */
export function parseWorkbookArea(value) {
    if (typeof value !== 'string') return null;
    const normalized = value.trim().toUpperCase().replace(/\s*:\s*/g, ':');
    const columnSpan = columns.exec(normalized);
    if (columnSpan) return rectangle(columnNumber(columnSpan[1]), 1, columnNumber(columnSpan[2]), maxRow);
    const rowSpan = rows.exec(normalized);
    if (rowSpan) return rectangle(1, Number(rowSpan[1]), maxColumn, Number(rowSpan[2]));
    const parts = normalized.split(':');
    if (parts.length > 2) return null;
    const first = cell.exec(parts[0]);
    const last = parts.length === 2 ? cell.exec(parts[1]) : first;
    return first && last ? rectangle(columnNumber(first[1]), Number(first[2]), columnNumber(last[1]), Number(last[2])) : null;
}

/** 仅使用这一侧实际存在的坐标，空侧不借用另一侧的定位锚点。@author WangYunL */
function changeAreas(change, sheet, side) {
    const name = usesOwnSheets(change) ? change.range?.[side + 'Sheet'] : sheet?.[side + 'Name'];
    if (!name) return [];
    if (change.record) {
        const address = change.record[side + 'Address'];
        const wholeRow = /^第 ([1-9]\d{0,6}) 行$/.exec(address || '');
        return [wholeRow ? `${wholeRow[1]}:${wholeRow[1]}` : address];
    }
    if (change.range) return change.range[side + 'Address']?.split(/[\s,]+/) || [];
    if ((side === 'original' && change.kind === 'added') || (side === 'revised' && change.kind === 'removed')) return [];
    return [change.address];
}

/** 将该侧存在的多个地址解析为有效区域，供筛选与列统计共同使用。@author WangYunL */
export function workbookChangeRectangles(change, sheet, side) {
    return changeAreas(change, sheet, side).map(parseWorkbookArea).filter(Boolean);
}

/** 保留与所选区域有交集的差异，包括多段规则中任一实际覆盖区。@author WangYunL */
export function overlapsWorkbookChange(change, sheet, filter) {
    const { area } = filter;
    const sides = filter.side === 'either' ? ['original', 'revised'] : [filter.side];
    return sides.some(side => workbookChangeRectangles(change, sheet, side).some(target =>
        target.left <= area.right && target.right >= area.left && target.top <= area.bottom && target.bottom >= area.top));
}
