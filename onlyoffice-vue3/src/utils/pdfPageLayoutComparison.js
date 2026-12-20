import { scanPdfPageLayout } from './pdfPageLayout.js';

const toleranceMm = 0.05;

/** 共用稳定的变化项名称，供明细筛选与现有报告使用。@author WangYunL */
export const pdfLayoutChangeKinds = {
    size: '可视尺寸', origin: '可视框原点', rotation: '旋转', unit: '页单位', label: '页码标签'
};

/** 无页码标签与读取失败分别处理，失败的项目留待核对。@author WangYunL */
async function readLabels(pdf) {
    const labels = await pdf.getPageLabels().catch(() => undefined);
    if (labels === null) return null;
    if (Array.isArray(labels) && labels.length === pdf.numPages && labels.every(label => typeof label === 'string')) return labels;
    return undefined;
}

async function read(pdf, signal, progress) {
    const [layout, labels] = await Promise.all([
        scanPdfPageLayout(pdf, signal, progress), readLabels(pdf)
    ]);
    signal.throwIfAborted();
    const pages = new Map(layout.pages.map(page => [page.number, page]));
    return { pages, labels, partial: layout.unreadable.length > 0 || labels === undefined };
}

function atPage(report, page) {
    if (!page) return null;
    const layout = report.pages.get(page);
    return { ...layout, number: page, readable: Boolean(layout), label: report.labels?.[page - 1] || '' };
}

function changedLayout(original, revised) {
    const changed = [];
    if (Math.abs(original.unrotatedWidth - revised.unrotatedWidth) > toleranceMm ||
        Math.abs(original.unrotatedHeight - revised.unrotatedHeight) > toleranceMm) changed.push(pdfLayoutChangeKinds.size);
    if (original.origin && revised.origin && original.origin.some((value, index) =>
        Math.abs(value - revised.origin[index]) > toleranceMm)) changed.push(pdfLayoutChangeKinds.origin);
    if (original.rotation !== revised.rotation) changed.push(pdfLayoutChangeKinds.rotation);
    if (original.userUnit !== revised.userUnit) changed.push(pdfLayoutChangeKinds.unit);
    return changed;
}

/** 两侧均采用各自的默认顺序时，插页造成的物理页偏移不计作标签修改。@author WangYunL */
function changedPageLabel(original, revised) {
    const defaultOriginal = String(original.number);
    const defaultRevised = String(revised.number);
    const labelOriginal = original.label.trim() || defaultOriginal;
    const labelRevised = revised.label.trim() || defaultRevised;
    return labelOriginal !== labelRevised && (labelOriginal !== defaultOriginal || labelRevised !== defaultRevised);
}

/** 按完整自动页对比较有效可视框，不需要重新渲染或逐像素读取。@author WangYunL */
export async function comparePdfPageLayouts(documents, pagePairs, signal, progress = () => {}) {
    const [left, right] = await Promise.all(['left', 'right'].map(side => read(documents[side], signal, progress)));
    const labelsKnown = left.labels !== undefined && right.labels !== undefined;
    const rows = pagePairs.map(pair => {
        const original = atPage(left, pair.left);
        const revised = atPage(right, pair.right);
        const unreadable = (original && !original.readable) || (revised && !revised.readable);
        const uncertain = Boolean(unreadable || (original && revised && !labelsKnown));
        const changed = original?.readable && revised?.readable ? changedLayout(original, revised) : [];
        if (original && revised && labelsKnown && changedPageLabel(original, revised)) changed.push(pdfLayoutChangeKinds.label);
        const status = unreadable ? '待核对' : !original ? '新增' : !revised ? '删除' : changed.length ? '修改' : uncertain ? '待核对' : '相同';
        return { original, revised, status, changed, uncertain };
    });
    return { rows, partial: left.partial || right.partial };
}
