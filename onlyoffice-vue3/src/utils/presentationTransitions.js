const effects = { fade: '淡化', push: '推进', wipe: '擦除', cut: '切换', split: '分割', cover: '覆盖',
    pull: '揭开', morph: '平滑切换', zoom: '缩放', wheel: '轮盘', dissolve: '溶解', randomBar: '随机线条' };
const speeds = { slow: '慢速', med: '中速', fast: '快速' };
const modes = ['', ...Object.keys(speeds)];

function millis(value) {
    return value === null || (Number.isInteger(value) && value >= 0 && value <= 0xffffffff);
}

/** 可选切换元数据必须与原始幻灯片数量和结构一致。@author WangYunL */
export async function readSlideTransitions(part, count) {
    if (!(part instanceof Blob)) return null;
    try {
        const data = JSON.parse(await part.text());
        return Array.isArray(data) && data.length === count && data.every(item =>
            typeof item?.effect === 'string' && item.effect.length <= 128
            && typeof item.parameters === 'string' && item.parameters.length <= 240
            && typeof item.parametersHash === 'string' && /^[a-f0-9]{64}$/.test(item.parametersHash)
            && modes.includes(item.speed) && millis(item.duration) && millis(item.advanceAfter)
            && typeof item.onClick === 'boolean') ? data : null;
    } catch {
        return null;
    }
}

/** 仅在两张已配对幻灯片的数据都可用时判断变化。@author WangYunL */
export function slideTransitionChanged(before, after) {
    return Boolean(before && after && ['effect', 'parametersHash', 'speed', 'duration', 'onClick', 'advanceAfter']
        .some(key => before[key] !== after[key]));
}

/** 在线明细和 CSV 共用切换说明，效果时间和自动换片延时分别展示。@author WangYunL */
export function slideTransitionSummary(transition) {
    if (!transition) return '';
    const { effect, parameters, speed, duration, onClick, advanceAfter } = transition;
    const details = [effect ? (Object.hasOwn(effects, effect) ? effects[effect] : effect) : '无切换效果'];
    if (parameters) details.push(parameters);
    if (duration !== null) details.push(`效果时长 ${duration / 1000} 秒`);
    else if (speed) details.push(speeds[speed]);
    details.push(onClick ? '允许单击换片' : '关闭单击换片');
    details.push(advanceAfter === null ? '未设置自动换片' : `${advanceAfter / 1000} 秒后自动换片`);
    return details.join(' · ');
}
