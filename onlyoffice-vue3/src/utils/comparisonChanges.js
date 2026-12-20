import { downloadComparisonBlob, encodeComparisonCsv } from './comparisonExportFiles.js';
import { comparisonHitText, comparisonSummaryTerms, normalizeComparisonSearchWidth } from './comparisonChangeSearch.js';
import { comparisonNumberDirectionLabel } from './comparisonNumberDirection.js';

/** 清单类型文案由筛选、展示和导出共用。@author WangYunL */
export const comparisonChangeLabels = {
    text: '文字', image: '图片', table: '表格结构', format: '格式', 'table-layout': '表格版式', 'page-layout': '页面设置', hyperlink: '超链接',
    numbering: '列表编号', comment: '批注', 'paragraph-move': '段落移动', 'field-code': '域代码', 'content-control': '内容控件'
};

/** 以服务端发布的操作为准，旧版清单仍可通过“未标明”查看。@author WangYunL */
export const comparisonOperationLabels = { added: '新增', removed: '删除', modified: '修改', unknown: '未标明' };

export function comparisonOperation(change) {
    return Object.hasOwn(comparisonOperationLabels, change.operation) ? change.operation : 'unknown';
}

/** 部位与差异类型可分别筛选，老版响应的条目保留在“未标明”。@author WangYunL */
export const comparisonScopeLabels = {
    body: '正文', table: '正文表格', header: '页眉', footer: '页脚', footnote: '脚注', endnote: '尾注', unknown: '未标明'
};

export function comparisonChangeScopes(change) {
    const scopes = [change.originalScope, change.revisedScope].filter((value, index, both) =>
        Object.hasOwn(comparisonScopeLabels, value) && both.indexOf(value) === index);
    return scopes.length ? scopes : ['unknown'];
}

export function comparisonScopeText(change) {
    return comparisonChangeScopes(change).map(scope => comparisonScopeLabels[scope]).join('、');
}

/** 数字字段来自两侧实际变更区间，用于筛选及离线核对。@author WangYunL */
export function hasNumberChange(change) {
    return Boolean(change.originalNumbers || change.revisedNumbers);
}

/** 联合筛选位置、前后内容和类型，不改变本次比较的阅读顺序。@author WangYunL */
export function filterComparisonChanges(changes, category = 'all', query = '', state = 'all', reviewed, scope = 'all') {
    const terms = comparisonSummaryTerms(query);
    return changes.filter(change => {
        if ((category !== 'all' && change.type !== category)
            || (state !== 'all' && (state === 'reviewed') !== Boolean(reviewed?.has(change.id)))
            || (scope !== 'all' && !comparisonChangeScopes(change).includes(scope))) return false;
        if (!terms.length) return true;
        const text = [comparisonChangeLabels[change.type], comparisonScopeText(change), change.label, change.before, change.after,
            change.originalNumbers, change.revisedNumbers, hasNumberChange(change) ? comparisonNumberDirectionLabel(change) : ''].join('\n');
        const summary = normalizeComparisonSearchWidth(text).toLocaleLowerCase();
        return terms.every(term => summary.includes(term));
    });
}

/** 原序号由完整清单决定，筛选、分页、跳转和导出共用同一编号。@author WangYunL */
export function comparisonChangeOrdinals(changes) {
    return new Map(changes.map((item, index) => [item.id, index + 1]));
}

/** 纯文本保留原序号和清单摘要，全文搜索时附写已有的两侧命中片段。@author WangYunL */
export function comparisonChangesText(items, comparison, ordinals, searchHits) {
    const heading = ['Word 差异摘要（' + items.length + ' 处）', '原稿 · ' + comparison.originalName, '新版 · ' + comparison.revisedName];
    const entries = items.map(item => {
        const details = ['#' + ordinals.get(item.id), comparisonChangeLabels[item.type] || item.type,
            comparisonOperationLabels[comparisonOperation(item)], comparisonScopeText(item), item.label].filter(Boolean);
        const rows = [details.join(' · '), '原稿 · ' + (item.before || '（无摘要）'), '新版 · ' + (item.after || '（无摘要）')];
        if (hasNumberChange(item)) rows.push('数字 · ' + (item.originalNumbers || '—') + ' → ' + (item.revisedNumbers || '—')
            + ' · ' + comparisonNumberDirectionLabel(item));
        if (item.numberDelta) rows.push('变化量 · ' + item.numberDelta);
        const hits = searchHits?.get(item.id);
        if (hits?.original) rows.push('原稿命中片段 · ' + comparisonHitText(hits.original));
        if (hits?.revised) rows.push('新版命中片段 · ' + comparisonHitText(hits.revised));
        return rows.join('\n');
    });
    return [heading.join('\n'), ...entries].join('\n\n');
}

/** 正文或回退书签任一可用，即可定位到 Word 画布。@author WangYunL */
export function isLocatableChange(change) {
    return Boolean(change?.originalBookmark || change?.revisedBookmark || change?.originalFallbackBookmark || change?.revisedFallbackBookmark);
}

/** 导出所有匹配项并保留原始序号，UTF-8 BOM 方便本机表格软件读取中文。@author WangYunL */
export function comparisonChangesCsv(items, comparison, allChanges = items, reviewed, notes, searchHits) {
    const indexes = comparisonChangeOrdinals(allChanges);
    const withNumbers = items.some(hasNumberChange);
    const rows = [['原序号', '类型', '位置', '原稿内容', '新版内容', '原稿文件', '新版文件']];
    if (reviewed) rows[0].push('核对状态');
    rows[0].push('文档部位');
    if (notes) rows[0].push('个人备注');
    rows[0].push('变更方式');
    // 完整改动搜索会附带实际命中的文本，摘要列仍保持原值。@author WangYunL
    if (searchHits) rows[0].push('原稿命中片段', '新版命中片段');
    if (withNumbers) rows[0].push('原稿数字', '新版数字', '数值变化', '变化量');
    for (const item of items) {
        const row = [indexes.get(item.id), comparisonChangeLabels[item.type] || item.type, item.label,
            item.before, item.after, comparison.originalName, comparison.revisedName];
        if (reviewed) row.push(reviewed.has(item.id) ? '已核对' : '未核对');
        row.push(comparisonScopeText(item));
        if (notes) row.push(notes.get(item.id)?.text || '');
        row.push(comparisonOperationLabels[comparisonOperation(item)]);
        if (searchHits) {
            const hits = searchHits.get(item.id);
            row.push(comparisonHitText(hits?.original), comparisonHitText(hits?.revised));
        }
        if (withNumbers) row.push(item.originalNumbers || '', item.revisedNumbers || '',
            hasNumberChange(item) ? comparisonNumberDirectionLabel(item) : '', item.numberDelta || '');
        rows.push(row);
    }
    return encodeComparisonCsv(rows);
}

/** 只下载当前清单摘要，不重新生成比较或修改源文档。@author WangYunL */
export function downloadComparisonChanges(items, comparison, allChanges, reviewed, notes, selectedOnly = false, searchHits) {
    if (!items.length) return;
    const blob = new Blob([comparisonChangesCsv(items, comparison, allChanges, reviewed, notes, searchHits)], { type: 'text/csv;charset=utf-8' });
    const basename = (comparison.revisedName || '文档比较').replace(/\.docx$/i, '')
        .replace(/[\p{Cc}<>:"/\\|?*]/gu, '_').slice(0, 120);
    downloadComparisonBlob(blob, basename + (selectedOnly ? '-已选差异清单.csv' : '-差异清单.csv'));
}

