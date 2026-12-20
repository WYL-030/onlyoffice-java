import { pdfFromJpegPages } from './comparisonReportPdf.js';
import { pdfRasterDimensions, withPdfPageViewportRaster } from './pdfPageCanvas.js';
import { loadPdfApi } from './pdfPreviewViewer.js';

export const maximumRedactionPages = 300;
export const pdfRedactionDpiChoices = [150, 200, 300];
const maximumBytes = 96 * 1024 * 1024;
const maximumPixels = 20000000;
const maximumEdge = 8192;

/** 使用读者看到的方向和比例准备样张，遮盖区域可在不同 DPI 下复用。@author WangYunL */
export async function renderRedactionSample(pdf, number, signal) {
    const { AnnotationMode } = await loadPdfApi();
    const page = await pdf.getPage(number);
    try {
        const base = pageViewport(page);
        const viewport = page.getViewport({ scale: Math.min(820 / base.width, 880 / base.height) });
        return await withPdfPageViewportRaster(page, viewport, AnnotationMode.ENABLE, signal, canvas => canvas.toDataURL('image/png'));
    } finally {
        page.cleanup();
    }
}

function pageViewport(page) {
    const viewport = page.getViewport({ scale: 1 });
    if (![viewport.width, viewport.height].every(size => Number.isFinite(size) && size > 0)) {
        throw new Error('PDF 页面尺寸无效。');
    }
    return viewport;
}

function paintMasks(canvas, rectangles) {
    const context = canvas.getContext('2d');
    context.save();
    context.setTransform(1, 0, 0, 1, 0, 0);
    context.globalAlpha = 1;
    context.globalCompositeOperation = 'source-over';
    context.fillStyle = '#000';
    for (const rect of rectangles) {
        // 向外扩一像素覆盖边界上的抗锯齿像素。@author WangYunL
        const left = Math.max(0, Math.floor(rect.left * canvas.width) - 1);
        const top = Math.max(0, Math.floor(rect.top * canvas.height) - 1);
        const right = Math.min(canvas.width, Math.ceil(rect.right * canvas.width) + 1);
        const bottom = Math.min(canvas.height, Math.ceil(rect.bottom * canvas.height) + 1);
        context.fillRect(left, top, right - left, bottom - top);
    }
    context.restore();
}

function jpeg(canvas) {
    return new Promise((resolve, reject) => canvas.toBlob(blob => {
        if (blob?.type === 'image/jpeg' && blob.size) resolve(blob);
        else reject(new Error('浏览器无法保存脱敏页图像。'));
    }, 'image/jpeg', 0.94));
}

/** 遮盖写入位图后重新建档，原 PDF 的文字和对象不会进入副本。@author WangYunL */
export async function exportRedactedPdf(pdf, masks, dpi, signal, onProgress) {
    if (pdf.numPages > maximumRedactionPages) throw new Error(`每份脱敏副本最多处理 ${maximumRedactionPages} 页。`);
    if (!masks.length) throw new Error('请先框选需要遮盖的区域。');
    if (!pdfRedactionDpiChoices.includes(dpi)) throw new Error('请选择支持的导出分辨率。');
    const rectangles = new Map();
    for (const mask of masks) {
        const coordinates = [mask.left, mask.top, mask.right, mask.bottom];
        if (!Number.isInteger(mask.page) || mask.page < 1 || mask.page > pdf.numPages ||
            !coordinates.every(value => Number.isFinite(value) && value >= 0 && value <= 1) ||
            mask.left >= mask.right || mask.top >= mask.bottom) {
            throw new Error('存在无效遮盖区域，请重新框选。');
        }
        if (!rectangles.has(mask.page)) rectangles.set(mask.page, []);
        rectangles.get(mask.page).push(mask);
    }
    const { AnnotationMode } = await loadPdfApi();
    const pages = [];
    let bytes = 0;
    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        const page = await pdf.getPage(number);
        try {
            const base = pageViewport(page);
            const viewport = page.getViewport({ scale: dpi / 72 });
            const { width, height } = pdfRasterDimensions(viewport);
            if (width > maximumEdge || height > maximumEdge || width * height > maximumPixels) {
                throw new Error(`第 ${number} 页的图像过大，请降低分辨率。`);
            }
            const image = await withPdfPageViewportRaster(page, viewport, AnnotationMode.ENABLE, signal, canvas => {
                paintMasks(canvas, rectangles.get(number) || []);
                return jpeg(canvas);
            });
            bytes += image.size;
            if (bytes > maximumBytes) throw new Error('脱敏页图像总大小超过 96 MiB，请降低分辨率。');
            pages.push({ image, width, height, pageWidth: base.width, pageHeight: base.height });
            onProgress(number);
        } finally {
            page.cleanup();
        }
    }
    signal.throwIfAborted();
    return pdfFromJpegPages(pages);
}
