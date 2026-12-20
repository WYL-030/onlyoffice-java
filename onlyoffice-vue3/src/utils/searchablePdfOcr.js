import { request, encode } from '@/api/http.js';
import { loadPdfApi, openPdfDocument } from './pdfPreviewViewer.js';
import { cropOcrCanvas, largeOcrTextScale, rasterPdfPage } from './ocrRaster.js';
import { paddleOcr, recognizePaddlePage, serverOcrRecognizers } from './workspaceOcr.js';

export const searchablePdfPageLimit = 30;
const maxPages = 300;
const maxSource = 48 * 1024 * 1024;

/** 识别任务绑定同一次读取的 PDF 字节和摘要，浏览器取消时释放本地加载。@author WangYunL */
export async function openOcrSource(file, signal) {
    const api = await loadPdfApi();
    signal.throwIfAborted();
    const { blob, headers } = await request(`documents/${encode(file.id)}/searchable-pdf/source`, { binary: true, includeHeaders: true, signal });
    const digest = headers.get('X-Office-Source-Digest');
    if (!/^[0-9a-f]{64}$/.test(digest || '') || blob.size > maxSource) throw new Error('无法读取有效的 PDF 快照。');
    const data = new Uint8Array(await blob.arrayBuffer());
    signal.throwIfAborted();
    const task = openPdfDocument(api, { data });
    const close = () => { void task.destroy().catch(() => {}); };
    let passwordRequired = false;
    signal.addEventListener('abort', close, { once: true });
    task.onPassword = () => { passwordRequired = true; close(); };
    try {
        const pdf = await task.promise;
        signal.throwIfAborted();
        if (pdf.numPages > maxPages) throw new Error('源 PDF 不能超过 300 页。');
        return { pdf, digest, close };
    } catch (error) {
        close();
        if (passwordRequired || error?.name === 'PasswordException') throw new Error('请先解锁 PDF 再生成可搜索副本。');
        throw error;
    } finally {
        signal.removeEventListener('abort', close);
    }
}

/** 可搜索文字层的各引擎共用空白和控制字符规则。@author WangYunL */
function normalizeLineText(text) {
    return text.replace(/\p{Cc}/gu, ' ').trim().replace(/(\p{Script=Han})\s+(?=\p{Script=Han})/gu, '$1');
}

/** Tesseract 提供行框，归一化后只传文字和四个坐标。@author WangYunL */
function normalizeLines(lines, width, height) {
    const clamp = value => Math.max(0, Math.min(1, value));
    return lines.map(line => ({
        text: normalizeLineText(line.text),
        x0: clamp(line.bbox.x0 / width), x1: clamp(line.bbox.x1 / width),
        y0: clamp(line.bbox.y0 / height), y1: clamp(line.bbox.y1 / height)
    })).filter(line => line.text && line.x1 > line.x0 && line.y1 > line.y0);
}

/** 远端引擎只识别行内文字，PDF 定位仍由裁切前已有的行框提供。@author WangYunL */
async function recognizeServerLines(canvas, lines, signal, engineName, log) {
    const recognize = serverOcrRecognizers[engineName];
    const recognized = [];
    let fallbackLines = 0;
    for (const [index, line] of lines.entries()) {
        signal.throwIfAborted();
        log?.({ status: 'recognizing server line', engine: engineName, line: index + 1, total: lines.length });
        const cropped = cropOcrCanvas(canvas, {
            x0: Math.floor(line.x0 * canvas.width), y0: Math.floor(line.y0 * canvas.height),
            x1: Math.ceil(line.x1 * canvas.width), y1: Math.ceil(line.y1 * canvas.height)
        });
        let text = '';
        if (cropped) {
            try {
                text = normalizeLineText(await recognize(cropped, signal, 'line'));
            } finally {
                cropped.width = 0;
                cropped.height = 0;
            }
        }
        if (!text) fallbackLines++;
        recognized.push(text ? { ...line, text } : line);
    }
    return { lines: recognized, fallbackLines };
}

/** PaddleOCR 直接识别整页及行框，其他引擎沿用原有的大字采样和行框。@author WangYunL */
async function recognizePage(pdf, page, number, engine, signal, engineName, log) {
    const first = await rasterPdfPage(pdf, number, signal);
    let resized;
    try {
        if (engineName === paddleOcr) {
            const { lines } = await recognizePaddlePage(first, signal);
            return { lines, fallbackLines: 0 };
        }
        const raw = await engine.recognizeLines(first);
        let lines = normalizeLines(raw, first.width, first.height);
        let canvas = first;
        const ratio = largeOcrTextScale(raw);
        if (ratio !== 1) {
            const scale = first.width / page.getViewport({ scale: 1 }).width * ratio;
            resized = await rasterPdfPage(pdf, number, signal, scale);
            const alternative = normalizeLines(await engine.recognizeLines(resized), resized.width, resized.height);
            if (alternative.length >= lines.length) {
                lines = alternative;
                canvas = resized;
            }
        }
        if (serverOcrRecognizers[engineName]) return await recognizeServerLines(canvas, lines, signal, engineName, log);
        return { lines, fallbackLines: 0 };
    } finally {
        if (resized) {
            resized.width = 0;
            resized.height = 0;
        }
        first.width = 0;
        first.height = 0;
        page.cleanup();
    }
}

/** 本批固定引擎和语言，跳过已有文字的页，按需启动浏览器的行框识别。@author WangYunL */
export async function recognizeSearchablePages(pdf, selection, signal, onPage, log, language, engineName) {
    let engine;
    const pages = [];
    let existing = 0;
    let empty = 0;
    let fallbackLines = 0;
    try {
        for (const number of selection) {
            signal.throwIfAborted();
            onPage(number);
            const page = await pdf.getPage(number);
            const content = await page.getTextContent();
            if (content.items.some(item => item.str?.trim())) {
                existing++;
                continue;
            }
            if (!engine && engineName !== paddleOcr) {
                const { createLocalOcr } = await import('./localOcr.js');
                engine = await createLocalOcr(signal, log, language);
            }
            const result = await recognizePage(pdf, page, number, engine, signal, engineName, log);
            const { lines } = result;
            fallbackLines += result.fallbackLines;
            if (lines.length) pages.push({ number, lines });
            else empty++;
        }
        return { pages, existing, empty, fallbackLines };
    } finally {
        engine?.close();
    }
}
