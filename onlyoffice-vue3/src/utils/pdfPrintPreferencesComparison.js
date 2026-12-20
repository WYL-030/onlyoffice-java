const readerDefault = '由阅读器决定';
const duplexOptions = {
    Simplex: '单面',
    DuplexFlipShortEdge: '双面（短边翻转）',
    DuplexFlipLongEdge: '双面（长边翻转）'
};

/** 统一用从 1 开始的物理页码；相邻区间的拆分不影响实际选择。@author WangYunL */
function printRanges(raw, count) {
    if (raw == null) return [];
    if (!Array.isArray(raw) || raw.length % 2 || !raw.every((page, index) => Number.isInteger(page) && page >= 1 && page <= count
        && (!index || page >= raw[index - 1]))) return null;
    const ranges = [];
    for (let index = 0; index < raw.length; index += 2) {
        const [first, last] = [raw[index], raw[index + 1]];
        const previous = ranges.at(-1);
        if (previous && first <= previous.last + 1) previous.last = last;
        else ranges.push({ first, last });
    }
    return ranges;
}

async function read(pdf, signal) {
    const prefs = await pdf.getViewerPreferences().catch(() => undefined);
    signal.throwIfAborted();
    if (prefs === undefined) return {};
    const scaling = prefs?.get('PrintScaling');
    const duplex = prefs?.get('Duplex');
    const tray = prefs?.get('PickTrayByPDFSize');
    const copies = prefs?.get('NumCopies');
    return {
        scaling: scaling === 'None' ? '不缩放' : readerDefault,
        duplex: Object.hasOwn(duplexOptions, duplex) ? duplexOptions[duplex] : readerDefault,
        tray: typeof tray === 'boolean' ? tray ? '按 PDF 页面尺寸选纸盒' : '不按 PDF 页面尺寸选纸盒' : readerDefault,
        copies: Number.isInteger(copies) && copies > 0 ? `${copies} 份` : readerDefault,
        ranges: printRanges(prefs?.get('PrintPageRange'), pdf.numPages)
    };
}

function setting(label, left, right) {
    const status = left == null || right == null ? '待核对' : left === right ? '相同' : '修改';
    return { label, left: left ?? '待核对', right: right ?? '待核对', status };
}

function rangeLabel(ranges) {
    if (!ranges) return undefined;
    return ranges.length ? ranges.map(({ first, last }) => first === last ? String(first) : `${first}–${last}`).join('、') : readerDefault;
}

/** 已选页段的内容按全篇页对核对，插页导致的页号变化单独记录。@author WangYunL */
function coverageRow(left, right, pairs) {
    const linked = pairs.filter(pair => pair.left && pair.right);
    const identity = (ranges, side) => {
        const byPage = new Map(linked.map(pair => [pair[side], pair.id]));
        const sequence = [];
        for (const { first, last } of ranges) {
            for (let page = first; page <= last; page++) sequence.push({ page, key: byPage.get(page) || `${side}:${page}` });
        }
        return sequence;
    };
    const leftPages = identity(left, 'left');
    const rightPages = identity(right, 'right');
    const equivalent = leftPages.length === rightPages.length && leftPages.every((item, index) => item.key === rightPages[index].key);
    return { label: '指定页段覆盖的内容', left: coverageLabel(leftPages, rightPages), right: coverageLabel(rightPages, leftPages),
        status: equivalent ? '相同' : '修改' };
}

/** 给页数相同的范围指出只有当前侧选中的物理页。@author WangYunL */
function coverageLabel(pages, other) {
    const linked = new Set(other.map(item => item.key));
    const unmatched = pages.filter(item => !linked.has(item.key)).map(item => item.page);
    const total = `${pages.length} 页`;
    return unmatched.length ? `${total} · 仅该侧预选第 ${unmatched.join('、')} 页` : total;
}

/** 对照文件保存的打印首选项，不启动打印或应用预设。@author WangYunL */
export async function comparePdfPrintPreferences(documents, pairs, signal) {
    const [left, right] = await Promise.all([read(documents.left, signal), read(documents.right, signal)]);
    const rows = [
        setting('打印缩放', left.scaling, right.scaling),
        setting('打印单双面', left.duplex, right.duplex),
        setting('纸盒选择', left.tray, right.tray),
        setting('默认份数', left.copies, right.copies),
        { ...setting('默认打印页段', rangeLabel(left.ranges), rangeLabel(right.ranges)),
            originalPage: left.ranges?.[0]?.first, revisedPage: right.ranges?.[0]?.first }
    ];
    if (left.ranges?.length && right.ranges?.length) rows.push(coverageRow(left.ranges, right.ranges, pairs));
    return { rows, partial: rows.some(row => row.status === '待核对') };
}
