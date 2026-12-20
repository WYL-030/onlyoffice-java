import { withPdfPageRaster } from './pdfPageCanvas.js';

const rasterSize = { width: 640, height: 640 };
const minimumWhite = 246;

/** 文字层或批注优先作为保留依据，其余页面只标为疑似空白。@author WangYunL */
async function isBlankCandidate(pdf, number, signal) {
    const page = await pdf.getPage(number);
    try {
        signal.throwIfAborted();
        const [text, annotations] = await Promise.all([page.getTextContent(), page.getAnnotations({ intent: 'any' })]);
        signal.throwIfAborted();
        if (annotations.length || text.items.some(item => item.str?.trim())) return false;
        return await withPdfPageRaster(page, rasterSize, signal, isNearWhite);
    } finally {
        page.cleanup();
    }
}

function isNearWhite(canvas) {
    const pixels = canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height).data;
    for (let offset = 0; offset < pixels.length; offset += 4) {
        if (Math.min(pixels[offset], pixels[offset + 1], pixels[offset + 2]) < minimumWhite) return false;
    }
    return true;
}

/** 同一源页只检查一次，局部失败保留该页并继续处理其余选择。@author WangYunL */
export async function scanPdfBlankPages(pdf, numbers, signal, progress) {
    const candidates = new Set();
    let skipped = 0;
    let checked = 0;
    for (const number of numbers) {
        signal.throwIfAborted();
        try {
            if (await isBlankCandidate(pdf, number, signal)) candidates.add(number);
        } catch {
            signal.throwIfAborted();
            skipped++;
        }
        progress(++checked);
    }
    return { candidates, scanned: new Set(numbers), skipped };
}
