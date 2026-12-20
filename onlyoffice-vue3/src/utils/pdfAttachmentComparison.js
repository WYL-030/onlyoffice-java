import { scanPdfEmbeddedFiles } from './pdfEmbeddedFiles.js';
import { loadPdfApi, pdfAllowsContentCopy } from './pdfPreviewViewer.js';

function groupByName(items) {
    const groups = new Map();
    for (const item of items) {
        const group = groups.get(item.sourceName) || [];
        group.push(item);
        groups.set(item.sourceName, group);
    }
    return groups;
}

async function readGroup(pdf, items, signal) {
    const files = [];
    for (const item of items) {
        signal.throwIfAborted();
        let bytes;
        try {
            const data = await pdf.getAttachmentContent(item.id);
            if (data instanceof Uint8Array) bytes = data;
        } catch {
            signal.throwIfAborted();
        }
        signal.throwIfAborted();
        files.push({ item, bytes });
    }
    return files;
}

function sameBytes(left, right) {
    if (!left || !right || left.length !== right.length) return false;
    for (let i = 0; i < left.length; i++) {
        if (left[i] !== right[i]) return false;
    }
    return true;
}

function sameLocation(left, right, equivalentPages) {
    return left.page ? Boolean(right.page) && equivalentPages.get(left.page) === right.page : !right.page;
}

function sameDetails(left, right, equivalentPages) {
    return left.item.sourceDescription === right.item.sourceDescription && sameLocation(left.item, right.item, equivalentPages);
}

function describe(left, right, status) {
    const display = file => file && {
        page: file.item.page, description: file.item.description, size: file.bytes?.byteLength
    };
    return { name: (left || right).item.name, left: display(left), right: display(right), status };
}

function classify(left, right, equivalentPages) {
    if (!left.bytes || !right.bytes) return '待核对';
    if (!sameBytes(left.bytes, right.bytes)) return '内容修改';
    return sameDetails(left, right, equivalentPages) ? '相同' : '位置或说明修改';
}

/** 重名附件先保留内容和位置一致的配对，再匹配内容一致与位置一致的条目。@author WangYunL */
function pairGroup(left, right, equivalentPages, partial) {
    const rows = [];
    const rules = [
        (a, b) => sameDetails(a, b, equivalentPages) && sameBytes(a.bytes, b.bytes),
        (a, b) => sameBytes(a.bytes, b.bytes),
        (a, b) => sameDetails(a, b, equivalentPages),
        () => true
    ];
    for (const rule of rules) {
        for (let index = 0; index < left.length;) {
            const original = left[index];
            const match = right.findIndex(revised => rule(original, revised));
            if (match < 0) {
                index++;
                continue;
            }
            const [revised] = right.splice(match, 1);
            left.splice(index, 1);
            rows.push(describe(original, revised, classify(original, revised, equivalentPages)));
        }
    }
    for (const file of left) rows.push(describe(file, null, partial ? '待核对' : '删除'));
    for (const file of right) rows.push(describe(null, file, partial ? '待核对' : '新增'));
    return rows;
}

/** 正文页对用于校正物理页移位，二进制只在同名分组内保留并逐字节比较。@author WangYunL */
export async function comparePdfAttachments(documents, pagePairs, signal, progress) {
    const sides = ['left', 'right'];
    // 与单份 PDF 的附件清单保持相同的内容复制权限判断。@author WangYunL
    const [api, permissions] = await Promise.all([
        loadPdfApi(), Promise.all(sides.map(side => documents[side].getPermissions()))
    ]);
    signal.throwIfAborted();
    if (permissions.some(flags => !pdfAllowsContentCopy(api, flags))) return { restricted: true };
    const source = await Promise.all(sides.map(side => scanPdfEmbeddedFiles(documents[side], signal, page => progress(side, page))));
    const partial = source.some(report => report.catalogFailed || report.skipped || report.truncated);
    const [original, revised] = source.map(report => groupByName(report.items));
    const equivalentPages = new Map(pagePairs.filter(pair => pair.left && pair.right).map(pair => [pair.left, pair.right]));
    const rows = [];
    for (const name of new Set([...original.keys(), ...revised.keys()])) {
        const [left, right] = await Promise.all([
            readGroup(documents.left, original.get(name) || [], signal),
            readGroup(documents.right, revised.get(name) || [], signal)
        ]);
        rows.push(...pairGroup(left, right, equivalentPages, partial));
    }
    return { rows, partial };
}
