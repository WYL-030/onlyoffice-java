/** PDF 缩略图与空白检查使用受控画布，并在关闭或翻页时取消渲染。@author WangYunL */
export async function withPdfPageRaster(page, size, signal, read) {
    signal.throwIfAborted();
    const rotation = (page.rotate + (size.extraRotation || 0)) % 360;
    const original = page.getViewport({ scale: 1, rotation });
    if (!Number.isFinite(original.width) || !Number.isFinite(original.height) || original.width <= 0 || original.height <= 0) {
        throw new Error('PDF 页面尺寸无效。');
    }
    const scale = Math.min(size.width / original.width, size.height / original.height);
    const viewport = page.getViewport({ scale, rotation });
    return withPdfPageViewportRaster(page, viewport, 0, signal, read);
}

/** 避免小数缩放的浮点尾差为整数尺寸额外加上一列像素。@author WangYunL */
export function pdfRasterDimensions(viewport) {
    return {
        width: Math.max(1, Math.ceil(viewport.width - 0.000001)),
        height: Math.max(1, Math.ceil(viewport.height - 0.000001))
    };
}

/** 按原生视口渲染，可等待 PNG 编码完成再回收画布。@author WangYunL */
export async function withPdfPageViewportRaster(page, viewport, annotationMode, signal, read) {
    signal.throwIfAborted();
    const canvas = document.createElement('canvas');
    const { width, height } = pdfRasterDimensions(viewport);
    canvas.width = width;
    canvas.height = height;
    const job = page.render({ canvas, viewport, background: '#fff', annotationMode });
    const cancel = () => job.cancel();
    signal.addEventListener('abort', cancel, { once: true });
    try {
        await job.promise;
        signal.throwIfAborted();
        const result = await read(canvas);
        signal.throwIfAborted();
        return result;
    } finally {
        signal.removeEventListener('abort', cancel);
        canvas.width = 0;
        canvas.height = 0;
    }
}
