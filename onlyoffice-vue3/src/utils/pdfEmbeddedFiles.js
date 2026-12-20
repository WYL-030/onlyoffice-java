import { saveDownload } from './attachmentDownload.js';
import { packStoredZip } from './storedZip.js';

const maxEntries = 500;
const maxArchiveBytes = 64 * 1024 * 1024;

/** 使用 PDF.js 的附件标识，清单阶段不读取附件二进制。@author WangYunL */
export async function scanPdfEmbeddedFiles(pdf, signal, progress) {
    let catalog;
    let catalogFailed = false;
    try {
        catalog = await pdf.getAttachments();
    } catch {
        catalogFailed = true;
    }
    signal.throwIfAborted();
    const items = [];
    let skipped = 0;
    for (const [id, file] of catalog || []) {
        if (items.length === maxEntries) return { items, skipped, catalogFailed, truncated: true };
        items.push(attachmentItem(items.length, id, file));
    }

    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        let annotations = [];
        try {
            const page = await pdf.getPage(number);
            signal.throwIfAborted();
            annotations = await page.getAnnotations({ intent: 'display' });
        } catch {
            signal.throwIfAborted();
            skipped++;
        }
        signal.throwIfAborted();
        for (const annotation of annotations) {
            if (annotation.subtype !== 'FileAttachment') continue;
            if (items.length === maxEntries) return { items, skipped, catalogFailed, truncated: true };
            items.push(attachmentItem(items.length, annotation.fileId, annotation.file, number, annotation.rect));
        }
        progress(number);
    }
    return { items, skipped, catalogFailed, truncated: false };
}

function attachmentItem(index, id, file, page, rect) {
    // 对照使用原始名称和完整说明，现有清单与下载继续显示清理后的名称。@author WangYunL
    return {
        index, id, page, rect,
        sourceName: file?.rawFilename || file?.filename || '',
        sourceDescription: file?.description || '',
        name: safeAttachmentName(file?.filename, index + 1),
        description: typeof file?.description === 'string' ? file.description.trim().slice(0, 320) : ''
    };
}

/** 文件名只使用末段，清理 Windows 特殊字符、设备名和方向控制字符。@author WangYunL */
function safeAttachmentName(value, ordinal) {
    const leaf = String(value ?? '').split(/[/\\]/u).at(-1);
    const clean = leaf.replace(/[\p{Cc}<>:"|?*\u202a-\u202e\u2066-\u2069]/gu, '_')
        .replace(/^[.\s]+|[.\s]+$/gu, '');
    if (!clean || clean === 'unnamed') return '附件-' + ordinal;
    const extension = /\.[^.]{1,18}$/u.exec(clean)?.[0] || '';
    const stem = extension ? clean.slice(0, -extension.length) : clean;
    const prefix = /^(?:con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)/iu.test(stem) ? '附件-' : '';
    return prefix + Array.from(stem).slice(0, 100).join('') + extension;
}

/** 提取动作由用户主动触发，内容只保存到本机。@author WangYunL */
export async function savePdfEmbeddedFile(pdf, item, signal) {
    const content = await readAttachment(pdf, item, signal);
    signal.throwIfAborted();
    saveDownload(new Blob([content], { type: 'application/octet-stream' }), item.name);
}

async function readAttachment(pdf, item, signal) {
    signal.throwIfAborted();
    const content = await pdf.getAttachmentContent(item.id);
    signal.throwIfAborted();
    if (!(content instanceof Uint8Array)) throw new Error('PDF 中没有保存此附件的内容。');
    return content;
}

/** 同一个附件标识只打包一份，清单保留搜索结果中的每个引用位置。@author WangYunL */
export async function savePdfEmbeddedFileArchive(pdf, items, signal) {
    const files = [];
    const names = new Map();
    const locations = [];
    let bytes = 0;
    for (const item of items) {
        let name = names.get(item.id);
        if (!name) {
            let content;
            try {
                content = await readAttachment(pdf, item, signal);
            } catch {
                signal.throwIfAborted();
                throw new Error(`无法读取附件「${item.name}」，可以单独下载其余附件。`);
            }
            bytes += content.byteLength;
            if (bytes > maxArchiveBytes) throw new Error('附件合计超过 64 MB，请缩小搜索范围后分批下载。');
            // 顺序编号区分大小写或清理后同名的文件，并保留附件的扩展名。@author WangYunL
            name = `${String(files.length + 1).padStart(3, '0')}-${item.name}`;
            names.set(item.id, name);
            files.push({ name, blob: new Blob([content], { type: 'application/octet-stream' }) });
        }
        locations.push({ fileName: name, attachmentName: item.name, page: item.page ?? null, description: item.description });
    }
    const count = files.length;
    const manifest = JSON.stringify({ schemaVersion: 1, locations }, null, 2);
    files.push({ name: '附件清单.json', blob: new Blob([manifest, '\n'], { type: 'application/json;charset=utf-8' }) });
    const archive = await packStoredZip(files, signal);
    signal.throwIfAborted();
    saveDownload(archive, 'PDF-附件.zip');
    return count;
}
