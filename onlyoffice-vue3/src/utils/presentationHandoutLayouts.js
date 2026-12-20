/** 普通讲义和 ZIP 共用多张幻灯片版式名称与接口参数。@author WangYunL */
export const presentationHandoutLayouts = [
    { value: 'fullSlide', count: 1, description: '单张画面等比放大' },
    { value: 'twoSlides', count: 2, description: '1 列 × 2 行，保留较大的画面' },
    { value: 'threeSlides', count: 3, description: '左侧幻灯片，右侧手写横线' },
    { value: 'fourSlides', count: 4, description: '2 列 × 2 行' },
    { value: 'sixSlides', count: 6, description: '2 列 × 3 行' },
    { value: 'nineSlides', count: 9, description: '3 列 × 3 行，适合浏览全稿' }
];

/** 画面有多列时才显示按行或按列的设置。@author WangYunL */
export const supportsHandoutSlideOrder = layout =>
    presentationHandoutLayouts.some(option => option.value === layout && option.count > 3);

/** 单份与批量纸面文字沿用服务端的单行长度限制。@author WangYunL */
export const handoutMarginTextLimit = 48;

/** 两个导出入口使用同一组纸型选项。@author WangYunL */
export const presentationHandoutPapers = [
    { value: 'a3', label: 'A3' },
    { value: 'a4', label: 'A4' },
    { value: 'a5', label: 'A5' },
    { value: 'letter', label: 'Letter' },
    { value: 'legal', label: 'Legal' },
    { value: 'custom', label: '自定义' }
];

export const handoutPaperMinMm = 100;
export const handoutPaperMaxMm = 5080;

/** 固定纸型不提交隐藏输入，自定义纸面以短边、长边为基准。@author WangYunL */
export function handoutCustomPaperFields(paper, shortEdgeMm, longEdgeMm) {
    if (paper !== 'custom') return {};
    const valid = [shortEdgeMm, longEdgeMm].every(edge =>
        Number.isFinite(edge) && edge >= handoutPaperMinMm && edge <= handoutPaperMaxMm);
    if (!valid) throw new Error('自定义纸型边长须在 100 至 5080 毫米之间');
    if (shortEdgeMm > longEdgeMm) throw new Error('自定义纸型短边须小于或等于长边');
    return { shortEdgeMm, longEdgeMm };
}
