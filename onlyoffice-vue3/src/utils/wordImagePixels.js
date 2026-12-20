const maxPixels = 4194304;
const maxEdge = 4096;
const channelMax = 255;
const mismatchColor = [210, 32, 76];
const extentColor = [241, 151, 40];

/** 两张图片始终按同一比例采样，大图的结果以采样像素为单位。@author WangYunL */
export function wordImagePixelDimensions(original, revised) {
    const width = Math.max(original.width, revised.width);
    const height = Math.max(original.height, revised.height);
    const factor = Math.min(1, maxEdge / Math.max(width, height), Math.sqrt(maxPixels / (width * height)));
    const scaled = image => ({ width: Math.max(1, Math.floor(image.width * factor)), height: Math.max(1, Math.floor(image.height * factor)) });
    const left = scaled(original);
    const right = scaled(revised);
    return { original: left, revised: right, width: Math.max(left.width, right.width), height: Math.max(left.height, right.height), sampled: factor < 1 };
}

/** 同时核对透明度和预乘颜色，忽略完全透明像素背后的 RGB。@author WangYunL */
function different(left, a, right, b, threshold) {
    const alpha = left[a + 3];
    const nextAlpha = right[b + 3];
    if (Math.abs(alpha - nextAlpha) > threshold) return true;
    const limit = threshold * channelMax;
    return Math.abs(left[a] * alpha - right[b] * nextAlpha) > limit
        || Math.abs(left[a + 1] * alpha - right[b + 1] * nextAlpha) > limit
        || Math.abs(left[a + 2] * alpha - right[b + 2] * nextAlpha) > limit;
}

function mutedGray(data, offset) {
    const luminance = data[offset] * .2126 + data[offset + 1] * .7152 + data[offset + 2] * .0722;
    return channelMax - (channelMax - luminance) * (data[offset + 3] / channelMax) * .42;
}

/** 从左上角对齐，不属于任一图像的区域不参与计数。@author WangYunL */
export function compareWordImagePixels(original, revised, threshold) {
    const width = Math.max(original.width, revised.width);
    const height = Math.max(original.height, revised.height);
    const total = original.width * original.height + revised.width * revised.height
        - Math.min(original.width, revised.width) * Math.min(original.height, revised.height);
    const pixels = new Uint8ClampedArray(width * height * 4);
    let changed = 0;
    let extent = 0;
    let minX = width;
    let minY = height;
    let maxX = -1;
    let maxY = -1;
    for (let y = 0; y < height; y++) {
        const oldWidth = y < original.height ? original.width : 0;
        const newWidth = y < revised.height ? revised.width : 0;
        const oldRow = y * original.width * 4;
        const newRow = y * revised.width * 4;
        const row = y * width * 4;
        for (let x = 0; x < Math.max(oldWidth, newWidth); x++) {
            const offset = x * 4;
            const output = row + offset;
            const outside = x >= Math.min(oldWidth, newWidth);
            const marked = outside || different(original.data, oldRow + offset, revised.data, newRow + offset, threshold);
            if (marked) {
                const color = outside ? extentColor : mismatchColor;
                pixels[output] = color[0];
                pixels[output + 1] = color[1];
                pixels[output + 2] = color[2];
                changed++;
                if (outside) extent++;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            } else {
                const gray = mutedGray(revised.data, newRow + offset);
                pixels[output] = pixels[output + 1] = pixels[output + 2] = gray;
            }
            pixels[output + 3] = channelMax;
        }
    }
    const bounds = changed ? { x: minX, y: minY, width: maxX - minX + 1, height: maxY - minY + 1 } : null;
    return { width, height, pixels, total, changed, extent, bounds };
}
