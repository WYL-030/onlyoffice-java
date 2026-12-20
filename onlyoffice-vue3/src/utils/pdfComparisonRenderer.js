import { encode, request } from '@/api/http.js';
import { openPdfDocument, readPdfPageLabels } from './pdfPreviewViewer.js';
import { comparePagePixels, pdfComparisonBodyMargin, pixelSignature } from './pdfComparison.js';
import { readPresentationComparisonPackage } from './presentationComparison.js';
import { fetchWorkbookComparisonPrintPdf, readWorkbookPrintSheetRanges } from './workbookComparisonPrintPdf.js';

export const pdfCompareMaxBytes = 48 * 1024 * 1024;
export const pdfCompareMaxPages = 200;
const scanEdge = 1040;
const displayEdge = 1680;
const thumbnailEdge = 20;

/** 使用整份授权字节建立本次比较快照，原文件随后变化不会串入已开始的比较。@author WangYunL */
export async function openComparisonPdf(api, file, signal, workbookPrint, reviewSnapshot = false) {
    if (!file.revisionId && file.size > pdfCompareMaxBytes) throw new Error(`“${file.name}”超过 48 MiB。`);
    // Word 使用原有授权 PDF 转换；PPTX 快照另带幻灯片位置；PDF 直接加载源字节。@author WangYunL
    const presentation = file.fileType === 'pptx';
    const word = file.fileType === 'docx';
    const archiveQuery = file.revisionId ? `?revisionId=${encode(file.revisionId)}` : '';
    const pdfSource = word ? `onlyoffice/conversion/${encode(file.id)}/pdf${archiveQuery}` : `documents/${encode(file.id)}/quick-preview`;
    let payload;
    if (presentation) {
        const query = new URLSearchParams({ includeNotes: 'true', includeLinks: 'true' });
        if (file.revisionId) query.set('revisionId', file.revisionId);
        payload = await request(`onlyoffice/conversion/${encode(file.id)}/presentation-comparison?${query}`,
            { binary: true, includeHeaders: true, signal });
    } else if (file.fileType === 'xlsx' && workbookPrint) {
        // 已核对的 PDF 可直接进入比较；链接打开时仍按保存的打印方案生成。@author WangYunL
        payload = { blob: workbookPrint.previewPdf || await fetchWorkbookComparisonPrintPdf(file, workbookPrint, signal) };
    } else if (reviewSnapshot && file.fileType === 'pdf') {
        payload = await request(`pdf-comparison/sources/${encode(file.id)}`, { binary: true, includeHeaders: true, signal });
    } else {
        payload = { blob: await request(pdfSource, { binary: true, signal }) };
    }
    const { blob, slides, showSettings, sections } = presentation ? await readPresentationComparisonPackage(payload, signal) : payload;
    if (blob.size > pdfCompareMaxBytes) throw new Error(`“${file.name}”超过 48 MiB。`);
    const data = new Uint8Array(await blob.arrayBuffer());
    signal.throwIfAborted();
    const task = openPdfDocument(api, { data });
    const destroy = () => { void task.destroy().catch(() => {}); };
    signal.addEventListener('abort', destroy, { once: true });
    // 等待读取密码会长时间阻断整个比较，明确给出需解密的文件名。@author WangYunL
    const password = new Promise((_, reject) => {
        task.onPassword = () => reject(new Error(`“${file.name}”需要密码，请从可读取的 PDF 副本比较。`));
    });
    try {
        const pdf = await Promise.race([task.promise, password]);
        signal.throwIfAborted();
        if (pdf.numPages > pdfCompareMaxPages) throw new Error(`“${file.name}”超过 200 页。`);
        if (slides && slides.length !== pdf.numPages) throw new Error('预览页数与幻灯片顺序不符，请重试。');
        // 复用当前打印快照确认每张工作表的物理页段。@author WangYunL
        const sheetRanges = file.fileType === 'xlsx' ? await readWorkbookPrintSheetRanges(pdf, workbookPrint?.sheets) : [];
        // 原始 PDF 的页码标签用于对照定位，转换页继续使用原有编号。@author WangYunL
        const pageLabels = file.fileType === 'pdf' ? await readPdfPageLabels(pdf) : [];
        signal.throwIfAborted();
        return { pdf, slides: slides || null, sheetRanges, pageLabels, showSettings, sections,
            reviewProof: payload.headers?.get('X-Office-Pdf-Review-Proof') || '' };
    } catch (failure) {
        signal.removeEventListener('abort', destroy);
        destroy();
        throw failure;
    }
}

/** 不保留整本文档的位图，只记录逐页画面摘要、正文和页尺寸。@author WangYunL */
export async function scanComparisonPdf(pdf, signal, progress, slides, { printBody = false } = {}) {
    const stamps = [];
    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        const page = await pdf.getPage(number);
        let canvas;
        try {
            const base = viewport(page);
            const scale = fitScale([base], scanEdge, 760000, 1.35);
            canvas = await render(page, scale, signal);
            const data = imageData(canvas);
            const description = await pageText(page, base, printBody);
            signal.throwIfAborted();
            const size = `${Math.round(base.width * 10)}x${Math.round(base.height * 10)}`;
            stamps.push({
                number, size, ...description, profile: thumbnailColors(canvas),
                visual: `${size}:${pixelSignature(data.data, data.width, data.height)}`, ...slides?.[number - 1]
            });
            progress();
        } finally {
            releaseCanvas(canvas);
            page.cleanup();
        }
    }
    return stamps;
}

/** 对比大面积画面布局，只保留小样本供有插页的区间匹配。@author WangYunL */
function thumbnailColors(canvas) {
    const thumbnail = document.createElement('canvas');
    thumbnail.width = thumbnailEdge;
    thumbnail.height = thumbnailEdge;
    const context = thumbnail.getContext('2d', { alpha: false, willReadFrequently: true });
    context.imageSmoothingQuality = 'high';
    context.drawImage(canvas, 0, 0, thumbnailEdge, thumbnailEdge);
    const colors = imageData(thumbnail).data;
    releaseCanvas(thumbnail);
    return colors;
}

/** 打印页优先用页面主体匹配；完整文本及画面仍参与变化判断。@author WangYunL */
async function pageText(page, view, printBody) {
    try {
        const contents = await page.getTextContent();
        const text = joinedText(contents.items);
        if (!printBody) return { text };
        const edge = view.height * pdfComparisonBodyMargin;
        const body = contents.items.filter(item => {
            if (!item.transform) return false;
            const [x, y] = view.convertToViewportPoint(item.transform[4], item.transform[5]);
            return x >= 0 && x <= view.width && y >= edge && y <= view.height - edge;
        });
        return { text, anchorText: joinedText(body) || text };
    } catch {
        return { text: '' };
    }
}

function joinedText(items) {
    return items.map(item => item.str ?? '').join(' ').replace(/[\s\p{Z}]+/gu, ' ').trim().slice(0, 64000);
}

/** 当前位置两侧共用渲染比例，保留各自的原始宽高与旋转。@author WangYunL */
export async function renderComparisonPair(documents, pair, signal, highlight = true, highlightOptions) {
    const pages = await Promise.all([
        pair.left ? documents.left.getPage(pair.left) : null,
        pair.right ? documents.right.getPage(pair.right) : null
    ]);
    signal.throwIfAborted();
    const scale = fitScale(pages.filter(Boolean).map(viewport), displayEdge, 2050000, 2.1);
    const canvases = [null, null];
    let complete = false;
    try {
        // 失败或改选时，每侧绘制都收到同一个取消信号。@author WangYunL
        for (let index = 0; index < pages.length; index++) {
            if (pages[index]) canvases[index] = await render(pages[index], scale, signal);
        }
        signal.throwIfAborted();
        const [left, right] = canvases;
        const layers = highlight ? comparisonPixelLayers(left, right, highlightOptions)
            : { changed: 0, regions: [], leftMask: null, rightMask: null };
        const result = { left, right, ...layers };
        complete = true;
        return result;
    } finally {
        if (!complete) for (const canvas of canvases) releaseCanvas(canvas);
        for (const page of pages) page?.cleanup();
    }
}

/** 基于已渲染的画布生成遮罩，调整灵敏度时无需重新渲染页面。@author WangYunL */
export function comparisonPixelLayers(left, right, { tolerance, locateRegions = false, bodyOnly = false } = {}) {
    const delta = left && right ? comparePagePixels(imageData(left), imageData(right), tolerance, locateRegions, bodyOnly) : null;
    return {
        changed: delta?.changed ?? 0, regions: delta?.regions || [], bodyOnly,
        leftMask: delta?.changed ? maskCanvas(delta.left, left) : null,
        rightMask: delta?.changed ? maskCanvas(delta.right, right) : null
    };
}

function viewport(page) {
    const value = page.getViewport({ scale: 1 });
    if (![value.width, value.height].every(size => Number.isFinite(size) && size > 0)) {
        throw new Error('PDF 页面的宽高无效。');
    }
    return value;
}

function fitScale(viewports, edge, pixels, preferred) {
    return Math.min(preferred, ...viewports.map(({ width, height }) =>
        Math.min(edge / Math.max(width, height), Math.sqrt(pixels / (width * height)))));
}

async function render(page, scale, signal) {
    signal.throwIfAborted();
    const view = page.getViewport({ scale });
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.ceil(view.width));
    canvas.height = Math.max(1, Math.ceil(view.height));
    const context = canvas.getContext('2d', { alpha: false, willReadFrequently: true });
    const task = page.render({ canvas, canvasContext: context, viewport: view, background: '#fff' });
    const cancel = () => task.cancel();
    signal.addEventListener('abort', cancel, { once: true });
    try {
        await task.promise;
        signal.throwIfAborted();
        return canvas;
    } catch (failure) {
        releaseCanvas(canvas);
        throw failure;
    } finally {
        signal.removeEventListener('abort', cancel);
    }
}

function imageData(canvas) {
    return canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height);
}

function maskCanvas(data, layer) {
    const canvas = document.createElement('canvas');
    canvas.width = layer.width;
    canvas.height = layer.height;
    canvas.getContext('2d').putImageData(new ImageData(data, canvas.width, canvas.height), 0, 0);
    canvas.className = 'pdf-pair__mask';
    return canvas;
}

export function releaseCanvas(canvas) {
    if (canvas) {
        canvas.width = 0;
        canvas.height = 0;
    }
}

/** 页面切换和批量报告共用位图释放，已生成的 JPEG 独立于画布。@author WangYunL */
export function releaseComparisonPair(pair) {
    if (!pair) return;
    for (const key of ['left', 'right', 'leftMask', 'rightMask']) releaseCanvas(pair[key]);
}
