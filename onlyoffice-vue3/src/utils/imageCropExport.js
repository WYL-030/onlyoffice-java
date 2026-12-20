/** 裁剪坐标以旋转和翻转后的实际像素为准，导出沿用图片预览的画布上限。@author WangYunL 2026-12-19 */
const maxEdge = 8192;
const maxPixels = 20000000;

/**
 * 核对预览图像、裁剪范围和输出规格，供编辑面板与导出共用。
 * @param {HTMLImageElement} source 已加载的原图。
 * @param {object} options 旋转角度、翻转标志、选区、输出宽高、格式和质量。
 * @returns {string} 可直接显示的错误提示，空字符串表示校验通过。
 * @author WangYunL 2026-12-19
 */
export function imageCropError(source, options) {
    if (!source?.naturalWidth || !source.naturalHeight) return '请等待原图加载完成。';
    const { rotation, flipHorizontal, flipVertical, crop, width, height, format, quality } = options || {};
    if (![0, 90, 180, 270].includes(rotation) || typeof flipHorizontal !== 'boolean' || typeof flipVertical !== 'boolean') {
        return '请核对图片旋转与翻转方向。';
    }
    const turned = rotation % 180 !== 0;
    if (!crop || ![crop.x, crop.y, crop.width, crop.height].every(Number.isInteger)
        || crop.x < 0 || crop.y < 0 || crop.width < 1 || crop.height < 1
        || crop.x + crop.width > (turned ? source.naturalHeight : source.naturalWidth)
        || crop.y + crop.height > (turned ? source.naturalWidth : source.naturalHeight)) {
        return '请在图片范围内选择有效的整数像素区域。';
    }
    if (![width, height].every(Number.isInteger) || width < 1 || height < 1 || Math.max(width, height) > maxEdge) {
        return '输出宽度和高度须为 1 至 8192 之间的整数像素。';
    }
    if (width * height > maxPixels) return '输出图片不能超过 2000 万像素，请减小宽度或高度。';
    if (format !== 'png' && format !== 'jpeg') return '请选择 PNG 或 JPEG 格式。';
    if (format === 'jpeg' && (!Number.isInteger(quality) || quality < 1 || quality > 100)) return 'JPEG 质量须为 1 至 100 之间的整数。';
    return '';
}

/**
 * 先撤销画面轴上的镜像，再逆转直角旋转，得到原图中的整数选区。
 * @param {HTMLImageElement} source 原图尺寸来源。
 * @param {object} options 已核对的预览方向和选区。
 * @returns {number[]} 原图选区的左、上、宽、高，供位图和画布接口使用。
 * @author WangYunL 2026-12-19
 */
function sourceRectangle(source, { rotation, flipHorizontal, flipVertical, crop }) {
    const { naturalWidth: w, naturalHeight: h } = source;
    const { width, height } = crop;
    const turned = rotation % 180 !== 0;
    const x = flipHorizontal ? (turned ? h : w) - crop.x - width : crop.x;
    const y = flipVertical ? (turned ? w : h) - crop.y - height : crop.y;
    if (rotation === 90) return [y, h - x - width, height, width];
    if (rotation === 180) return [w - x - width, h - y - height, width, height];
    if (rotation === 270) return [w - y - height, x, height, width];
    return [x, y, width, height];
}

/**
 * 直接从已解码原图取样以保持照片方向。局部放大时隔离选区，避免插值混入框外像素。
 * @param {CanvasRenderingContext2D} context 已设置输出方向的目标画布。
 * @param {HTMLImageElement} source 已加载的原图。
 * @param {number[]} rect 原图坐标系中的选区左、上、宽、高。
 * @param {number} dw 旋转前的绘制宽度。
 * @param {number} dh 旋转前的绘制高度。
 * @returns {void} 在目标画布中心绘制并释放临时选区。
 * @author WangYunL 2026-12-19
 */
function drawSelection(context, source, rect, dw, dh) {
    const [, , width, height] = rect;
    const partial = width !== source.naturalWidth || height !== source.naturalHeight;
    const isolate = partial && (dw > width || dh > height);
    context.imageSmoothingQuality = 'high';
    if (isolate && Math.max(width, height) <= maxEdge && width * height <= maxPixels) {
        const region = document.createElement('canvas');
        try {
            region.width = width;
            region.height = height;
            const selection = region.getContext('2d');
            if (!selection) throw new Error('无法创建选区画布。');
            selection.drawImage(source, ...rect, 0, 0, width, height);
            context.drawImage(region, -dw / 2, -dh / 2, dw, dh);
            return;
        } finally {
            region.width = region.height = 0;
        }
    }
    // 超大选区一边缩小、另一边放大时直接按最近邻取样，不分配超限画布。
    context.imageSmoothingEnabled = !isolate;
    context.drawImage(source, ...rect, -dw / 2, -dh / 2, dw, dh);
}

/**
 * 按导出时的选区与方向生成静态图片。
 * @param {HTMLImageElement} source 已加载的原图。
 * @param {object} options 已选方向、选区、目标宽高及编码参数。
 * @param {AbortSignal} signal 关闭或切换预览时的取消信号。
 * @returns {Promise<Blob>} 保留透明度的 PNG 或白底 JPEG 文件内容。
 * @author WangYunL 2026-12-19
 */
export async function renderImageCrop(source, options, signal) {
    signal?.throwIfAborted();
    const error = imageCropError(source, options);
    if (error) throw new Error(error);
    const { rotation, flipHorizontal, flipVertical, width, height, format, quality } = options;
    const rect = sourceRectangle(source, options);
    const turned = rotation % 180 !== 0;
    const dw = turned ? height : width;
    const dh = turned ? width : height;
    const type = 'image/' + format;
    const canvas = document.createElement('canvas');
    try {
        canvas.width = width;
        canvas.height = height;
        const context = canvas.getContext('2d');
        if (!context) throw new Error('无法创建图片画布。');
        if (format === 'jpeg') {
            context.fillStyle = '#fff';
            context.fillRect(0, 0, width, height);
        }
        context.translate(width / 2, height / 2);
        context.scale(flipHorizontal ? -1 : 1, flipVertical ? -1 : 1);
        context.rotate(rotation * Math.PI / 180);
        drawSelection(context, source, rect, dw, dh);
        const blob = await new Promise(resolve => canvas.toBlob(resolve, type, format === 'jpeg' ? quality / 100 : undefined));
        signal?.throwIfAborted();
        if (!blob?.size || blob.type !== type) throw new Error('浏览器无法生成所选格式的图片。');
        return blob;
    } catch (failure) {
        signal?.throwIfAborted();
        if (failure instanceof DOMException) throw new Error('无法读取图片选区，请重新打开原图后再试。');
        throw failure;
    } finally {
        canvas.width = canvas.height = 0;
    }
}
