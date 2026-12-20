import { saveDownload } from './attachmentDownload.js';
import { comparisonExportName, encodeComparisonCsv } from './comparisonExportFiles.js';
import { loadPdfApi } from './pdfPreviewViewer.js';

/** PDF 原生审阅标记类型，排除表单字段、链接、弹窗外框和附件。@author WangYunL */
export const pdfCommentLabels = {
    Text: '便签', FreeText: '文字批注', Highlight: '高亮', Underline: '下划线', StrikeOut: '删除线',
    Squiggly: '波浪线', Ink: '手绘', Stamp: '图章', Line: '直线', Square: '矩形', Circle: '椭圆',
    Polygon: '多边形', PolyLine: '折线', Caret: '插入标记', Redact: '遮盖标记', Reply: '回复'
};

function plainText(value) {
    return typeof value === 'string' ? value.replace(/\r\n?/g, '\n').trim() : '';
}

function readComment(annotation, page, index, dateParser) {
    const type = annotation.inReplyTo && annotation.replyType !== 'Group' ? 'Reply' : annotation.subtype;
    const modified = dateParser.toDateObject(annotation.modificationDate) || dateParser.toDateObject(annotation.creationDate);
    return {
        key: `${page}-${index}`,
        id: annotation.id,
        type,
        page,
        author: plainText(annotation.titleObj?.str),
        text: plainText(annotation.contentsObj?.str) || plainText(annotation.richText?.str),
        modified: modified?.toISOString() || '',
        rect: annotation.rect,
        parent: annotation.inReplyTo,
        grouped: annotation.replyType === 'Group'
    };
}

/** 按页读取当前 PDF 快照的可显示批注，导航动作只使用页码及矩形。@author WangYunL */
export async function scanPdfComments(pdf, signal, progress) {
    const { PDFDateString } = await loadPdfApi();
    const pending = [];
    let skipped = 0;
    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        try {
            const page = await pdf.getPage(number);
            signal.throwIfAborted();
            const list = await page.getAnnotations({ intent: 'display' });
            signal.throwIfAborted();
            for (const [index, annotation] of list.entries()) {
                if (Object.hasOwn(pdfCommentLabels, annotation.subtype)) {
                    pending.push(readComment(annotation, number, index, PDFDateString));
                }
            }
        } catch {
            signal.throwIfAborted();
            skipped++;
        }
        progress(number);
    }
    const sourcePages = new Map(pending.filter(item => item.id && !item.grouped).map(item => [item.id, item.page]));
    const groups = new Set(sourcePages.keys());
    const items = [];
    for (const item of pending) {
        // 成组的绘图子项继承主条目的文字，仅保留独立主条目或一条可见代表。@author WangYunL
        if (item.grouped && item.parent) {
            if (groups.has(item.parent)) continue;
            groups.add(item.parent);
        }
        items.push({ ...item, ordinal: items.length + 1, parentPage: item.type === 'Reply' ? sourcePages.get(item.parent) : undefined });
    }
    return { items, skipped };
}

/** CSV 使用当前筛选范围，保留清单编号及公式注入防护。@author WangYunL */
export function downloadPdfComments(items, fileName) {
    const rows = [['序号', 'PDF 页', '类型', '作者', '修改时间', '批注内容', '原批注页', '文件名']];
    for (const item of items) {
        rows.push([item.ordinal, item.page, pdfCommentLabels[item.type], item.author,
            item.modified, item.text, item.parentPage, fileName]);
    }
    saveDownload(new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(fileName || 'PDF', '-批注清单.csv'));
}
