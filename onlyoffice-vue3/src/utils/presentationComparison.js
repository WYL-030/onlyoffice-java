import { alignPdfPages, describePdfPair } from './pdfComparison.js';
import { speakerNoteState } from './presentationSpeakerNotes.js';
import { comparePresentationLinks, presentationLinkTargets } from './presentationLinkComparison.js';
import { readSlideTransitions, slideTransitionChanged } from './presentationTransitions.js';
import { readPresentationShowSettings } from './presentationShowSettings.js';
import { readSlideAnimations } from './presentationAnimations.js';
import { readPresentationSections } from './presentationSections.js';

/** 只有原表与新版都唯一的相同画面或标题，才跨越顺序建立幻灯片身份。@author WangYunL */
export function alignPresentationSlides(original, revised, fullPairs = []) {
    const matches = new Map();
    const used = new Set();
    matchUnique(original, revised, 'visual', matches, used);
    matchUnique(original, revised, 'titleKey', matches, used);
    const anchored = [...matches].sort(([left], [right]) => left - right);
    const stable = orderedAnchors(anchored);
    const rows = [];
    let from = 0;
    let to = 0;

    for (const [left, right] of stable) {
        appendGap(rows, original, revised, matches, used, from, to, left, right);
        rows.push(describePdfPair(original[left], revised[right]));
        from = left + 1;
        to = right + 1;
    }
    appendGap(rows, original, revised, matches, used, from, to, original.length, revised.length);

    const stableLeft = new Set(stable.map(([left]) => left));
    for (const [left, right] of anchored.filter(([index]) => !stableLeft.has(index)).sort((a, b) => a[1] - b[1])) {
        const row = { ...describePdfPair(original[left], revised[right]), moved: true };
        const position = rows.findIndex(pair => pair.right !== null && pair.right > row.right);
        rows.splice(position < 0 ? rows.length : position, 0, row);
    }
    // 范围之外的内部链接仍可沿用全篇配对，避免把已对应的目标误判为新链接。@author WangYunL
    const targets = presentationLinkTargets([...fullPairs, ...rows]);
    const leftByNumber = new Map(original.map(slide => [slide.number, slide]));
    const rightByNumber = new Map(revised.map(slide => [slide.number, slide]));
    return rows.map(row => decorate(row, leftByNumber.get(row.left), rightByNumber.get(row.right), targets));
}

function matchUnique(original, revised, key, matches, used) {
    const left = uniquePositions(original, key);
    const right = uniquePositions(revised, key);
    for (const [value, index] of left) {
        const other = right.get(value);
        if (index >= 0 && other >= 0 && !matches.has(index) && !used.has(other)) {
            matches.set(index, other);
            used.add(other);
        }
    }
}

function uniquePositions(slides, key) {
    const map = new Map();
    slides.forEach((slide, index) => {
        const value = slide[key];
        if (value) map.set(value, map.has(value) ? -1 : index);
    });
    return map;
}

/** 保留最长的相对顺序，其余可信匹配标记为移动；插入页本身不会使后续页都变成移动。@author WangYunL */
function orderedAnchors(pairs) {
    const length = new Array(pairs.length).fill(1);
    const predecessor = new Array(pairs.length).fill(-1);
    let best = -1;
    for (let i = 0; i < pairs.length; i++) {
        for (let j = 0; j < i; j++) {
            if (pairs[j][1] < pairs[i][1] && length[j] + 1 > length[i]) {
                length[i] = length[j] + 1;
                predecessor[i] = j;
            }
        }
        if (best < 0 || length[i] > length[best]) best = i;
    }
    const selected = [];
    for (let i = best; i >= 0; i = predecessor[i]) selected.push(pairs[i]);
    return selected.reverse();
}

function appendGap(rows, original, revised, matches, used, from, to, left, right) {
    const unmatchedOriginal = original.slice(from, left).filter((slide, i) => !matches.has(from + i));
    const unmatchedRevised = revised.slice(to, right).filter((slide, i) => !used.has(to + i));
    rows.push(...alignPdfPages(unmatchedOriginal, unmatchedRevised));
}

function decorate(row, original, revised, targets) {
    const leftHidden = Boolean(original?.hidden);
    const rightHidden = Boolean(revised?.hidden);
    const visibilityChanged = Boolean(row.left && row.right && leftHidden !== rightHidden);
    // 备注在画面完成配对后比较，文字改写不会影响幻灯片身份。@author WangYunL
    const leftNotes = original?.notes;
    const rightNotes = revised?.notes;
    const noteState = speakerNoteState(leftNotes, rightNotes);
    const leftLinks = original?.links;
    const rightLinks = revised?.links;
    const canCompareLinks = (!row.left || leftLinks) && (!row.right || rightLinks);
    const linkChanges = canCompareLinks ? comparePresentationLinks(leftLinks, rightLinks, targets) : null;
    const linksChanged = Boolean(linkChanges && (linkChanges.items.length || linkChanges.countChanged));
    const leftTransition = original?.transition;
    const rightTransition = revised?.transition;
    const transitionChanged = slideTransitionChanged(leftTransition, rightTransition);
    // 动画在页对确定后比较，时间线变化不改变幻灯片身份。@author WangYunL
    const leftAnimation = original?.animation;
    const rightAnimation = revised?.animation;
    const animationChanged = Boolean(leftAnimation?.readable && rightAnimation?.readable
        && leftAnimation.fingerprint !== rightAnimation.fingerprint);
    let state = row.state;
    if (state === 'same' && (visibilityChanged || noteState !== 'same' || linksChanged || transitionChanged || animationChanged)) state = 'changed';
    if (state === 'same' && row.moved) state = 'moved';
    return { ...row, state, visualChanged: row.state === 'changed', leftHidden, rightHidden, visibilityChanged,
        leftNotes, rightNotes, noteState, linkChanges, linksChanged, leftTransition, rightTransition, transitionChanged,
        leftAnimation, rightAnimation, animationChanged };
}

/** 页序与隐藏状态绑定到同一 PDF 响应，缺元数据时不猜原始页码。@author WangYunL */
export function readPresentationSlideMap(header) {
    const items = header?.split(',') || [];
    if (!items.length || items.some(item => !/^[01]:(?:[0-9a-f]{16})?$/.test(item))) {
        throw new Error('无法确认预览与源幻灯片的对应关系，请重试。');
    }
    return items.map(item => ({ hidden: item[0] === '1', titleKey: item.slice(2) }));
}

/** PDF 与备注必须来自同一个响应，按原始幻灯片序号检查目录长度。@author WangYunL */
export async function readPresentationComparisonPackage({ blob, headers }, signal) {
    const slides = readPresentationSlideMap(headers.get('X-Office-Slide-Map'));
    try {
        const contentType = headers.get('Content-Type') || '';
        const multipart = new Response(blob, { headers: { 'Content-Type': contentType } });
        const parts = await multipart.formData();
        const file = parts.get('preview');
        const manifest = parts.get('notes');
        const linkManifest = parts.get('links');
        if (file instanceof Blob && manifest instanceof Blob && file.type === 'application/pdf') {
            const notes = JSON.parse(await manifest.text());
            const links = linkManifest instanceof Blob ? JSON.parse(await linkManifest.text()) : null;
            const transitions = await readSlideTransitions(parts.get('transitions'), slides.length);
            const showSettings = await readPresentationShowSettings(parts.get('show-settings'), slides.length);
            const animations = await readSlideAnimations(parts.get('animations'), slides.length);
            const sections = await readPresentationSections(parts.get('sections'), slides.length);
            signal.throwIfAborted();
            const validLinks = links === null || (Array.isArray(links) && links.length === slides.length
                && links.every(item => validSlideLinks(item, slides.length)));
            if (validLinks && Array.isArray(notes) && notes.length === slides.length && notes.every(validNotes)) {
                return { blob: file, showSettings, sections, slides: slides.map((slide, index) => ({
                    ...slide, notes: notes[index], links: links?.[index], transition: transitions?.[index], animation: animations?.[index]
                })) };
            }
        }
    } catch (failure) {
        if (signal.aborted) throw failure;
    }
    throw new Error('无法确认备注和链接与源幻灯片的对应关系，请重试。');
}

export function validNotes(note) {
    return typeof note?.text === 'string' && note.text.length <= 12000 && typeof note.truncated === 'boolean'
        && (note.text ? /^[0-9a-f]{64}$/.test(note.fingerprint) : note.fingerprint === '' && !note.truncated);
}

export function validSlideLinks(slide, totalSlides) {
    return Array.isArray(slide?.links) && slide.links.length <= 100 && Number.isInteger(slide.count)
        && slide.count >= slide.links.length && slide.links.every(entry => validLink(entry, totalSlides));
}

function validLink(entry, totalSlides) {
    const target = entry?.target;
    const textFields = ['carrier', 'owner', 'objectKind', 'position', 'trigger', 'label'];
    return textFields.every(field => typeof entry?.[field] === 'string') && typeof target?.uri === 'string'
        && typeof target.action === 'string' && typeof target.tooltip === 'string' && typeof target.slideTitle === 'string'
        && typeof target.unresolved === 'boolean'
        && Number.isInteger(target.slide) && target.slide >= 0 && target.slide <= totalSlides
        && /^[0-9a-f]{64}$/.test(target.fingerprint);
}
