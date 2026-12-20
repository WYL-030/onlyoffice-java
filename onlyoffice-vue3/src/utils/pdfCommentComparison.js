import { scanPdfComments } from './pdfComments.js';
import { loadPdfApi, pdfAllowsContentCopy } from './pdfPreviewViewer.js';

function position(item, pages) {
    const page = pages.get(item.page);
    if (page == null || item.rect?.length !== 4 || !item.rect.every(Number.isFinite)) return null;
    return [page, ...item.rect.map(value => Math.round(value * 2))];
}

function group(items, keyFor) {
    const result = new Map();
    for (const item of items) {
        const key = keyFor(item);
        if (key == null) continue;
        const matches = result.get(key) || [];
        matches.push(item);
        result.set(key, matches);
    }
    return result;
}

function match(left, right, matched, leftKey, rightKey, unique) {
    const candidates = group(right, rightKey);
    for (const [key, original] of group(left, leftKey)) {
        const revised = candidates.get(key);
        if (!revised?.length || (unique && (original.length !== 1 || revised.length !== 1))) continue;
        for (let index = 0; index < Math.min(original.length, revised.length); index++) {
            left.delete(original[index]);
            right.delete(revised[index]);
            matched.push([original[index], revised[index]]);
        }
    }
}

function details(original, revised, positions) {
    const result = [
        ['正文', original.text, revised.text],
        ['作者', original.author, revised.author],
        ['修改时间', original.modified, revised.modified],
        ['位置', positions[0](original), positions[1](revised)]
    ];
    return result.filter(([, left, right]) => JSON.stringify(left) !== JSON.stringify(right)).map(([label]) => label);
}

/** 相同批注允许重复，编辑与移动仅在候选唯一时推断，以免把重叠批注误配。@author WangYunL */
function compareGroup(leftItems, rightItems, positions, partial) {
    const left = new Set(leftItems);
    const right = new Set(rightItems);
    const pairs = [];
    const anchor = positions.map(locate => item => {
        const point = locate(item);
        return point && JSON.stringify([item.type, point]);
    });
    const textKey = item => item.text && JSON.stringify([item.type, item.author, item.text]);
    const exact = positions.map(locate => (item, includeTime) => {
        const point = locate(item);
        return point && JSON.stringify([item.type, point, item.author, item.text, includeTime ? item.modified : '']);
    });
    match(left, right, pairs, item => exact[0](item, true), item => exact[1](item, true), false);
    match(left, right, pairs, exact[0], exact[1], false);
    match(left, right, pairs, textKey, textKey, true);
    match(left, right, pairs, anchor[0], anchor[1], true);
    const leftAnchors = group(left, anchor[0]);
    const rightAnchors = group(right, anchor[1]);
    const leftTexts = group(left, textKey);
    const rightTexts = group(right, textKey);
    const rows = pairs.map(([original, revised]) => {
        const changed = details(original, revised, positions);
        return { original, revised, changed, status: changed.length ? '修改' : '相同' };
    });
    for (const original of left) {
        const uncertain = partial || rightAnchors.has(anchor[0](original)) || rightTexts.has(textKey(original));
        rows.push({ original, changed: [], status: uncertain ? '待核对' : '删除' });
    }
    for (const revised of right) {
        const uncertain = partial || leftAnchors.has(anchor[1](revised)) || leftTexts.has(textKey(revised));
        rows.push({ revised, changed: [], status: uncertain ? '待核对' : '新增' });
    }
    return rows;
}

function repliesByParent(items, rowIds, side) {
    const indexed = new Map(items.filter(item => item.id).map(item => [item.id, item]));
    return group(items.filter(item => item.type === 'Reply'), item => {
        const visited = new Set();
        let parent = indexed.get(item.parent);
        while (parent?.type === 'Reply' && !visited.has(parent.id)) {
            visited.add(parent.id);
            parent = indexed.get(parent.parent);
        }
        const thread = rowIds.get(parent);
        return thread ?? `unmatched-${side}-${item.key}`;
    });
}

/** 对齐正文页，先比较主批注，再在对应讨论中比较回复。@author WangYunL */
export async function comparePdfComments(documents, pagePairs, signal, progress) {
    const [api, originalPermissions, revisedPermissions] = await Promise.all([
        loadPdfApi(), documents.left.getPermissions(), documents.right.getPermissions()
    ]);
    signal.throwIfAborted();
    if (![originalPermissions, revisedPermissions].every(flags => pdfAllowsContentCopy(api, flags))) return { restricted: true };
    const [original, revised] = await Promise.all([
        scanPdfComments(documents.left, signal, progress), scanPdfComments(documents.right, signal, progress)
    ]);
    signal.throwIfAborted();
    const partial = Boolean(original.skipped || revised.skipped);
    const originalPages = new Map();
    const revisedPages = new Map();
    // 即使某一侧没有对应页，也保留该物理页的独立位置键。@author WangYunL
    for (const [index, { left, right }] of pagePairs.entries()) {
        if (left) originalPages.set(left, index);
        if (right) revisedPages.set(right, index);
    }
    const positions = [item => position(item, originalPages), item => position(item, revisedPages)];
    const left = original.items.filter(item => item.type !== 'Reply');
    const right = revised.items.filter(item => item.type !== 'Reply');
    const rows = compareGroup(left, right, positions, partial);
    const originalThreads = new Map();
    const revisedThreads = new Map();
    for (const [index, row] of rows.entries()) {
        if (row.original) originalThreads.set(row.original, index);
        if (row.revised) revisedThreads.set(row.revised, index);
    }
    const oldReplies = repliesByParent(original.items, originalThreads, 'left');
    const newReplies = repliesByParent(revised.items, revisedThreads, 'right');
    for (const thread of new Set([...oldReplies.keys(), ...newReplies.keys()])) {
        rows.push(...compareGroup(oldReplies.get(thread) || [], newReplies.get(thread) || [], positions, partial || typeof thread !== 'number'));
    }
    rows.sort((a, b) => (a.original?.page || a.revised.page) - (b.original?.page || b.revised.page));
    return { rows, partial };
}
