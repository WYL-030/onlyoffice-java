const maxRasterPixels = 8000000;

/**
 * 整张图片和局部选区共用 OCR 像素与边长上限。
 * @param {number} width 原始宽度。
 * @param {number} height 原始高度。
 * @param {number} preferred 期望的采样倍率。
 * @returns {number} 不超过画布限制的采样倍率。
 * @author WangYunL 2026-12-20
 */
export function rasterScale(width, height, preferred) {
    return Math.min(preferred, 3600 / Math.max(width, height), Math.sqrt(maxRasterPixels / (width * height)));
}

function newCanvas(width, height) {
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.floor(width));
    canvas.height = Math.max(1, Math.floor(height));
    return canvas;
}

/** 从识别画布截取原像素并保留字边，区域始终落在原画布内。@author WangYunL */
export function cropOcrCanvas(source, box) {
    const left = Math.max(0, box.x0 - 1);
    const top = Math.max(0, box.y0 - 2);
    const right = Math.min(source.width, box.x1 + 2);
    const bottom = Math.min(source.height, box.y1 + 2);
    if (right <= left || bottom <= top) return null;
    const crop = newCanvas(right - left, bottom - top);
    crop.getContext('2d', { alpha: false }).drawImage(source, left, top, crop.width, crop.height, 0, 0, crop.width, crop.height);
    return crop;
}

/** 超大文字行重新采样到适中的像素高度，小字和常规字号保留原分辨率。@author WangYunL */
export function largeOcrTextScale(lines) {
    const heights = lines.map(line => line.bbox.y1 - line.bbox.y0).filter(height => height > 0).sort((a, b) => a - b);
    const median = heights[Math.floor(heights.length / 2)] || 0;
    return median > 65 ? 48 / median : 1;
}

/** 从现有识别画布生成较小的样张，调用方负责用后释放。@author WangYunL */
export function resizeOcrCanvas(source, scale) {
    const canvas = newCanvas(source.width * scale, source.height * scale);
    const context = canvas.getContext('2d', { alpha: false });
    context.imageSmoothingQuality = 'high';
    context.drawImage(source, 0, 0, canvas.width, canvas.height);
    return canvas;
}

/** 图片取自文件库已加载的预览元素。@author WangYunL */
export async function rasterImage(image, signal) {
    if (!image) throw new Error('图片还未加载');
    await image.decode();
    signal.throwIfAborted();
    const factor = rasterScale(image.naturalWidth, image.naturalHeight, 1);
    const canvas = newCanvas(image.naturalWidth * factor, image.naturalHeight * factor);
    const context = canvas.getContext('2d', { alpha: false });
    context.fillStyle = '#fff';
    context.fillRect(0, 0, canvas.width, canvas.height);
    context.drawImage(image, 0, 0, canvas.width, canvas.height);
    return canvas;
}

/** 用工作台已打开的 PDF 文档逐页渲染，取消时也取消正在进行的绘制。@author WangYunL */
export async function rasterPdfPage(pdf, pageNumber, signal, preferredScale = 2.8, sampleRatio = 1) {
    if (!pdf) throw new Error('PDF 还未加载');
    const page = await pdf.getPage(pageNumber);
    signal.throwIfAborted();
    const base = page.getViewport({ scale: 1 });
    const viewport = page.getViewport({ scale: rasterScale(base.width, base.height, preferredScale) * sampleRatio });
    const canvas = newCanvas(viewport.width, viewport.height);
    const task = page.render({ canvas, viewport, background: '#fff' });
    const cancel = () => task.cancel();
    signal.addEventListener('abort', cancel, { once: true });
    try {
        await task.promise;
        signal.throwIfAborted();
        return canvas;
    } catch (failure) {
        canvas.width = 0;
        canvas.height = 0;
        throw failure;
    } finally {
        signal.removeEventListener('abort', cancel);
    }
}
