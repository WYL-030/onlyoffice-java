/** 动画摘要逐页解析，旧响应或无效部件仍可做静态对照。@author WangYunL */
export async function readSlideAnimations(part, count) {
    if (!(part instanceof Blob)) return null;
    try {
        const data = JSON.parse(await part.text());
        return Array.isArray(data) && data.length === count && data.every(item =>
            typeof item?.readable === 'boolean' && typeof item.fingerprint === 'string'
            && (item.fingerprint === '' || /^[a-f0-9]{64}$/.test(item.fingerprint))
            && Number.isInteger(item.count) && item.count >= 0 && item.count <= 6000
            && Array.isArray(item.summaries) && item.summaries.length <= 12 && item.summaries.length <= item.count
            && item.summaries.every(summary => typeof summary === 'string' && summary.length <= 241)) ? data : null;
    } catch {
        return null;
    }
}

/** 已保存的时间线可能超出摘要范围，保留提示供在线界面和导出共同使用。@author WangYunL */
export function slideAnimationSummary(animation) {
    if (!animation) return '';
    if (!animation.readable) return '动画时间线待核对';
    if (!animation.fingerprint) return '未保存动画';
    if (!animation.count) return '已保存动画时间线';
    const remaining = animation.count - animation.summaries.length;
    return [`${animation.count} 个动画效果`, ...animation.summaries,
        ...(remaining ? [`另有 ${remaining} 个效果`] : [])].join('\n');
}
