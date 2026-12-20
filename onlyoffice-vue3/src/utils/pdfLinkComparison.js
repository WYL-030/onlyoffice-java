import { scanPdfLinks } from './pdfLinks.js';
import { loadPdfApi, pdfAllowsContentCopy } from './pdfPreviewViewer.js';

function sourcePosition(item, pageMaps) {
    const page = pageMaps.get(item.page);
    if (page == null || item.rect?.length !== 4 || !item.rect.every(Number.isFinite)) return null;
    return JSON.stringify([page, ...item.rect.map(value => Math.round(value * 2))]);
}

function targetKey(item, pageMaps) {
    if (item.type === 'internal') return JSON.stringify([item.type, pageMaps.get(item.targetPage), item.view]);
    if (item.address) return JSON.stringify([item.type, item.address]);
    return null;
}

function describeSources(items, pages) {
    return new Set(items.map(item => ({
        item, page: pages.get(item.page), anchor: sourcePosition(item, pages), target: targetKey(item, pages)
    })));
}

function group(items, identity) {
    const groups = new Map();
    for (const item of items) {
        const key = identity(item);
        if (key == null) continue;
        if (!groups.has(key)) groups.set(key, []);
        groups.get(key).push(item);
    }
    return groups;
}

function pairBy(original, revised, matched, key, unique = true) {
    const candidates = group(revised, key);
    for (const [identity, left] of group(original, key)) {
        const right = candidates.get(identity);
        if (!right?.length || (unique && (right.length !== 1 || left.length !== 1))) continue;
        for (let index = 0; index < Math.min(left.length, right.length); index++) {
            original.delete(left[index]);
            revised.delete(right[index]);
            matched.push([left[index], right[index]]);
        }
    }
}

function comparePair(left, right) {
    const changed = [];
    if (left.item.type !== right.item.type || (left.target && right.target && left.target !== right.target)) changed.push('目标');
    if (left.anchor && right.anchor && left.anchor !== right.anchor) changed.push('位置');
    const uncertain = !left.target || !right.target;
    const status = changed.length ? '修改' : uncertain ? '待核对' : '相同';
    return { original: left.item, revised: right.item, changed, status, uncertain };
}

/** 链接来源与文档内目标均按正文页对定位，外部地址只参与本地文本比较。@author WangYunL */
export async function comparePdfLinks(documents, pagePairs, signal, progress) {
    const [api, originalPermissions, revisedPermissions] = await Promise.all([
        loadPdfApi(), documents.left.getPermissions(), documents.right.getPermissions()
    ]);
    signal.throwIfAborted();
    if (![originalPermissions, revisedPermissions].every(flags => pdfAllowsContentCopy(api, flags))) return { restricted: true };
    const [left, right] = await Promise.all(['left', 'right'].map(side =>
        scanPdfLinks(documents[side], signal, progress, { detailed: true })));
    signal.throwIfAborted();
    const partial = Boolean(left.skipped || right.skipped || left.truncated || right.truncated);
    const pages = { left: new Map(), right: new Map() };
    for (const [index, pair] of pagePairs.entries()) {
        for (const side of ['left', 'right']) {
            if (pair[side]) pages[side].set(pair[side], index);
        }
    }
    const original = describeSources(left.items, pages.left);
    const revised = describeSources(right.items, pages.right);
    const pairs = [];
    pairBy(original, revised, pairs, item => item.anchor && item.target && JSON.stringify([item.anchor, item.target]), false);
    pairBy(original, revised, pairs, item => item.anchor);
    pairBy(original, revised, pairs, item => item.target && JSON.stringify([item.page, item.target]));
    pairBy(original, revised, pairs, item => item.target);
    const rows = pairs.map(([a, b]) => comparePair(a, b));
    for (const [set, opposite, side, status] of [[original, revised, 'original', '删除'], [revised, original, 'revised', '新增']]) {
        const anchors = group(opposite, item => item.anchor);
        const targets = group(opposite, item => item.target);
        for (const item of set) {
            const uncertain = partial || anchors.has(item.anchor) || targets.has(item.target);
            rows.push({ [side]: item.item, changed: [], status: uncertain ? '待核对' : status, uncertain });
        }
    }
    rows.sort((a, b) => (a.original?.ordinal ?? a.revised.ordinal) - (b.original?.ordinal ?? b.revised.ordinal));
    return { rows, partial };
}
