import { encode, request } from '@/api/http.js';
import { encodeComparisonCsv } from './comparisonExportFiles.js';

/** 检查与定位共享当前文件路径，定位另带检查版本。@author WangYunL */
export function workbookFormulaReport(file, signal) {
    return request(formulaPath(file), { signal });
}

export function workbookFormulaPreview(file, revision, signal) {
    return request(formulaPath(file) + '/preview', { method: 'POST', json: { revision }, signal });
}

function formulaPath(file) {
    return 'documents/' + encode(file.id) + '/formula-inspection';
}

export const formulaFilters = [
    { code: 'problems', label: '错误与失效引用' },
    { code: 'cells', label: '全部检查项' },
    { code: 'error', label: '已保存错误' },
    { code: 'reference', label: '失效引用' },
    { code: 'external', label: '外部工作簿依赖' },
    { code: 'uncached', label: '未保存结果' }
];

export const visibilityLabel = { VISIBLE: '可见', HIDDEN: '已隐藏', VERY_HIDDEN: '深度隐藏' };

const checks = [
    ['reference', '失效引用'],
    ['error', '已保存错误'],
    ['external', '外部工作簿依赖'],
    ['uncached', '未保存结果']
];

/** 单个单元格在任何筛选下都只占一行，多个命中规则完整保留。@author WangYunL */
export function formulaFindingLabels(row) {
    return checks.filter(([key]) => row[key]).map(([key, label]) => key === 'error' && row.formulaResult ? '公式保存结果为错误' : label);
}

export function matchesFormulaFinding(row, sheet, type, query) {
    if (type === 'problems' ? !row.error && !row.reference : type !== 'cells' && !row[type]) return false;
    const fields = [sheet.name, row.address, row.formula, row.error, row.external, ...formulaFindingLabels(row)];
    return !query || fields.some(value => value.toLocaleLowerCase().includes(query));
}

export function workbookFormulaCsv(rows, sheets, details, partial) {
    const header = ['工作表', '表状态', '单元格', '检查项', '已保存错误'];
    if (details) header.push('公式', '共享公式源格', '外部依赖');
    const output = rows.map(row => {
        const sheet = sheets[row.sheet];
        const fields = [sheet.name, visibilityLabel[sheet.visibility], row.address, formulaFindingLabels(row).join('、'), row.error];
        if (details) fields.push(row.formula, row.formulaAnchor, row.external);
        return fields;
    });
    if (partial) output.push(['', '', '', '部分记录未列出', '']);
    return encodeComparisonCsv([header, ...output]);
}
