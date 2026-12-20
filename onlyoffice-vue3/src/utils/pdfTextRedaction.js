import { loadPdfPreview } from './pdfPreviewViewer.js';

const sampleScale = 1.5;
const padding = 3;

/** 使用 PDF.js 原生搜索的字符偏移，保留它的跨文字段和 Unicode 匹配行为。@author WangYunL */
async function findOffsets(pdf, pages, query, caseSensitive, viewer, signal, progress) {
    const bus = new viewer.EventBus();
    const link = { page: 1, pagesCount: pages.length };
    const controller = new viewer.PDFFindController({ linkService: link, eventBus: bus,
        delay: 0, updateMatchesCountOnProgress: false });
    let skipped = 0;
    let scanned = 0;
    controller.setDocument({
        async getPage(index) {
            return {
                async getTextContent(options) {
                    try {
                        signal.throwIfAborted();
                        const page = await pdf.getPage(pages[index - 1]);
                        return await page.getTextContent(options);
                    } catch (failure) {
                        if (!signal.aborted) skipped++;
                        throw failure;
                    } finally {
                        if (!signal.aborted) progress('search', ++scanned, pages.length);
                    }
                }
            };
        }
    });
    let cancel;
    try {
        signal.throwIfAborted();
        await new Promise((resolve, reject) => {
            cancel = () => reject(signal.reason);
            signal.addEventListener('abort', cancel, { once: true });
            bus.on('updatefindmatchescount', resolve, { signal });
            bus.dispatch('find', { query, type: 'again', caseSensitive, entireWord: false, highlightAll: false,
                findPrevious: false, matchDiacritics: false });
        });
        const offsets = pages.map((page, index) => ({
            page, starts: controller.pageMatches[index] || [], lengths: controller.pageMatchesLength[index] || []
        })).filter(item => item.starts.length);
        return { offsets, skipped };
    } finally {
        signal.removeEventListener('abort', cancel);
        controller.setDocument(null);
    }
}

/** 用离屏文字层计算实际文字矩形，旋转和裁切沿用 PDF.js 视口。@author WangYunL */
function layoutSurface(viewport) {
    const frame = document.createElement('div');
    Object.assign(frame.style, {
        position: 'fixed', left: '-20000px', top: '0', visibility: 'hidden',
        pointerEvents: 'none', width: `${viewport.width}px`, height: `${viewport.height}px`
    });
    frame.setAttribute('aria-hidden', 'true');
    frame.style.setProperty('--total-scale-factor', String(viewport.scale * viewport.userUnit));
    frame.style.setProperty('--scale-round-x', '0.000001px');
    frame.style.setProperty('--scale-round-y', '0.000001px');
    const layer = document.createElement('div');
    layer.className = 'textLayer';
    frame.append(layer);
    document.body.append(frame);
    return { frame, layer };
}

function normalRect(rect, bounds) {
    const fraction = (position, start, length) => Math.max(0, Math.min(1, (position - start) / length));
    return {
        left: fraction(rect.left - padding, bounds.left, bounds.width),
        top: fraction(rect.top - padding, bounds.top, bounds.height),
        right: fraction(rect.right + padding, bounds.left, bounds.width),
        bottom: fraction(rect.bottom + padding, bounds.top, bounds.height)
    };
}

function textSegments(textLayer) {
    let end = 0;
    return textLayer.textContentItemsStr.map((value, index) => {
        const start = end;
        end += value.length;
        return { start, end, node: textLayer.textDivs[index]?.firstChild };
    }).filter(item => item.node && item.node.nodeType === Node.TEXT_NODE && item.end > item.start);
}

function hitRectangles(segments, start, end, bounds) {
    const regions = [];
    const range = document.createRange();
    let low = 0;
    let high = segments.length;
    while (low < high) {
        const middle = (low + high) >>> 1;
        if (segments[middle].end <= start) low = middle + 1;
        else high = middle;
    }
    for (let index = low; index < segments.length && segments[index].start < end; index++) {
        const item = segments[index];
        range.setStart(item.node, Math.max(start, item.start) - item.start);
        range.setEnd(item.node, Math.min(end, item.end) - item.start);
        for (const rect of range.getClientRects()) {
            if (rect.width <= 0 || rect.height <= 0) continue;
            const region = normalRect(rect, bounds);
            if (region.left < region.right && region.top < region.bottom) regions.push(region);
        }
    }
    return regions;
}

async function locateMatches(pdf, entry, api, signal) {
    const page = await pdf.getPage(entry.page);
    try {
        const text = await page.getTextContent({ disableNormalization: true });
        signal.throwIfAborted();
        const viewport = page.getViewport({ scale: sampleScale });
        const { frame, layer } = layoutSurface(viewport);
        let textLayer;
        const cancel = () => textLayer?.cancel();
        signal.addEventListener('abort', cancel, { once: true });
        try {
            textLayer = new api.TextLayer({ textContentSource: text, container: layer, viewport });
            await textLayer.render();
            signal.throwIfAborted();
            const segments = textSegments(textLayer);
            const bounds = frame.getBoundingClientRect();
            return entry.starts.map((start, index) => {
                const end = start + entry.lengths[index];
                return { page: entry.page, id: `${entry.page}:${start}:${end}`,
                    rectangles: hitRectangles(segments, start, end, bounds) };
            });
        } finally {
            signal.removeEventListener('abort', cancel);
            frame.remove();
        }
    } finally {
        page.cleanup();
    }
}

/** 先找匹配页再排版定位，仅将有实际画面坐标的候选交给操作者。@author WangYunL */
export async function findRedactionCandidates(pdf, options, signal, progress) {
    const { pages, query, caseSensitive } = options;
    const { api, viewer } = await loadPdfPreview();
    const { offsets, skipped } = await findOffsets(pdf, pages, query, caseSensitive, viewer, signal, progress);
    const candidates = [];
    let unpositioned = 0;
    let located = 0;
    for (const entry of offsets) {
        signal.throwIfAborted();
        try {
            const matches = await locateMatches(pdf, entry, api, signal);
            for (const match of matches) {
                if (match.rectangles.length) candidates.push(match);
                else unpositioned++;
            }
        } catch {
            signal.throwIfAborted();
            unpositioned += entry.starts.length;
        }
        progress('layout', ++located, offsets.length);
    }
    return { candidates, skipped, unpositioned };
}
