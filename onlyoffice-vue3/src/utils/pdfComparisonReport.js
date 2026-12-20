import { encodeComparisonCsv } from './comparisonExportFiles.js';
import { comparisonReportPapers, comparisonReportPdf } from './comparisonReportPdf.js';
import { releaseCanvas, releaseComparisonPair } from './pdfComparisonRenderer.js';
import { formatDate } from './format.js';
import { markSpeakerNoteLines, speakerNoteLabels } from './presentationSpeakerNotes.js';
import { presentationLinkCountText, summarizePresentationLinks } from './presentationLinkComparison.js';
import { slideTransitionSummary } from './presentationTransitions.js';
import { slideAnimationSummary } from './presentationAnimations.js';
import { packStoredZip } from './storedZip.js';

export const pdfComparisonLabels = { same: '未见变化', changed: '页面变化', added: '新增页', removed: '移除页' };
export const slideComparisonLabels = { same: '未见变化', changed: '幻灯片变化', added: '新增幻灯片', removed: '移除幻灯片', moved: '顺序移动' };

/** 临时手动对照不占用自动清单的组号。@author WangYunL */
export function comparisonGroupLabel({ pair, number }) {
    return pair.manual ? '手动页对' : `第${number}组`;
}
const width = 1900;
const height = 1344;
const margin = 52;
const gap = 24;
const cardWidth = (width - 2 * margin - gap) / 2;
const font = '"Microsoft YaHei", "Noto Sans CJK SC", system-ui, sans-serif';
const maxReportBytes = 64 * 1024 * 1024;
const colors = { ink: '#182844', muted: '#475772', line: '#dbe2ed', paper: '#ffffff', panel: '#f3f6fa',
    left: '#90304a', right: '#247045' };

/** 保留原对照组序号及顺序，勾选范围允许包含不相邻的组。@author WangYunL */
export function reportGroups(pairs, scope, selected, checkedIds, { filteredIds, reviewedIds } = {}) {
    return pairs.map((pair, index) => ({ pair, number: index + 1 })).filter(({ pair }) => {
        switch (scope) {
            case 'all': return true;
            case 'changes': return pair.state !== 'same';
            case 'current': return pair.id === selected;
            case 'checked': return checkedIds?.has(pair.id);
            case 'filtered': return filteredIds?.has(pair.id);
            case 'reviewed': return pair.state !== 'same' && reviewedIds?.has(pair.id);
            case 'pending': return pair.state !== 'same' && reviewedIds && !reviewedIds.has(pair.id);
            default: return false;
        }
    });
}

/** 未见变化或手动配页没有个人核对记录。@author WangYunL */
export function pdfReviewExportLabel(pair, reviewedIds) {
    return pair.manual || pair.state === 'same' ? '' : reviewedIds.has(pair.id) ? '已核对' : '待核对';
}

export function pdfComparisonCsv(groups, comparison, includeNotes = false, includeLinks = false, reviewedIds, reviewNotes) {
    const presentation = comparison.presentation;
    const slideDetails = presentation && groups.some(({ pair }) => !pair.manual);
    const includeTransitions = slideDetails && groups.some(({ pair }) => pair.leftTransition || pair.rightTransition);
    const includeAnimations = slideDetails && groups.some(({ pair }) => pair.leftAnimation || pair.rightAnimation);
    const printing = comparison.workbookPrint === true;
    const labels = presentation ? slideComparisonLabels : pdfComparisonLabels;
    const header = slideDetails
        ? ['原对照组', '原稿幻灯片', '新版幻灯片', '状态', '原稿隐藏', '新版隐藏', '位置移动', '可见性变化', '页尺寸变化', '文字层变化', '原稿文件', '新版文件']
        : ['原对照组', presentation ? '原稿幻灯片' : '原稿页码', presentation ? '新版幻灯片' : '新版页码',
            '状态', '页尺寸变化', '文字层变化', '原稿文件', '新版文件'];
    const mixed = comparison.mixedPresentation === true;
    const slidesOnLeft = comparisonSideIsPresentation(comparison, 'left');
    if (mixed) {
        header[slidesOnLeft ? 1 : 2] = slidesOnLeft ? '原稿幻灯片' : '新版幻灯片';
        header.push(slidesOnLeft ? '原稿幻灯片隐藏' : '新版幻灯片隐藏');
    }
    if (comparison.mixedWord) {
        const wordOnLeft = comparisonSideIsWord(comparison, 'left');
        header[wordOnLeft ? 1 : 2] = wordOnLeft ? '原稿 Word 渲染页码' : '新版 Word 渲染页码';
    }
    if (comparison.workbookPrintSource) {
        const workbookOnLeft = comparisonSideIsWorkbook(comparison, 'left');
        header[workbookOnLeft ? 1 : 2] = workbookOnLeft ? '原稿 Excel 打印页码' : '新版 Excel 打印页码';
        header.push('Excel 打印范围');
    }
    // 在既有列之后追加备注信息，正文只在明确勾选时写入。@author WangYunL
    if (slideDetails) {
        header.push('备注状态');
        if (includeNotes) header.push('原稿演讲者备注', '新版演讲者备注', '原稿备注截断', '新版备注截断');
        header.push('链接状态');
        if (includeLinks) header.push('原稿链接差异', '新版链接差异');
        if (includeTransitions) header.push('切换设置变化', '原稿切换与换片', '新版切换与换片');
        if (includeAnimations) header.push('对象动画变化', '原稿动画', '新版动画');
    }
    const rows = [printing ? ['对照组', '原表页码', '新版页码', '状态', '纸张尺寸变化', '文字层变化',
        '原表文件', '原表工作表', '新版文件', '新版工作表'] : header];
    if (reviewedIds) rows[0].push('个人核对状态');
    if (reviewNotes) rows[0].push('个人核对备注');
    const sources = printing
        ? [comparison.original.name, comparison.original.sheet, comparison.revised.name, comparison.revised.sheet]
        : [comparison.original.name, comparison.revised.name];
    for (const { pair, number } of groups) {
        const paired = pair.left && pair.right;
        const slideInfo = slideDetails ? [pair.left ? yesNo(pair.leftHidden) : '', pair.right ? yesNo(pair.rightHidden) : '',
            paired ? yesNo(pair.moved) : '', paired ? yesNo(pair.visibilityChanged) : ''] : [];
        const row = [pair.manual ? comparisonGroupLabel({ pair, number }) : number, pair.left, pair.right, labels[pair.state], ...slideInfo,
            paired ? yesNo(pair.sizeChanged) : '', paired ? yesNo(pair.textChanged) : '', ...sources];
        if (mixed) {
            const side = slidesOnLeft ? 'left' : 'right';
            row.push(pair[side] ? yesNo(pair[side + 'Hidden']) : '');
        }
        if (comparison.workbookPrintSource) row.push(comparison.workbookPrintSource.label);
        if (slideDetails) {
            row.push(speakerNoteLabels[pair.noteState]);
            if (includeNotes) row.push(pair.leftNotes?.text, pair.rightNotes?.text,
                pair.leftNotes?.text ? yesNo(pair.leftNotes.truncated) : '', pair.rightNotes?.text ? yesNo(pair.rightNotes.truncated) : '');
            const linkStatus = presentationLinkCountText(pair.linkChanges);
            const status = pair.linkChanges ? [linkStatus, pair.linkChanges.partial ? '部分链接待核对' : ''].filter(Boolean).join(' · ') : '未读取';
            row.push(status || '链接无变化');
            if (includeLinks) row.push(summarizePresentationLinks(pair.linkChanges, 'before'), summarizePresentationLinks(pair.linkChanges, 'after'));
            if (includeTransitions) row.push(pair.leftTransition && pair.rightTransition ? yesNo(pair.transitionChanged) : '',
                slideTransitionSummary(pair.leftTransition), slideTransitionSummary(pair.rightTransition));
            if (includeAnimations) row.push(pair.leftAnimation?.readable && pair.rightAnimation?.readable ? yesNo(pair.animationChanged) : '',
                slideAnimationSummary(pair.leftAnimation), slideAnimationSummary(pair.rightAnimation));
        }
        if (reviewedIds) row.push(pdfReviewExportLabel(pair, reviewedIds));
        if (reviewNotes) row.push(reviewNotes.get(pair.id) || '');
        rows.push(row);
    }
    return encodeComparisonCsv(rows);
}

function yesNo(value) {
    return value ? '是' : '否';
}

/** 保留原对照组号及两侧的源页含义，方便从报告目录核对。@author WangYunL */
function reportBookmark({ pair, number }, comparison) {
    if (comparison.workbookPrint) {
        const left = comparisonPageName(pair.left, false);
        const right = comparisonPageName(pair.right, false);
        return `第 ${number} 组 · ${pdfComparisonLabels[pair.state]} · 原表${left} / 新版${right}`;
    }
    const group = pair.manual ? '手动页对' : `第 ${number} 组`;
    const labels = comparison.presentation ? slideComparisonLabels : pdfComparisonLabels;
    const left = comparisonSourcePageName(comparison, 'left', pair.left, pair.leftHidden);
    const right = comparisonSourcePageName(comparison, 'right', pair.right, pair.rightHidden);
    return `${group} · ${labels[pair.state]} · 原稿${left} / 新版${right}`;
}

/** 逐组渲染和压缩，一次只保留当前组位图。@author WangYunL */
export async function generatePdfComparisonReport({ groups, comparison, renderPair, highlight, includeNotes, signal, progress, paper = 'A4' }) {
    if (!Object.hasOwn(comparisonReportPapers, paper)) throw new Error('对照报告纸型无效。');
    const { scale } = comparisonReportPapers[paper];
    const images = [];
    const bookmarks = [];
    const generatedAt = formatDate(new Date().toISOString());
    const showNotes = comparison.presentation === true && includeNotes;
    let totalBytes = 0;
    async function append(page, bookmark = null) {
        signal.throwIfAborted();
        const jpeg = await encodePage(page);
        signal.throwIfAborted();
        totalBytes += jpeg.size;
        if (totalBytes > maxReportBytes) throw new Error('报告超过 64 MiB，请缩小导出范围。');
        images.push(jpeg);
        bookmarks.push(bookmark);
    }
    for (const [index, group] of groups.entries()) {
        signal.throwIfAborted();
        let pair;
        let page;
        try {
            pair = await renderPair(group.pair, signal, highlight);
            signal.throwIfAborted();
            page = paintPage(group, pair, comparison, highlight, generatedAt, index + 1, groups.length, showNotes, { scale });
            await append(page, reportBookmark(group, comparison));
        } finally {
            releaseComparisonPair(pair);
            releaseCanvas(page);
        }
        if (showNotes && (group.pair.leftNotes?.text || group.pair.rightNotes?.text)) {
            for (const notesPage of paintSpeakerNotePages(group, scale)) {
                try {
                    await append(notesPage);
                } finally {
                    releaseCanvas(notesPage);
                }
            }
        }
        progress(index + 1);
    }
    return { blob: comparisonReportPdf(images, Math.round(width * scale), Math.round(height * scale), bookmarks, paper),
        pageCount: images.length };
}

/** 单组 PNG 复用报告画面、组号与两侧真实页码。@author WangYunL */
export async function generatePdfComparisonImage({ group, comparison, renderPair, highlight, signal }) {
    let rendered;
    let canvas;
    try {
        signal.throwIfAborted();
        rendered = await renderPair(group.pair, signal, highlight);
        signal.throwIfAborted();
        canvas = paintPage(group, rendered, comparison, highlight, formatDate(new Date().toISOString()), 1, 1, false, { image: true });
        const image = await encodePage(canvas, 'image/png');
        signal.throwIfAborted();
        return image;
    } finally {
        releaseComparisonPair(rendered);
        releaseCanvas(canvas);
    }
}

/** 复制已定位的公共像素范围，两侧保留相同裁切坐标和少量周边。@author WangYunL */
export async function generatePdfComparisonRegionImage({ group, rendered, comparison, region, highlight, signal }) {
    signal.throwIfAborted();
    const fullWidth = Math.max(rendered.left.width, rendered.right.width);
    const fullHeight = Math.max(rendered.left.height, rendered.right.height);
    const padding = Math.max(12, Math.round(Math.max(fullWidth, fullHeight) * 0.02));
    const crop = {
        left: Math.max(0, region.left - padding), top: Math.max(0, region.top - padding),
        right: Math.min(fullWidth, region.right + padding), bottom: Math.min(fullHeight, region.bottom + padding)
    };
    const canvas = paintPage(group, rendered, comparison, highlight, formatDate(new Date().toISOString()), 1, 1, false, { image: true, crop });
    try {
        const image = await encodePage(canvas, 'image/png');
        signal.throwIfAborted();
        return image;
    } finally {
        releaseCanvas(canvas);
    }
}

/** 同一组画布只渲染一次，依次编码选定区域并完整打包。@author WangYunL */
export async function generatePdfComparisonRegionArchive({ group, comparison, regions, highlight, renderPair, signal, progress }) {
    let rendered;
    try {
        signal.throwIfAborted();
        rendered = await renderPair(group.pair, signal, highlight);
        signal.throwIfAborted();
        const files = [];
        let bytes = 0;
        for (const { region, number } of regions) {
            const blob = await generatePdfComparisonRegionImage({
                group: { ...group, regionNumber: number }, rendered, comparison, region, highlight, signal
            });
            bytes += blob.size;
            if (bytes > maxReportBytes) throw new Error('图片包超过 64 MiB，请缩小区域范围。');
            const name = `${comparisonGroupLabel(group)}-区域${String(number).padStart(4, '0')}.png`;
            files.push({ name, blob });
            progress(files.length);
        }
        return await packStoredZip(files, signal);
    } finally {
        releaseComparisonPair(rendered);
    }
}

/** A3 画布随纸面放大，绘制仍使用同一套逻辑坐标。@author WangYunL */
function reportCanvas(scale) {
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(width * scale);
    canvas.height = Math.round(height * scale);
    const ctx = canvas.getContext('2d', { alpha: false });
    ctx.scale(canvas.width / width, canvas.height / height);
    return { canvas, ctx };
}

function paintPage(group, rendered, comparison, highlight, generatedAt, index, count, withNotes,
    { image = false, crop = null, scale: outputScale = 1 } = {}) {
    const { canvas, ctx } = reportCanvas(outputScale);
    try {
        const presentation = comparison.presentation;
        const printing = comparison.workbookPrint === true;
        const originalLabel = printing ? '原表' : '原稿';
        const subject = comparison.workbookPrintSource ? 'Excel 与 PDF '
            : (comparison.mixedWord ? 'Word 与 PDF ' : (comparison.mixedPresentation ? 'PPTX 与 PDF ' : ''));
        paintBackground(ctx, group, index, count, generatedAt, presentation, printing, withNotes, image, subject);
        const cards = [
            { x: margin, label: originalLabel, name: comparison.original.name, sheet: comparison.original.sheet,
                printScope: comparisonSideIsWorkbook(comparison, 'left') ? comparison.workbookPrintSource.label : '',
                pageLabel: comparisonSourcePageName(comparison, 'left', group.pair.left, group.pair.leftHidden),
                base: rendered.left, mask: rendered.leftMask, ink: colors.left },
            { x: margin + cardWidth + gap, label: '新版', name: comparison.revised.name, sheet: comparison.revised.sheet,
                printScope: comparisonSideIsWorkbook(comparison, 'right') ? comparison.workbookPrintSource.label : '',
                pageLabel: comparisonSourcePageName(comparison, 'right', group.pair.right, group.pair.rightHidden),
                base: rendered.right, mask: rendered.rightMask, ink: colors.right }
        ];
        ctx.font = `23px ${font}`;
        cards.forEach(card => {
            card.nameLines = wrapLine(ctx, card.name, cardWidth - 44);
            if (printing && card.sheet) card.nameLines.push(...wrapLine(ctx, `工作表 · ${card.sheet}`, cardWidth - 44));
            if (card.printScope) card.nameLines.push(...wrapLine(ctx, `打印范围 · ${card.printScope}`, cardWidth - 44));
        });
        const top = 204 + Math.max(...cards.map(card => card.nameLines.length)) * 31;
        const pixelWidth = crop ? crop.right - crop.left : Math.max(...cards.map(card => card.base?.width || 1));
        const pixelHeight = crop ? crop.bottom - crop.top : Math.max(...cards.map(card => card.base?.height || 1));
        const scale = Math.min((cardWidth - 44) / pixelWidth, (height - 97 - top) / pixelHeight);
        cards.forEach(card => paintCard(ctx, card, top, scale, pixelWidth, highlight, crop));
        const notes = [
            presentation && !group.pair.manual && group.pair.left && group.pair.right && !group.pair.visualChanged ? '画面一致'
                : highlight ? `${originalLabel}差异标红，新版差异标绿` : '按原始画面展示',
            highlight && rendered.bodyOnly ? '仅正文高亮' : '',
            group.pair.sizeChanged ? '两侧页面尺寸有变化' : '',
            group.pair.textChanged ? '文字层有变化' : '',
            group.pair.visibilityChanged ? '幻灯片可见性有变化' : '',
            group.pair.moved ? '幻灯片顺序移动' : '',
            presentation && !group.pair.manual && group.pair.noteState !== 'same' ? speakerNoteLabels[group.pair.noteState] : '',
            presentation ? presentationLinkCountText(group.pair.linkChanges) : '',
            presentation && group.pair.linkChanges?.partial ? '部分链接待核对' : ''
        ].filter(Boolean);
        ctx.fillStyle = colors.muted;
        ctx.font = `20px ${font}`;
        ctx.fillText(notes.join(' · '), margin, height - 28);
        return canvas;
    } catch (failure) {
        releaseCanvas(canvas);
        throw failure;
    }
}

function paintBackground(ctx, group, index, count, generatedAt, presentation, printing, withNotes, image, mixedSubject) {
    ctx.fillStyle = colors.paper;
    ctx.fillRect(0, 0, width, height);
    ctx.textBaseline = 'top';
    ctx.fillStyle = colors.ink;
    ctx.font = `650 46px ${font}`;
    const subject = mixedSubject || (printing ? 'Excel 打印页' : presentation ? '幻灯片' : 'PDF ');
    const title = subject + (group.regionNumber ? '区域对照图' : (image ? '对照图' : '对照报告'));
    ctx.fillText(title, margin, 39);
    ctx.font = `22px ${font}`;
    ctx.fillStyle = colors.muted;
    const labels = presentation ? slideComparisonLabels : pdfComparisonLabels;
    const pair = group.pair;
    const auxiliaryOnly = presentation && !pair.manual && pair.state === 'changed' && !pair.visualChanged && !pair.visibilityChanged && !pair.moved;
    const auxiliary = [pair.noteState !== 'same' ? speakerNoteLabels[pair.noteState] : '', presentationLinkCountText(pair.linkChanges)]
        .filter(Boolean).join(' · ');
    const summary = auxiliaryOnly && auxiliary ? auxiliary : labels[pair.state];
    const region = group.regionNumber ? ` · 区域 ${group.regionNumber}` : '';
    const groupLabel = pair.manual ? comparisonGroupLabel(group) : `第 ${group.number} 组`;
    ctx.fillText(`${groupLabel}${region} · ${summary} · ${generatedAt}`, margin, 100);
    if (!image) {
        const page = `${withNotes ? '画面对照' : '报告页'} ${index} / ${count}`;
        ctx.fillText(page, width - margin - ctx.measureText(page).width, 105);
    }
    ctx.fillStyle = colors.line;
    ctx.fillRect(margin, 138, width - 2 * margin, 2);
}

/** 备注单独分页，双侧文字保留换行，画面对照页继续使用原有版式。@author WangYunL */
function* paintSpeakerNotePages({ pair, number }, scale) {
    const textWidth = cardWidth - 48;
    const first = document.createElement('canvas');
    const measure = first.getContext('2d');
    measure.font = `24px ${font}`;
    const marked = markSpeakerNoteLines(pair.leftNotes?.text, pair.rightNotes?.text);
    const columns = ['left', 'right'].map(key => {
        const lines = marked[key].flatMap(({ text, changed }, index, runs) => {
            const paragraphs = text.split('\n');
            if (index < runs.length - 1) paragraphs.pop();
            return paragraphs.flatMap(line => wrapNoteLine(measure, line, textWidth).map(value => ({ value, changed })));
        });
        if (!lines.length) lines.push({ value: pair[key] ? '无演讲者备注' : '无对应幻灯片' });
        if (pair[key + 'Notes']?.truncated) lines.push({ value: '' }, { value: '备注已截取至前 12,000 个字符。' });
        return lines;
    });
    releaseCanvas(first);
    const lineHeight = 33;
    const linesPerPage = 31;
    const pageCount = Math.ceil(Math.max(...columns.map(lines => lines.length)) / linesPerPage);
    for (let page = 0; page < pageCount; page++) {
        const { canvas, ctx } = reportCanvas(scale);
        ctx.fillStyle = colors.paper;
        ctx.fillRect(0, 0, width, height);
        ctx.textBaseline = 'top';
        ctx.font = `650 43px ${font}`;
        ctx.fillStyle = colors.ink;
        ctx.fillText('演讲者备注对照', margin, 43);
        ctx.font = `23px ${font}`;
        ctx.fillStyle = colors.muted;
        ctx.fillText(`第 ${number} 组 · ${speakerNoteLabels[pair.noteState]} · 备注页 ${page + 1} / ${pageCount}`, margin, 104);
        columns.forEach((lines, side) => {
            const key = side ? 'right' : 'left';
            const x = margin + side * (cardWidth + gap);
            ctx.fillStyle = colors.panel;
            ctx.fillRect(x, 153, cardWidth, height - 202);
            ctx.font = `650 24px ${font}`;
            ctx.fillStyle = colors[key];
            ctx.fillText(`${side ? '新版' : '原稿'} · ${comparisonPageName(pair[key], true, pair[key + 'Hidden'])}`, x + 24, 175);
            ctx.font = `24px ${font}`;
            lines.slice(page * linesPerPage, (page + 1) * linesPerPage).forEach((line, row) => {
                const y = 225 + row * lineHeight;
                const color = line.changed ? colors[key] : colors.ink;
                ctx.fillStyle = color;
                ctx.fillText(line.value, x + 24, y);
                if (line.changed) ctx.fillRect(x + 24, y + (side ? 26 : 14), ctx.measureText(line.value).width, 1.3);
            });
        });
        yield canvas;
    }
}

/** 备注优先在空格处换行，连续地址或无空格文本仍在列宽内逐字折行。@author WangYunL */
function wrapNoteLine(ctx, text, limit) {
    const tokens = text.match(/\S+|\s+/g) || [''];
    const lines = [];
    let line = '';
    for (const token of tokens) {
        if (line && ctx.measureText(line + token).width > limit) {
            lines.push(line);
            line = '';
        }
        if (ctx.measureText(token).width > limit) {
            const chunks = wrapLine(ctx, token, limit);
            line = chunks.pop();
            lines.push(...chunks);
        } else {
            line += token;
        }
    }
    lines.push(line);
    return lines;
}

function paintCard(ctx, card, top, scale, pixelWidth, highlight, crop) {
    ctx.fillStyle = colors.panel;
    ctx.fillRect(card.x, 155, cardWidth, height - 223);
    ctx.fillStyle = card.ink;
    ctx.fillRect(card.x, 155, cardWidth, 4);
    ctx.font = `650 24px ${font}`;
    ctx.fillText(`${card.label} · ${card.pageLabel}`, card.x + 21, 175);
    ctx.font = `23px ${font}`;
    ctx.fillStyle = colors.ink;
    card.nameLines.forEach((name, index) => ctx.fillText(name, card.x + 21, 211 + index * 31));
    if (!card.base) {
        ctx.fillStyle = colors.muted;
        const label = '该侧没有对应页面';
        ctx.fillText(label, card.x + (cardWidth - ctx.measureText(label).width) / 2, top + 90);
        return;
    }
    const x = card.x + (cardWidth - pixelWidth * scale) / 2;
    const y = top + 17;
    const imageWidth = (crop ? crop.right - crop.left : card.base.width) * scale;
    const imageHeight = (crop ? crop.bottom - crop.top : card.base.height) * scale;
    if (crop) {
        ctx.fillStyle = colors.paper;
        ctx.fillRect(x, y, imageWidth, imageHeight);
        paintCrop(ctx, card.base, x, y, crop, scale);
        if (highlight && card.mask) paintCrop(ctx, card.mask, x, y, crop, scale);
    } else {
        ctx.drawImage(card.base, x, y, imageWidth, imageHeight);
        if (highlight && card.mask) ctx.drawImage(card.mask, x, y, imageWidth, imageHeight);
    }
    ctx.strokeStyle = colors.line;
    ctx.strokeRect(x, y, imageWidth, imageHeight);
}

/** 较小页的纸面外保留白底，不把剩余内容拉伸填满。@author WangYunL */
function paintCrop(ctx, canvas, x, y, crop, scale) {
    const visibleWidth = Math.min(crop.right, canvas.width) - crop.left;
    const visibleHeight = Math.min(crop.bottom, canvas.height) - crop.top;
    if (visibleWidth <= 0 || visibleHeight <= 0) return;
    ctx.drawImage(canvas, crop.left, crop.top, visibleWidth, visibleHeight, x, y, visibleWidth * scale, visibleHeight * scale);
}
/** 导出报告与页面使用相同的页名，PPTX 另外注明源隐藏状态。@author WangYunL */
export function comparisonSideIsPresentation(comparison, side) {
    const source = side === 'left' ? comparison.original : comparison.revised;
    return comparison.presentation === true || (comparison.mixedPresentation === true && source?.fileType === 'pptx');
}

/** Word 的位置以当前服务渲染分页为准，避免把它当成固定的 PDF 物理页。@author WangYunL */
export function comparisonSideIsWord(comparison, side) {
    const source = side === 'left' ? comparison.original : comparison.revised;
    return comparison.mixedWord === true && source?.fileType === 'docx';
}

/** Excel 一侧编号指已选范围的打印页；PDF 一侧仍使用原始物理页码。@author WangYunL */
export function comparisonSideIsWorkbook(comparison, side) {
    const source = side === 'left' ? comparison.original : comparison.revised;
    return Boolean(comparison.workbookPrintSource && source?.fileType === 'xlsx');
}

export function comparisonSourcePageName(comparison, side, number, hidden) {
    if (number && comparisonSideIsWorkbook(comparison, side)) return `打印第 ${number} 页`;
    if (number && comparisonSideIsWord(comparison, side)) return `渲染第 ${number} 页`;
    return comparisonPageName(number, comparisonSideIsPresentation(comparison, side), hidden);
}

export function comparisonPageName(number, presentation, hidden) {
    if (!number) return presentation ? '无对应幻灯片' : '无对应页';
    return presentation ? `第 ${number} 张${hidden ? ' · 隐藏' : ''}` : `第 ${number} 页`;
}

/** 完整保留文件名，按渲染后的字宽换行，兼容连续英文、中文及特殊字符。@author WangYunL */
function wrapLine(ctx, text, limit) {
    const lines = [];
    let line = '';
    for (const symbol of text) {
        if (line && ctx.measureText(line + symbol).width > limit) {
            lines.push(line);
            line = '';
        }
        line += symbol;
    }
    if (line) lines.push(line);
    return lines;
}

function encodePage(canvas, format = 'image/jpeg') {
    return new Promise((resolve, reject) => canvas.toBlob(blob => {
        if (blob?.type === format && blob.size) resolve(blob);
        else reject(new Error(format === 'image/png' ? '暂时无法编码 PNG 对照图。' : '暂时无法生成 PDF 报告页面。'));
    }, format, 0.93));
}
