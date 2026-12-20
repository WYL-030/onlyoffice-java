/** ISO 纸型对应的横向 PDF 点数和画布比例。@author WangYunL */
export const comparisonReportPapers = Object.freeze({
    A4: Object.freeze({ width: 841.89, height: 595.28, scale: 1 }),
    A3: Object.freeze({ width: 1190.55, height: 841.89, scale: Math.SQRT2 })
});

/** 将同规格的对照画面封装为所选横向纸型，交叉引用按实际字节计算。@author WangYunL */
export function comparisonReportPdf(images, width, height, bookmarks, paper = 'A4') {
    if (!images.length || !Number.isInteger(width) || width < 1 || !Number.isInteger(height) || height < 1) {
        throw new Error('没有可写入报告的页面。');
    }
    if (!Object.hasOwn(comparisonReportPapers, paper)) throw new Error('对照报告纸型无效。');
    const { width: pageWidth, height: pageHeight } = comparisonReportPapers[paper];
    return pdfFromJpegPages(images.map(image => ({ image, width, height, pageWidth, pageHeight })), bookmarks);
}

/**
 * 生成每页只含一个 JPEG 的 PDF，指定边距时等比居中，原有调用保持铺满页面。
 * @param {object[]} images 图像、像素宽高、页面点数和可选的最小边距点数。
 * @param {object[]} bookmarks 已有的页书签清单。
 * @returns {Blob} 完整 PDF。
 * @author WangYunL 2026-12-20
 */
export function pdfFromJpegPages(images, bookmarks = []) {
    if (!images.length) throw new Error('没有可写入 PDF 的页面。');
    if (bookmarks.length && bookmarks.length !== images.length) throw new Error('报告页数与书签不一致。');
    const encoder = new TextEncoder();
    const parts = [];
    const offsets = [0];
    let length = 0;

    function append(value) {
        const bytes = typeof value === 'string' ? encoder.encode(value) : value;
        parts.push(bytes);
        length += bytes instanceof Blob ? bytes.size : bytes.byteLength;
    }

    function object(number, dictionary, stream) {
        offsets[number] = length;
        append(`${number} 0 obj\n${dictionary}\n`);
        if (stream) {
            append('stream\n');
            append(stream);
            append('\nendstream\n');
        }
        append('endobj\n');
    }

    append('%PDF-1.4\n');
    append(Uint8Array.of(37, 226, 227, 207, 211, 10));
    const entries = bookmarks.flatMap((title, pageIndex) => title ? [{ title, pageIndex }] : []);
    const outline = 3 + images.length * 3;
    const outlineRef = entries.length ? ` /Outlines ${outline} 0 R /PageMode /UseOutlines` : '';
    object(1, `<< /Type /Catalog /Pages 2 0 R${outlineRef} >>`);
    const pages = images.map((_, index) => `${3 + index * 3} 0 R`).join(' ');
    object(2, `<< /Type /Pages /Count ${images.length} /Kids [ ${pages} ] >>`);
    for (const [index, item] of images.entries()) {
        const { image, width, height } = item;
        if (image.type !== 'image/jpeg' || !image.size || ![width, height].every(size => Number.isInteger(size) && size > 0)) {
            throw new Error('PDF 页面图像无效。');
        }
        const pageWidth = physicalSize(item.pageWidth);
        const pageHeight = physicalSize(item.pageHeight);
        const placement = item.margin === undefined
            ? `${pageWidth} 0 0 ${pageHeight} 0 0` : centeredImage(item);
        const draw = encoder.encode(`q\n${placement} cm\n/Snapshot Do\nQ\n`);
        const page = 3 + index * 3;
        const graphic = page + 1;
        const content = page + 2;
        object(page, `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${pageWidth} ${pageHeight}] /Resources << /XObject << /Snapshot ${graphic} 0 R >> >> /Contents ${content} 0 R >>`);
        object(graphic, `<< /Type /XObject /Subtype /Image /Width ${width} /Height ${height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${image.size} >>`, image);
        object(content, `<< /Length ${draw.byteLength} >>`, draw);
    }
    if (entries.length) writeBookmarks(object, entries, outline);
    const xref = length;
    append(`xref\n0 ${offsets.length}\n0000000000 65535 f \n`);
    for (const offset of offsets.slice(1)) append(`${String(offset).padStart(10, '0')} 00000 n \n`);
    append(`trailer\n<< /Size ${offsets.length} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`);
    return new Blob(parts, { type: 'application/pdf' });
}

/** 备注续页可以没有书签，保留画面书签对应的实际 PDF 页下标。@author WangYunL */
function writeBookmarks(object, entries, root) {
    const total = entries.length;
    object(root, `<< /Type /Outlines /First ${root + 1} 0 R /Last ${root + total} 0 R /Count ${total} >>`);
    entries.forEach(({ title, pageIndex }, index) => {
        const entry = root + index + 1;
        const prev = index ? ` /Prev ${entry - 1} 0 R` : '';
        const next = index + 1 < total ? ` /Next ${entry + 1} 0 R` : '';
        object(entry, `<< /Title <${unicodeHex(title)}> /Parent ${root} 0 R${prev}${next} /Dest [${3 + pageIndex * 3} 0 R /Fit] >>`);
    });
}

function unicodeHex(text) {
    const units = ['FEFF'];
    for (let i = 0; i < text.length; i++) {
        units.push(text.charCodeAt(i).toString(16).padStart(4, '0'));
    }
    return units.join('');
}

/**
 * 在可用纸面内等比放置图片，保留居中产生的额外留白。
 * @param {object} page JPEG 像素尺寸、页面尺寸和最小边距，页面单位为点。
 * @returns {string} PDF 变换矩阵的六个数值。
 * @author WangYunL 2026-12-20
 */
function centeredImage({ width, height, pageWidth, pageHeight, margin }) {
    if (!Number.isFinite(margin) || margin < 0 || 2 * margin >= Math.min(pageWidth, pageHeight)) {
        throw new Error('PDF 页边距超出纸张范围。');
    }
    const scale = Math.min((pageWidth - 2 * margin) / width, (pageHeight - 2 * margin) / height);
    const w = width * scale;
    const h = height * scale;
    return [physicalSize(w), 0, 0, physicalSize(h), ((pageWidth - w) / 2).toFixed(4), ((pageHeight - h) / 2).toFixed(4)].join(' ');
}

function physicalSize(size) {
    if (!Number.isFinite(size) || size < 0.001 || size > 1000000) throw new Error('PDF 页面尺寸无效。');
    return size.toFixed(4);
}
