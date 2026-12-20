/** 内部指定页通过已经配对的幻灯片识别，页号或 ZIP 关系编号变化本身不产生链接差异。@author WangYunL */
export function presentationLinkTargets(pairs) {
    const original = new Map();
    const revised = new Map();
    for (const pair of pairs) {
        if (pair.left && pair.right) {
            original.set(pair.left, pair.id);
            revised.set(pair.right, pair.id);
        }
    }
    return { original, revised };
}

export function comparePresentationLinks(before, after, targets) {
    const left = before?.links || [];
    const right = after?.links || [];
    const leftCount = before?.count || 0;
    const rightCount = after?.count || 0;
    const partial = left.length < leftCount || right.length < rightCount;
    const leftTarget = entry => targetKey(entry, targets.original, 'original');
    const rightTarget = entry => targetKey(entry, targets.revised, 'revised');
    const matches = new Map();
    const used = new Set();
    pair(left, right, matches, used,
        entry => [position(entry), anchor(entry), leftTarget(entry)], entry => [position(entry), anchor(entry), rightTarget(entry)]);
    pair(left, right, matches, used, entry => [anchor(entry), leftTarget(entry)], entry => [anchor(entry), rightTarget(entry)]);
    pair(left, right, matches, used, anchor);
    pair(left, right, matches, used, entry => [placement(entry), leftTarget(entry)], entry => [placement(entry), rightTarget(entry)]);
    pair(left, right, matches, used, entry => [entry.carrier, entry.trigger, entry.label]);
    pair(left, right, matches, used, position);
    const items = [];
    for (const [index, entry] of left.entries()) {
        const next = right[matches.get(index)];
        if (!next || JSON.stringify(leftTarget(entry)) !== JSON.stringify(rightTarget(next))) {
            items.push({ before: entry, after: next, operation: next ? '变更' : '删除' });
        }
    }
    for (const [index, entry] of right.entries()) {
        if (!used.has(index)) items.push({ before: undefined, after: entry, operation: '新增' });
    }
    return { items, partial, countChanged: leftCount !== rightCount };
}

function targetKey(entry, common, side) {
    const target = entry.target;
    const slide = target.slide ? common.get(target.slide) || `${side}:${target.slide}` : '';
    return [slide, target.fingerprint];
}

function placement(entry) {
    return [entry.carrier, entry.trigger, entry.objectKind, entry.owner];
}

function anchor(entry) {
    return [placement(entry), entry.label];
}

function position(entry) {
    return [entry.carrier, entry.trigger, entry.objectKind, entry.position];
}

/** 先用目标与对象的组合配对，剩余记录使用显示文字或实际对象位置。@author WangYunL */
function pair(left, right, matches, used, getLeft, getRight = getLeft) {
    const options = new Map();
    for (const [index, entry] of right.entries()) {
        if (used.has(index)) continue;
        const key = JSON.stringify(getRight(entry));
        const bucket = options.get(key) || [];
        bucket.push(index);
        options.set(key, bucket);
    }
    for (const [index, entry] of left.entries()) {
        if (matches.has(index)) continue;
        const bucket = options.get(JSON.stringify(getLeft(entry)));
        if (bucket?.length) {
            const next = bucket.shift();
            matches.set(index, next);
            used.add(next);
        }
    }
}

const actions = new Map([
    ['nextslide', '下一张幻灯片'], ['previousslide', '上一张幻灯片'],
    ['firstslide', '第一张幻灯片'], ['lastslide', '最后一张幻灯片'],
    ['lastslideviewed', '上次查看的幻灯片'], ['endshow', '结束放映']
]);

/** 只展示保存的地址和动作，内部页号使用各侧的原始编号。@author WangYunL */
export function presentationLinkTargetText(target) {
    if (target.slide) return `第 ${target.slide} 张幻灯片${target.slideTitle ? ' · ' + target.slideTitle : ''}`;
    if (target.uri) return target.uri;
    if (target.unresolved) return '未解析到链接目标';
    const rule = /^ppaction:\/\/hlinkshowjump\?jump=([^&]+)/.exec(target.action)?.[1];
    return actions.get(rule) || target.action || '未解析到链接目标';
}

export function presentationLinkActionText(target) {
    if (target.uri || target.unresolved || (target.slide && target.action !== 'ppaction://hlinksldjump')) return target.action;
    return '';
}

export function presentationLinkCountText(comparison) {
    if (!comparison) return '';
    const count = comparison.items.length;
    if (count) return `链接变化 ${count} 处`;
    if (comparison.countChanged) return '链接数量变化';
    return '';
}

export function summarizePresentationLinks(comparison, side) {
    const values = comparison?.items.map(item => {
        const entry = item[side];
        if (!entry) return '';
        const trigger = entry.trigger === 'click' ? '点击' : '悬停';
        const target = presentationLinkTargetText(entry.target);
        const tip = entry.target.tooltip ? `；提示 ${entry.target.tooltip}` : '';
        const savedAction = presentationLinkActionText(entry.target);
        const action = savedAction ? `；动作 ${savedAction}` : '';
        return `${item.operation} · ${trigger} · ${entry.label} → ${target}${tip}${action}`;
    }).filter(Boolean).join('\n') || '';
    return values.length > 12000 ? `${Array.from(values).slice(0, 11999).join('')}…` : values;
}
