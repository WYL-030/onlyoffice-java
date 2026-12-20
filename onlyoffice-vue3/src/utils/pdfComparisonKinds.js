/** 同一对照组可属于多种变化。画面标记来源于渲染扫描，和文字层独立。@author WangYunL */
const checks = {
    changed: pair => pair.state !== 'same',
    text: pair => pair.textChanged,
    image: pair => pair.imageChanged,
    size: pair => pair.sizeChanged,
    added: pair => pair.state === 'added',
    removed: pair => pair.state === 'removed',
    moved: pair => pair.moved,
    visibility: pair => pair.visibilityChanged,
    notes: pair => pair.noteState !== 'same',
    links: pair => pair.linksChanged || pair.linkChanges?.partial,
    transition: pair => pair.transitionChanged,
    animation: pair => pair.animationChanged
};

export function matchesComparisonKind(pair, kind) {
    return kind === 'all' || (Object.hasOwn(checks, kind) && Boolean(checks[kind](pair)));
}

/** PDF 与 PPTX 共用页内变化，演示文稿另有备注和结构类型。@author WangYunL */
export function comparisonKindOptions(presentation, supportsLinks, supportsTransitions, supportsAnimations) {
    const general = [
        ['text', '文字变化'], ['image', '渲染画面变化'], ['size', '页面尺寸变化'],
        ['added', presentation ? '新增幻灯片' : '新增页'], ['removed', presentation ? '移除幻灯片' : '移除页']
    ];
    if (!presentation) return [['all', '全部类型'], ...general];
    return [
        ['all', '全部幻灯片'], ['changed', '变化幻灯片'], ...general,
        ['moved', '顺序移动'], ['visibility', '可见性变化'], ['notes', '备注有变化'],
        ...(supportsLinks ? [['links', '链接有变化']] : []),
        ...(supportsTransitions ? [['transition', '切换设置变化']] : []),
        ...(supportsAnimations ? [['animation', '对象动画变化']] : [])
    ];
}
