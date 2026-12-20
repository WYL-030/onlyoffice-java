export const textPreviewEncodings = [
    ['auto', '自动识别'], ['utf-8', 'UTF-8'], ['gb18030', 'GB18030（兼容 GBK）'],
    ['utf-16le', 'UTF-16 LE'], ['utf-16be', 'UTF-16 BE']
];

/** 根据 BOM 识别 Unicode 文本，无 BOM 时沿用 UTF-8、GB18030 的顺序。@author WangYunL */
export function decodeTextPreview(bytes, encoding) {
    const [first, second, third] = bytes;
    const read = selected => ({ encoding: selected, content: new TextDecoder(selected, { fatal: true }).decode(bytes) });
    if (encoding !== 'auto') return read(encoding);
    if (first === 0xff && second === 0xfe) return read('utf-16le');
    if (first === 0xfe && second === 0xff) return read('utf-16be');
    if (first === 0xef && second === 0xbb && third === 0xbf) return read('utf-8');
    try {
        return read('utf-8');
    } catch {
        return read('gb18030');
    }
}
