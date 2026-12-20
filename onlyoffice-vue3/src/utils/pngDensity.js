import { crc32 } from './crc32.js';

const pngType = 'image/png';
const imageData = 0x49444154;
const physicalSize = 0x70485973;
const pixelsPerMetre = 1 / 0.0254;

/** 以标准物理尺寸数据块保存所选 DPI，保留画布生成的像素和压缩数据。@author WangYunL */
export async function pngWithDensity(blob, dpi) {
    const prefix = new DataView(await blob.slice(0, 33).arrayBuffer());
    if (prefix.byteLength !== 33 || prefix.getUint32(0) !== 0x89504e47 || prefix.getUint32(4) !== 0x0d0a1a0a ||
        prefix.getUint32(8) !== 13 || prefix.getUint32(12) !== 0x49484452) {
        throw new Error('页面无法编码为 PNG。');
    }
    const density = Math.round(dpi * pixelsPerMetre);
    const chunk = new Uint8Array(21);
    const view = new DataView(chunk.buffer);
    view.setUint32(0, 9);
    view.setUint32(4, physicalSize);
    view.setUint32(8, density);
    view.setUint32(12, density);
    view.setUint8(16, 1);
    view.setUint32(17, crc32(chunk.subarray(4, 17)));
    for (let offset = 33; offset + 12 <= blob.size;) {
        const header = new DataView(await blob.slice(offset, offset + 8).arrayBuffer());
        const type = header.getUint32(4);
        const next = offset + header.getUint32(0) + 12;
        if (next > blob.size) break;
        if (type === physicalSize || type === imageData) {
            return new Blob([blob.slice(0, offset), chunk, blob.slice(type === physicalSize ? next : offset)], { type: pngType });
        }
        offset = next;
    }
    throw new Error('PNG 图片数据不完整。');
}
