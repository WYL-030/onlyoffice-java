const modes = { present: '演讲者放映', browse: '窗口浏览', kiosk: '展台放映' };
const flags = [
    ['loop', '循环放映'], ['useTimings', '使用换片计时'],
    ['narration', '播放旁白'], ['animation', '播放动画']
];

/** 范围或自定义列表的页号必须属于当前源快照。@author WangYunL */
export async function readPresentationShowSettings(part, count) {
    if (!(part instanceof Blob)) return null;
    try {
        const value = JSON.parse(await part.text());
        if (!value || !Object.hasOwn(modes, value.mode) || !flags.every(([flag]) => typeof value[flag] === 'boolean')) return null;
        const scope = value.scope;
        if (['all', 'unknown'].includes(scope?.kind)) return value;
        const validPage = page => Number.isInteger(page) && page > 0 && page <= count;
        if (scope?.kind === 'range' && validPage(scope.start) && validPage(scope.end) && scope.end >= scope.start) return value;
        if (scope?.kind === 'custom' && typeof scope.name === 'string' && scope.name.length <= 161
            && Array.isArray(scope.slides) && scope.slides.length > 0 && scope.slides.length <= 160 && scope.slides.every(validPage)) return value;
    } catch {
        // 可选放映配置无法读取时，保留原来的逐页对照。@author WangYunL
    }
    return null;
}

function scopeText(scope) {
    if (!scope || scope.kind === 'unknown') return '待核对';
    if (scope.kind === 'range') return `第 ${scope.start}–${scope.end} 张`;
    if (scope.kind === 'custom') return `${scope.name || '未命名放映'} · 页序 ${scope.slides.join(' → ')}`;
    return '全部幻灯片';
}

/** 自定义放映按已配对的幻灯片身份比较，避免插页或关系编号重写导致误报。@author WangYunL */
function scopeKey(scope, side, pairs) {
    if (!scope || scope.kind === 'unknown') return null;
    if (scope.kind !== 'custom') return scopeText(scope);
    const linked = new Map(pairs.filter(pair => pair.left && pair.right).map(pair => [pair[side], pair.id]));
    return JSON.stringify([scope.kind, scope.name, scope.slides.map(page => linked.get(page) || side + ':' + page)]);
}

/** 整份文稿的选项独立于当前页段，缺失数据分别标为待核对。@author WangYunL */
export function comparePresentationShowSettings(left, right, pairs) {
    const beforeScope = scopeKey(left?.scope, 'left', pairs);
    const afterScope = scopeKey(right?.scope, 'right', pairs);
    const describe = flag => flag === undefined ? '待核对' : flag ? '开启' : '关闭';
    const row = (label, before, after, beforeKey, afterKey) => ({
        label, before, after,
        status: beforeKey == null || afterKey == null ? '待核对' : beforeKey === afterKey ? '相同' : '修改'
    });
    return [
        row('放映模式', modes[left?.mode] || '待核对', modes[right?.mode] || '待核对', left?.mode, right?.mode),
        row('放映范围', scopeText(left?.scope), scopeText(right?.scope), beforeScope, afterScope),
        ...flags.map(([key, label]) => row(label, describe(left?.[key]), describe(right?.[key]), left?.[key], right?.[key]))
    ];
}
