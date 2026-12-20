import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from './comparisonExportFiles.js';
import { packStoredZip } from './storedZip.js';
import { pdfInspectionSummaryCsv } from './pdfInspectionSummary.js';
import { pdfCommentLabels } from './pdfComments.js';
import { pdfLinkLabels } from './pdfLinks.js';
import { pageOrientations } from './pdfPageLayout.js';
import { pdfOutlineTargetViewLabel } from './pdfOutlineComparison.js';

const directions = ['原稿', '新版'];

function review(row) { return row.uncertain || row.status === '待核对' ? '是' : ''; }

/** 目录明细保留页号和目标视图，便于对照同页不同落点。@author WangYunL */
function outlineCells(item) {
    return [item?.path.join(' › '), item?.page, item?.page ? '已定位' : item?.dest ? '目标不可读取' : item ? '分组标题' : '',
        item?.page ? pdfOutlineTargetViewLabel(item.view) || '目标视图待核对' : ''];
}

function linkCells(item) {
    return [item?.page, item?.rect?.join('、'), pdfLinkLabels[item?.type], item?.targetPage,
        item?.view?.map(value => value ?? '默认').join(' · '), item?.address];
}

function attachmentCells(item) {
    return [item ? (item.page ? '文件批注' : '文档级附件') : '', item?.page, item?.size,
        item && item.size === undefined ? '内容不可读' : '', item?.description];
}

function commentCells(item) {
    return [item?.page, pdfCommentLabels[item?.type], item?.author, item?.modified, item?.text, item?.parentPage];
}

function layoutCells(item) {
    return [item?.number, item?.label, item?.format, pageOrientations[item?.orientation],
        item?.width?.toFixed(2), item?.height?.toFixed(2), item?.origin?.[0].toFixed(2),
        item?.origin?.[1].toFixed(2), item?.rotation, item?.userUnit];
}

function pairedTable(rows, columns, cells, extraHead = [], extraCells = () => []) {
    const header = ['状态', '待核对', ...extraHead, ...directions.flatMap(side => columns.map(title => side + title))];
    return [header, ...rows.map(row => [row.status, review(row), ...extraCells(row),
        ...cells(row.original), ...cells(row.revised)])];
}

function formTable(rows) {
    return [['字段', '状态', '待核对', '原稿控件数', '新版控件数', '原稿页码', '新版页码', '属性', '原稿值', '新版值', '属性变化'],
        ...rows.flatMap(row => row.details.map(detail => [
            row.name, row.status, review(row), row.left.count, row.right.count,
            row.left.pages.join('、'), row.right.pages.join('、'), detail.label, detail.left, detail.right,
            detail.changed ? '是' : ''
        ]))];
}

function changedCells(row) { return [row.changed.join('、')]; }

/** 属性与打开方式共用四列明细，状态按各自判定规则产生。@author WangYunL */
function propertyTable(rows) {
    return [['状态', '属性', '原稿值', '新版值'], ...rows.map(row => [row.status || '相同', row.label, row.left, row.right])];
}

function attachmentTable(rows) {
    const headers = directions.flatMap(side => ['位置', '页码', '字节数', '内容状态', '说明'].map(title => side + title));
    return [['状态', '待核对', '附件名称', ...headers],
        ...rows.map(row => [row.status, review(row), row.name, ...attachmentCells(row.left), ...attachmentCells(row.right)])];
}

const formatters = {
    outline: rows => pairedTable(rows, ['目录路径', '目标页', '目标状态', '目标视图'], outlineCells, ['变化项'], changedCells),
    links: rows => pairedTable(rows, ['来源页', '矩形（点）', '类型', '目标页', '视图', '外部地址'], linkCells,
        ['变化项'], changedCells),
    metadata: propertyTable,
    'initial-view': propertyTable,
    'print-preferences': propertyTable,
    attachments: attachmentTable,
    form: formTable,
    comments: rows => pairedTable(rows, ['来源页', '类型', '作者', '修改时间', '正文', '原批注页'], commentCells,
        ['变化项'], changedCells),
    layout: rows => pairedTable(rows, ['物理页', '页码标签', '纸型', '方向', '可视宽度（mm）', '可视高度（mm）',
        '可视框左端（mm）', '可视框下端（mm）', '旋转（°）', '页单位'], layoutCells, ['变化项'], changedCells)
};

/** 打包当前已核对的明细和汇总，未完成或受限项目只在汇总中记状态。@author WangYunL */
export async function downloadPdfInspectionArchive(files, rows, reports, signal) {
    const entries = [{ name: '00-检查汇总.csv', blob: pdfInspectionSummaryCsv(files, rows) }];
    for (const [index, row] of rows.entries()) {
        signal.throwIfAborted();
        const report = reports.get(row.key);
        if (report == null || report.restricted) continue;
        const cells = formatters[row.key](report.rows || report);
        const name = String(index + 1).padStart(2, '0') + '-' + row.label + '明细.csv';
        entries.push({ name, blob: new Blob([encodeComparisonCsv(cells)], { type: 'text/csv;charset=utf-8' }) });
    }
    const archive = await packStoredZip(entries, signal);
    signal.throwIfAborted();
    downloadComparisonBlob(archive, comparisonExportName(files[1].name, '-PDF专项检查报告.zip'));
}
