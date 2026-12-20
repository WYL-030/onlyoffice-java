import pdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?url';
import { PdfPreviewAssets } from './pdfPreviewAssets.js';
import { pdfAnnotationControls, verifyAnnotationSource } from './pdfAnnotationControls.js';

/** 延迟加载同一版本的 PDF.js 渲染器和阅读器组件，沿用本地字体与解码资源。@author WangYunL */
export async function loadPdfPreview() {
    // 阅读器入口初始化依赖渲染器提供的 pdfjsLib，先等 API 就绪可避免冷启动竞争。@author WangYunL
    const [api] = await Promise.all([loadPdfApi(), import('pdfjs-dist/web/pdf_viewer.css')]);
    const viewer = await import('pdfjs-dist/web/pdf_viewer.mjs');
    return { api, viewer };
}

/** PDF 预览和双栏比较共用同一套 Worker 与本地解码资源。@author WangYunL */
export async function loadPdfApi() {
    const api = await import('pdfjs-dist');
    api.GlobalWorkerOptions.workerSrc = pdfWorker;
    return api;
}

export function openPdfDocument(api, options) {
    return api.getDocument({ ...options, isEvalSupported: false, enableXfa: false, useWorkerFetch: false,
        cMapPacked: true, BinaryDataFactory: PdfPreviewAssets });
}

/** PDF 的空权限表表示未限制，无法读取权限时禁止提取内容。@author WangYunL */
export function pdfAllowsContentCopy(api, permissions) {
    return permissions === null || Boolean(permissions?.has(api.PermissionFlag.COPY));
}

/** 每次预览独立注册导航、文字查找和画布，关闭时统一释放监听与文档。@author WangYunL */
export function createPdfPreview({ api, viewer: components }, source, container, callbacks, httpHeaders,
    { editing = false, useInitialView = false } = {}) {
    const lifecycle = new AbortController();
    const eventBus = new components.EventBus();
    const linkService = new components.PDFLinkService({ eventBus });
    linkService.externalLinkEnabled = false;
    const findController = new components.PDFFindController({ eventBus, linkService, updateMatchesCountOnProgress: false });
    const Viewer = useInitialView ? components.PDFViewer : components.PDFSinglePageViewer;
    const viewer = new Viewer({
        container, eventBus, linkService, findController, abortSignal: lifecycle.signal,
        annotationMode: api.AnnotationMode.ENABLE,
        annotationEditorMode: editing ? api.AnnotationEditorType.NONE : api.AnnotationEditorType.DISABLE,
        annotationEditorHighlightColors: editing ? 'yellow=#fff066,green=#74e3a6,blue=#8dccff,pink=#ffadc6' : undefined,
        enableAutoLinking: false, enablePermissions: true, maxCanvasPixels: 12000000
    });
    linkService.setViewer(viewer);
    let scale = 'page-width';
    let width = 0;
    let height = 0;
    let initialView;
    let preferredPage = 0;
    let reportedPage = 1;
    /** 容器尺寸改变时重新计算自适应比例，固定百分比由使用者保持。@author WangYunL */
    const fitObserver = new ResizeObserver(([entry]) => {
        const { width: nextWidth, height: nextHeight } = entry.contentRect;
        const refit = (scale === 'page-width' && nextWidth !== width)
            || (scale === 'page-fit' && (nextWidth !== width || nextHeight !== height));
        width = nextWidth;
        height = nextHeight;
        if (refit && width > 0 && height > 0 && viewer.pagesCount) viewer.currentScaleValue = scale;
    });
    fitObserver.observe(container);

    const on = (name, action) => eventBus.on(name, action, { signal: lifecycle.signal });
    on('pagesinit', () => {
        if (useInitialView) applyPdfLayout(components, viewer, initialView);
        callbacks.initialized(viewer.pagesCount, initialView);
    });
    /** 跳到同一双页的后一页时，PDF.js 可能在重绘后回报跨页中的先显示页。@author WangYunL */
    function reportPage(pageNumber) {
        if (pageNumber !== reportedPage) {
            reportedPage = pageNumber;
            callbacks.pageChanged(pageNumber);
        }
    }

    function sameSpread(first, second) {
        const group = viewer.getPageView(first - 1)?.div.parentElement;
        return group?.classList.contains('spread') && group === viewer.getPageView(second - 1)?.div.parentElement;
    }

    function preferPage(pageNumber) {
        preferredPage = useInitialView && viewer.spreadMode !== components.SpreadMode.NONE ? pageNumber : 0;
    }

    on('pagechanging', ({ pageNumber }) => {
        if (preferredPage && preferredPage !== pageNumber && !sameSpread(preferredPage, pageNumber)) preferredPage = 0;
        reportPage(preferredPage || pageNumber);
        // 等页码和链接落点处理完毕，再根据新页的尺寸计算整页比例。@author WangYunL
        if (scale === 'page-fit') queueMicrotask(() => {
            if (!lifecycle.signal.aborted && scale === 'page-fit' && viewer.currentPageNumber === pageNumber) {
                viewer.currentScaleValue = scale;
            }
        });
    });
    on('pagerendered', ({ pageNumber, cssTransform, error }) => {
        if (!error && !cssTransform && scale === 'page-fit' && viewer.currentPageNumber === pageNumber) {
            viewer.currentScaleValue = scale;
        }
        if (!cssTransform) callbacks.pageRendered(error);
    });
    const onMatches = ({ matchesCount }) => callbacks.matches(findController.state?.query, matchesCount);
    on('updatefindmatchescount', onMatches);
    on('updatefindcontrolstate', event => {
        if (event.state !== components.FindState.PENDING) onMatches(event);
    });

    const editor = editing ? pdfAnnotationControls(api, viewer, eventBus, lifecycle.signal, callbacks) : null;
    if (useInitialView) {
        // 原生链接会自行选择目标，点击时释放此前显式选择的双页位置。@author WangYunL
        container.addEventListener('click', event => {
            if (event.target.closest?.('.linkAnnotation a')) preferredPage = 0;
        }, { capture: true, signal: lifecycle.signal });
    }
    const input = typeof source === 'string' ? { url: source, httpHeaders } : { data: source };
    const task = openPdfDocument(api, input);
    let passwordNeeded = false;
    if (editing) task.onPassword = () => { passwordNeeded = true; void task.destroy().catch(() => {}); };
    else if (callbacks.password) task.onPassword = (submit, reason) => {
        if (!lifecycle.signal.aborted) callbacks.password(submit, reason === api.PasswordResponses.INCORRECT_PASSWORD);
    };
    const promise = task.promise.then(async (documentPdf) => {
        if (editing) {
            await verifyAnnotationSource(api, documentPdf);
            documentPdf.annotationStorage.onSetModified = () => callbacks.modified?.();
        }
        if (callbacks.permissions && !lifecycle.signal.aborted) {
            const permissions = await documentPdf.getPermissions().catch(() => undefined);
            if (!lifecycle.signal.aborted) callbacks.permissions(Boolean(permissions), pdfAllowsContentCopy(api, permissions));
        }
        if (useInitialView && !lifecycle.signal.aborted) initialView = await readPdfInitialView(documentPdf);
        if (!lifecycle.signal.aborted) {
            if (useInitialView) container.dir = initialView?.rtl ? 'rtl' : 'ltr';
            linkService.setDocument(documentPdf);
            viewer.setDocument(documentPdf);
        }
        return documentPdf;
    }).catch(failure => {
        if (passwordNeeded) throw new Error('请先提供可批注的无密码 PDF。');
        throw failure;
    });
    return {
        promise,
        editor,
        goTo(page) {
            if (!Number.isInteger(page) || page < 1 || page > viewer.pagesCount) return;
            preferPage(page);
            viewer.currentPageNumber = page;
            if (preferredPage) reportPage(page);
        },
        locateComment(page, rect) {
            if (!Number.isInteger(page) || page < 1 || page > viewer.pagesCount) return;
            preferPage(page);
            if (!Array.isArray(rect) || rect.length !== 4 || !rect.every(Number.isFinite) || rect[2] <= rect[0] || rect[3] <= rect[1]) {
                viewer.currentPageNumber = page;
            } else {
                // 使用 PDF.js 的矩形导航转换旋转及裁切后的坐标，保留当前缩放。@author WangYunL
                viewer.scrollPageIntoView({ pageNumber: page, destArray: [null, { name: 'FitR' }, ...rect],
                    ignoreDestinationZoom: true, center: 'both' });
            }
            if (preferredPage) reportPage(page);
        },
        zoom(value) {
            scale = value;
            viewer.currentScaleValue = value;
        },
        /** 附加方向只影响当前阅读器画布。@author WangYunL */
        rotate(degrees) { viewer.pagesRotation = degrees; },
        clearSearch() { eventBus.dispatch('findbarclose', {}); },
        /** 使用 PDF.js 原生查找语义，结果按页面汇总，不重新提取文字。@author WangYunL */
        search(query, again, previous, { caseSensitive = false, entireWord = false } = {}) {
            preferredPage = 0;
            eventBus.dispatch('find', { query, type: again ? 'again' : 'optionschange', highlightAll: true,
                caseSensitive, entireWord, findPrevious: previous, matchDiacritics: false });
        },
        matchingPages() {
            return findController.pageMatches.flatMap((entries, index) =>
                entries?.length ? [{ number: index + 1, count: entries.length }] : []);
        },
        destroy() {
            fitObserver.disconnect();
            viewer.setDocument(null);
            linkService.setDocument(null);
            if (useInitialView) container.removeAttribute('dir');
            lifecycle.abort();
            void viewer.l10n.destroy().catch(() => {});
            void task.destroy().catch(() => {});
        }
    };
}

/** 只采纳已保存的内部页目标与标准视图，打开动作的其它类型不参与导航。@author WangYunL */
async function readPdfInitialView(documentPdf) {
    const [layout, mode, preferences, opening] = await Promise.all([
        documentPdf.getPageLayout().catch(() => null),
        documentPdf.getPageMode().catch(() => null),
        documentPdf.getViewerPreferences().catch(() => null),
        documentPdf.getOpenAction().catch(() => null)
    ]);
    let destination = opening?.get('dest');
    if (typeof destination === 'string') destination = await documentPdf.getDestination(destination).catch(() => null);
    const page = await pdfOutlinePage(documentPdf, destination).catch(() => null);
    const view = destination?.[1]?.name;
    const scales = { Fit: 'page-fit', FitB: 'page-fit', FitH: 'page-width', FitBH: 'page-width' };
    const sidebars = { UseOutlines: 'outline', UseThumbs: 'thumbnails', UseAttachments: 'attachments' };
    return { layout, page, scale: page && Object.hasOwn(scales, view) ? scales[view] : null,
        sidebar: Object.hasOwn(sidebars, mode) ? sidebars[mode] : '', rtl: preferences?.get('Direction') === 'R2L' };
}

/** 将 PDF 的单页、连续和双页布置交给 PDF.js 原生阅读器。@author WangYunL */
function applyPdfLayout({ ScrollMode, SpreadMode }, viewer, initialView) {
    const { layout, rtl } = initialView ?? {};
    const continuous = layout === 'OneColumn' || layout?.startsWith('TwoColumn');
    viewer.scrollMode = continuous ? ScrollMode.VERTICAL : ScrollMode.PAGE;
    if (layout?.startsWith('Two')) {
        const firstOnLeft = layout.endsWith('Left');
        viewer.spreadMode = firstOnLeft === !rtl ? SpreadMode.ODD : SpreadMode.EVEN;
    }
}

/** 保留内部目标及其标题层级，外部动作和链接仅可作为分组标题。@author WangYunL */
export function collectPdfOutline(entries) {
    const result = [];
    const stack = (entries || []).map(item => ({ item, depth: 0, parent: null })).reverse();
    while (stack.length) {
        const { item, depth, parent } = stack.pop();
        const id = result.length;
        result.push({ id, parent, depth, title: item.title || '未命名章节', dest: item.dest, hasChildren: false });
        for (let index = item.items.length - 1; index >= 0; index--) {
            stack.push({ item: item.items[index], depth: depth + 1, parent: id });
        }
    }
    for (let index = result.length - 1; index >= 0; index--) {
        const { parent, dest, hasChildren } = result[index];
        if (parent !== null && (dest || hasChildren)) result[parent].hasChildren = true;
    }
    return result.filter(item => item.dest || item.hasChildren);
}

/** 标准 PDF 目录可用命名目标、页码索引或间接对象引用。@author WangYunL */
export async function pdfOutlinePage(documentPdf, destination) {
    const resolved = typeof destination === 'string' ? await documentPdf.getDestination(destination) : destination;
    const target = resolved?.[0];
    if (target == null) return null;
    const index = Number.isInteger(target) ? target : await documentPdf.getPageIndex(target);
    return Number.isInteger(index) && index >= 0 && index < documentPdf.numPages ? index + 1 : null;
}

/** 仅使用有效的 PDF 页码标签，标准物理页码无需重复展示。@author WangYunL */
export async function readPdfPageLabels(documentPdf) {
    const labels = await documentPdf.getPageLabels().catch(() => null);
    if (!Array.isArray(labels) || labels.length !== documentPdf.numPages || !labels.every(label => typeof label === 'string')) return [];
    return labels.some((label, index) => label.trim() && label !== String(index + 1)) ? labels : [];
}
