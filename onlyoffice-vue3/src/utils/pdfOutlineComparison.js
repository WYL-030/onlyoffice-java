import { collectPdfOutline, pdfOutlinePage } from './pdfPreviewViewer.js';

// 保留 PDF 标准目标方式及参数顺序，界面和报告共用描述。@author WangYunL
const targetModes = {
    XYZ: ['指定位置与缩放', '左', '顶', '缩放'],
    Fit: ['适合整页'],
    FitH: ['适合页宽', '顶'],
    FitV: ['适合页高', '左'],
    FitR: ['适合指定区域', '左', '底', '右', '顶'],
    FitB: ['适合内容框'],
    FitBH: ['适合内容框宽度', '顶'],
    FitBV: ['适合内容框高度', '左']
};

/** 按标准将 XYZ 的 0 倍缩放和空缩放视作同一设置。@author WangYunL */
export function pdfInternalTargetView(destination) {
    if (!Array.isArray(destination)) return null;
    const [, mode, ...parameters] = destination;
    if (!Object.hasOwn(targetModes, mode?.name)) return null;
    if (parameters.length !== targetModes[mode.name].length - 1 ||
        parameters.some(value => !Number.isFinite(value) && (value !== null || mode.name === 'FitR'))) return null;
    if (mode.name === 'XYZ' && parameters[2] === 0) parameters[2] = null;
    return [mode.name, ...parameters];
}

/** 输出落点参数，空值表示由阅读器保留当前值。@author WangYunL */
export function pdfOutlineTargetViewLabel(view) {
    if (!view) return '';
    const [mode, ...parameters] = view;
    const [title, ...labels] = targetModes[mode];
    return [title, ...parameters.map((value, index) =>
        labels[index] + ' ' + (value === null ? '保持当前' : String(value)))].join(' · ');
}

/** 分批解析目录内部目标，单个损坏目标只影响对应条目。@author WangYunL */
async function readOutline(pdf, pages, signal) {
    const entries = collectPdfOutline(await pdf.getOutline());
    signal.throwIfAborted();
    const paths = new Map();
    for (const entry of entries) {
        const parent = paths.get(entry.parent) || [];
        entry.path = [...parent, entry.title];
        paths.set(entry.id, entry.path);
    }
    for (let start = 0; start < entries.length; start += 32) {
        await Promise.all(entries.slice(start, start + 32).map(async entry => {
            if (!entry.dest) return;
            try {
                const destination = typeof entry.dest === 'string' ? await pdf.getDestination(entry.dest) : entry.dest;
                entry.page = await pdfOutlinePage(pdf, destination);
                if (entry.page) {
                    entry.target = pages.get(entry.page);
                    entry.view = pdfInternalTargetView(destination);
                }
            } catch {
                // 保留目录项，在结果中显示目标待核对。@author WangYunL
            }
        }));
        signal.throwIfAborted();
    }
    return entries;
}

function outlineGroups(entries, identify) {
    const groups = new Map();
    for (const entry of entries) {
        const key = identify(entry);
        if (key == null) continue;
        if (!groups.has(key)) groups.set(key, []);
        groups.get(key).push(entry);
    }
    return groups;
}

function pairBy(original, revised, pairs, identify, unique = true) {
    const right = outlineGroups(revised, identify);
    for (const [key, left] of outlineGroups(original, identify)) {
        const matches = right.get(key);
        if (!matches?.length || (unique && (matches.length !== 1 || left.length !== 1))) continue;
        for (let index = 0; index < Math.min(left.length, matches.length); index++) {
            original.delete(left[index]);
            revised.delete(matches[index]);
            pairs.push([left[index], matches[index]]);
        }
    }
}

/** 物理页沿用已配对结果，同页情况下额外比较落点和适配方式。@author WangYunL */
function comparePair(original, revised) {
    const changed = [];
    if (original.title !== revised.title) changed.push('标题');
    if (JSON.stringify(original.path.slice(0, -1)) !== JSON.stringify(revised.path.slice(0, -1))) changed.push('层级');
    const pageUnknown = Boolean((original.dest && !original.page) || (revised.dest && !revised.page));
    if (Boolean(original.dest) !== Boolean(revised.dest) || (!pageUnknown && original.target !== revised.target)) changed.push('目标页');
    const sameDestinationPage = original.target != null && original.target === revised.target;
    const viewUnknown = sameDestinationPage && (!original.view || !revised.view);
    if (sameDestinationPage && !viewUnknown && JSON.stringify(original.view) !== JSON.stringify(revised.view)) changed.push('目标视图');
    const uncertain = pageUnknown || viewUnknown;
    const status = changed.length ? '修改' : uncertain ? '待核对' : '相同';
    return { original, revised, status, changed, uncertain };
}

/** 目录目标沿用正文页对，正文插页只改变物理页码时仍视为同一目标。@author WangYunL */
export async function comparePdfOutlines(documents, pagePairs, signal) {
    const pageMaps = { left: new Map(), right: new Map() };
    for (const [index, pair] of pagePairs.entries()) {
        for (const side of ['left', 'right']) {
            if (pair[side]) pageMaps[side].set(pair[side], index);
        }
    }
    const [left, right] = await Promise.all(['left', 'right'].map(side => readOutline(documents[side], pageMaps[side], signal)));
    signal.throwIfAborted();
    const original = new Set(left);
    const revised = new Set(right);
    const pairs = [];
    const path = entry => JSON.stringify(entry.path);
    const linked = (entry, identity) => entry.target != null ? JSON.stringify([identity, entry.target]) : null;
    // 同名同页书签先按完全相同的视图配对，避免只交换顺序就产生视图差异。@author WangYunL
    pairBy(original, revised, pairs, entry => entry.view ? linked(entry, [entry.path, entry.view]) : null, false);
    pairBy(original, revised, pairs, entry => linked(entry, entry.path), false);
    pairBy(original, revised, pairs, path);
    pairBy(original, revised, pairs, entry => linked(entry, entry.title));
    pairBy(original, revised, pairs, entry => linked(entry, entry.path.slice(0, -1)));
    const rows = pairs.map(([a, b]) => comparePair(a, b));
    const originalPaths = outlineGroups(original, path);
    const revisedPaths = outlineGroups(revised, path);
    for (const entry of original) {
        const uncertain = revisedPaths.has(path(entry)) || Boolean(entry.dest && !entry.page);
        rows.push({ original: entry, status: uncertain ? '待核对' : '删除', changed: [], uncertain });
    }
    for (const entry of revised) {
        const uncertain = originalPaths.has(path(entry)) || Boolean(entry.dest && !entry.page);
        rows.push({ revised: entry, status: uncertain ? '待核对' : '新增', changed: [], uncertain });
    }
    return rows.sort((a, b) => (a.original?.id ?? a.revised.id) - (b.original?.id ?? b.revised.id));
}
