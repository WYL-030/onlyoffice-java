import { pdfOutlinePage } from './pdfPreviewViewer.js';
import { pdfInternalTargetView, pdfOutlineTargetViewLabel } from './pdfOutlineComparison.js';

const layouts = {
    SinglePage: '单页', OneColumn: '单列连续', TwoColumnLeft: '双列连续（首页在左）', TwoColumnRight: '双列连续（首页在右）',
    TwoPageLeft: '双页（首页在左）', TwoPageRight: '双页（首页在右）'
};
const modes = { UseNone: '页面', UseOutlines: '书签栏', UseThumbs: '缩略图栏', FullScreen: '全屏',
    UseOC: '图层栏', UseAttachments: '附件栏' };
const preferences = [
    ['HideToolbar', '隐藏工具栏'], ['HideMenubar', '隐藏菜单栏'], ['HideWindowUI', '隐藏窗口控件'],
    ['FitWindow', '窗口适应页面'], ['CenterWindow', '窗口居中'], ['DisplayDocTitle', '显示文档标题']
];

/** 只解析当前文档中的目标；其他命名动作仅显示名称。@author WangYunL */
async function openLocation(pdf, action) {
    if (action === undefined) return {};
    const name = action?.get('action');
    if (name) return { action: name };
    let dest = action?.get('dest');
    if (!dest) return { page: 1, defaultPage: true, view: '' };
    if (typeof dest === 'string') dest = await pdf.getDestination(dest);
    const page = await pdfOutlinePage(pdf, dest);
    const view = pdfInternalTargetView(dest);
    const defaultView = view?.[0] === 'XYZ' && view.slice(1).every(value => value === null);
    return { page, view: view ? defaultView ? '' : pdfOutlineTargetViewLabel(view) : undefined };
}

/** 对单个读取失败保留待核对状态，仍展示其余目录属性。@author WangYunL */
async function read(pdf, signal) {
    const [layout, mode, prefs, location] = await Promise.all([
        pdf.getPageLayout().catch(() => undefined),
        pdf.getPageMode().catch(() => undefined),
        pdf.getViewerPreferences().catch(() => undefined),
        pdf.getOpenAction().then(action => openLocation(pdf, action)).catch(() => ({}))
    ]);
    signal.throwIfAborted();
    return { layout, mode, prefs, location };
}

function setting(label, left, right, leftKey = left, rightKey = right) {
    const status = leftKey == null || rightKey == null ? '待核对' : leftKey === rightKey ? '相同' : '修改';
    return { label, left: left ?? '待核对', right: right ?? '待核对', status };
}

function describePage(location) {
    if (location.action) return '命名动作 · ' + location.action;
    if (location.page) return location.defaultPage ? '默认第 1 页' : `第 ${location.page} 页`;
    return undefined;
}

/** 显式目标随已配对页面识别；默认入口仍按各文件的物理首页解释。@author WangYunL */
function openPageRow(left, right, pairs) {
    const leftText = describePage(left);
    const rightText = describePage(right);
    const equivalentPages = left.page && right.page && (left.defaultPage || right.defaultPage
        ? left.page === right.page : pairs.some(pair => pair.left === left.page && pair.right === right.page));
    const key = (location, side) => location.action ? 'action:' + location.action : location.page ? 'page:' + side : null;
    const row = equivalentPages ? setting('打开位置', leftText, rightText, true, true)
        : setting('打开位置', leftText, rightText, key(left, 'left'), key(right, 'right'));
    return { ...row, originalPage: left.defaultPage ? null : left.page, revisedPage: right.defaultPage ? null : right.page };
}

/** 所有结果来自当前 PDF 快照，首选项不作用于对照阅读器。@author WangYunL */
export async function comparePdfInitialView(documents, pairs, signal) {
    const [left, right] = await Promise.all([read(documents.left, signal), read(documents.right, signal)]);
    const preference = (prefs, key) => prefs === undefined ? undefined : prefs?.get(key);
    const preferredFlag = (prefs, key) => prefs === undefined ? undefined : preference(prefs, key) ? '是' : '否';
    const direction = prefs => prefs === undefined ? undefined : preference(prefs, 'Direction') === 'R2L' ? '从右到左' : '从左到右';
    const formatView = location => location.action ? '由命名动作决定' : location.view === '' ? '默认缩放与位置' : location.view;
    const layoutText = layout => layout === undefined ? undefined : layouts[layout || 'SinglePage'];
    const rows = [
        openPageRow(left.location, right.location, pairs),
        setting('打开缩放与位置', formatView(left.location), formatView(right.location)),
        setting('页面布局', layoutText(left.layout), layoutText(right.layout)),
        setting('打开面板', modes[left.mode], modes[right.mode]),
        setting('阅读方向', direction(left.prefs), direction(right.prefs)),
        ...preferences.map(([key, label]) => setting(label, preferredFlag(left.prefs, key), preferredFlag(right.prefs, key)))
    ];
    return { rows, partial: rows.some(row => row.status === '待核对') };
}
