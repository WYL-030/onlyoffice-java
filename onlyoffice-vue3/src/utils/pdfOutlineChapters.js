import { collectPdfOutline, pdfOutlinePage } from './pdfPreviewViewer.js';

const chapterLimit = 1024;
const batchSize = 32;

/** 解析当前 PDF 的目录，按下一个更靠后的同级或上级标题计算章节终点。@author WangYunL */
export async function readPdfOutlineChapters(pdf, signal) {
    const entries = collectPdfOutline(await pdf.getOutline());
    signal.throwIfAborted();
    if (entries.length > chapterLimit) throw new Error('PDF 目录项过多，可直接填写页码。');
    const byId = new Map();
    for (const entry of entries) {
        const parent = byId.get(entry.parent);
        entry.path = parent ? parent.path + ' / ' + entry.title : entry.title;
        byId.set(entry.id, entry);
    }
    for (let start = 0; start < entries.length; start += batchSize) {
        await Promise.all(entries.slice(start, start + batchSize).map(async entry => {
            if (entry.dest) entry.page = await pdfOutlinePage(pdf, entry.dest).catch(() => null);
        }));
        signal.throwIfAborted();
    }

    // 自身没有可跳转页的父标题，采用目录顺序中第一个有效子标题。@author WangYunL
    for (let index = entries.length - 1; index >= 0; index--) {
        const entry = entries[index];
        entry.first = entry.page || entry.childFirst;
        const parent = byId.get(entry.parent);
        if (parent && entry.first) parent.childFirst = entry.first;
    }
    const chapters = entries.filter(entry => entry.first);
    return chapters.map((chapter, index) => {
        let last = pdf.numPages;
        for (let next = index + 1; next < chapters.length; next++) {
            const boundary = chapters[next];
            if (boundary.depth <= chapter.depth && boundary.first > chapter.first) {
                last = boundary.first - 1;
                break;
            }
        }
        return { id: chapter.id, title: chapter.path, first: chapter.first, last };
    });
}
