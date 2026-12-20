import { withPdfPageRaster } from './pdfPageCanvas.js';

/** 按可见页和指定尺寸生成预览，原有缩略图继续使用网格尺寸。@author WangYunL */
export async function renderPdfPageThumbnail(pdf, pageNumber, extraRotation, signal, size = { width: 200, height: 240 }) {
    const page = await pdf.getPage(pageNumber);
    try {
        return await withPdfPageRaster(page, { ...size, extraRotation }, signal, canvas => canvas.toDataURL('image/png'));
    } finally {
        page.cleanup();
    }
}
