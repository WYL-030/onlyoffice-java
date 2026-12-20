import { comparisonExportName } from './comparisonExportFiles.js';
import { pdfRasterDimensions, withPdfPageViewportRaster } from './pdfPageCanvas.js';
import { loadPdfApi } from './pdfPreviewViewer.js';
import { jpegWithDensity } from './jpegDensity.js';
import { pngWithDensity } from './pngDensity.js';
import { packStoredZip } from './storedZip.js';

export const pdfImagePageLimit = 30;
export const pdfImageDpiChoices = [96, 150, 300];
const maximumPixels = 20000000;
const maximumEdge = 8192;
const maximumBytes = 96 * 1024 * 1024;

/** 检查浏览器的实际编码类型，避免扩展名与字节不一致。@author WangYunL */
function canvasImage(canvas, type, quality) {
    return new Promise((resolve, reject) => {
        canvas.toBlob(blob => {
            if (blob?.type === type) resolve(blob);
            else reject(new Error(`浏览器无法编码此页为 ${type === 'image/jpeg' ? 'JPEG' : 'PNG'}。`));
        }, type, quality);
    });
}

/** 按选定 DPI 渲染实际裁切及旋转后的页，保证像素尺寸不被静默缩小。@author WangYunL */
async function renderPage(pdf, number, dpi, annotationMode, signal, encodeImage) {
    const page = await pdf.getPage(number);
    try {
        signal.throwIfAborted();
        const viewport = page.getViewport({ scale: dpi / 72 });
        if (!Number.isFinite(viewport.width) || !Number.isFinite(viewport.height) || viewport.width <= 0 || viewport.height <= 0) {
            throw new Error(`第 ${number} 页尺寸无效。`);
        }
        const { width, height } = pdfRasterDimensions(viewport);
        if (width > maximumEdge || height > maximumEdge || width * height > maximumPixels) {
            throw new Error(`第 ${number} 页图片过大，请降低分辨率。`);
        }
        return await withPdfPageViewportRaster(page, viewport, annotationMode, signal, encodeImage);
    } finally {
        page.cleanup();
    }
}

/** 顺序导出同一已加载 PDF 的页，完成全部页面后才生成下载内容。@author WangYunL */
export async function exportPdfPageImages(pdf, options, signal, progress) {
    const { pages, fileName, dpi, includeAnnotations, pageUnit = '页', archiveLabel = '页面图片',
        format = 'png', quality = 90 } = options;
    const jpeg = format === 'jpg';
    const type = jpeg ? 'image/jpeg' : 'image/png';
    const extension = jpeg ? 'jpg' : 'png';
    const writeDensity = jpeg ? jpegWithDensity : pngWithDensity;
    const encodeImage = async canvas => writeDensity(await canvasImage(canvas, type, quality / 100), dpi);
    const { AnnotationMode } = await loadPdfApi();
    const mode = includeAnnotations ? AnnotationMode.ENABLE : AnnotationMode.DISABLE;
    const base = [...comparisonExportName(fileName || 'PDF', '').replace(/[\p{Cf}]/gu, '_')].slice(0, 48).join('') || 'PDF';
    const files = [];
    let bytes = 0;
    for (const number of pages) {
        signal.throwIfAborted();
        const blob = await renderPage(pdf, number, dpi, mode, signal, encodeImage);
        bytes += blob.size;
        if (bytes > maximumBytes) throw new Error('图片总大小超过 96 MiB，请减少页数或降低分辨率。');
        const leaf = `${base}-第${String(number).padStart(3, '0')}${pageUnit}.${extension}`;
        const name = pages.length === 1 ? leaf : `${String(files.length + 1).padStart(2, '0')}-${leaf}`;
        files.push({ blob, name });
        progress(files.length);
    }
    signal.throwIfAborted();
    if (files.length === 1) return files[0];
    return { blob: await packStoredZip(files, signal), name: `${base}-${archiveLabel}.zip` };
}
