import { packStoredZip } from './storedZip.js';

const maximumCharacters = 8 * 1024 * 1024;
export const pdfTextArchivePageLimit = 1000;

/** 逐个读取所选物理页，取消时停止当前文字流并丢弃已读片段。@author WangYunL */
export async function collectPdfExportText(pdf, pages, signal, progress) {
    const records = [];
    let characters = 0;
    let textPages = 0;
    for (const [index, number] of pages.entries()) {
        signal.throwIfAborted();
        const page = await pdf.getPage(number);
        signal.throwIfAborted();
        const reader = page.streamTextContent().getReader();
        const cancel = () => { void reader.cancel().catch(() => {}); };
        signal.addEventListener('abort', cancel, { once: true });
        const parts = [];
        try {
            while (true) {
                const { done, value } = await reader.read();
                signal.throwIfAborted();
                if (done) break;
                for (const item of value.items) {
                    if (typeof item.str !== 'string') continue;
                    parts.push(item.str);
                    if (item.hasEOL) parts.push('\n');
                    characters += item.str.length + Number(Boolean(item.hasEOL));
                    if (characters > maximumCharacters) throw new Error('所选页文字较多，请缩小页段后分批导出。');
                }
            }
        } finally {
            cancel();
            signal.removeEventListener('abort', cancel);
            reader.releaseLock();
        }
        const text = parts.join('').trim();
        if (text) textPages++;
        records.push({ page: number, text });
        progress(index + 1);
    }
    return { records, textPages };
}

/** 预览和 TXT 共用原有分页标题，仅拼接含文字的页。@author WangYunL */
export function formatPdfExportText(records) {
    return records.filter(item => item.text).map(({ page, text }) => `第 ${page} 页\n${text}`).join('\n\n');
}

/** ZIP 条目按选页顺序写入，空页也有对应文件，方便按物理页码回查。@author WangYunL */
export function packPdfTextArchive(sourceFileName, records, signal) {
    const width = String(Math.max(...records.map(record => record.page))).length;
    const pages = [];
    const files = records.map(({ page, text }) => {
        const name = `第${String(page).padStart(width, '0')}页.txt`;
        pages.push({ page, fileName: name, hasText: Boolean(text) });
        return { name, blob: new Blob([text], { type: 'text/plain;charset=utf-8' }) };
    });
    const manifest = JSON.stringify({ schemaVersion: 1, sourceFileName, pages }, null, 2);
    files.push({ name: '页码清单.json', blob: new Blob([manifest, '\n'], { type: 'application/json;charset=utf-8' }) });
    return packStoredZip(files, signal);
}
