const jpegType = 'image/jpeg';
const jfifHeaderLength = 20;

/** 写入 JFIF 物理密度，不重新压缩画布已经生成的 JPEG。@author WangYunL */
export async function jpegWithDensity(blob, dpi) {
    const existing = new Uint8Array(await blob.slice(0, jfifHeaderLength).arrayBuffer());
    if (existing.length < 4 || existing[0] !== 0xff || existing[1] !== 0xd8) {
        throw new Error('页面无法编码为 JPEG。');
    }
    const jfif = existing.length === jfifHeaderLength && existing[2] === 0xff && existing[3] === 0xe0
        && new DataView(existing.buffer).getUint16(4) >= 16
        && String.fromCharCode(...existing.subarray(6, 11)) === 'JFIF\0';
    // 缺少 APP0 时补上无缩略图的 JFIF 1.02 头，保留其余 JPEG 段。@author WangYunL
    const header = jfif ? existing : Uint8Array.of(0xff, 0xd8, 0xff, 0xe0, 0, 16, 74, 70, 73, 70, 0, 1, 2, 1, 0, 0, 0, 0, 0, 0);
    const fields = new DataView(header.buffer);
    fields.setUint8(13, 1);
    fields.setUint16(14, dpi);
    fields.setUint16(16, dpi);
    return new Blob([header, blob.slice(jfif ? jfifHeaderLength : 2)], { type: jpegType });
}
