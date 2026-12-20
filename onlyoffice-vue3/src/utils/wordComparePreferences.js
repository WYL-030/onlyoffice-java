const key = 'onlyoffice.word.compare.layout.v1';
const modes = ['scroll', 'page', 'content'];

/** 保存浏览器中的布局和滚动选项，旧记录沿用差异清单自适应宽度。@author WangYunL */
export const wordCompareDefaults = Object.freeze({ splitRatio: 50, listWidth: 0, linked: true, syncMode: 'scroll' });
export const wordListSizing = Object.freeze({ minimum: 210, maximum: 520, canvas: 480, divider: 10 });

function checked(value) {
    const ratio = value?.splitRatio;
    const width = value?.listWidth;
    return {
        splitRatio: Number.isInteger(ratio) && ratio >= 25 && ratio <= 75 ? ratio : wordCompareDefaults.splitRatio,
        listWidth: Number.isInteger(width) && width >= wordListSizing.minimum && width <= wordListSizing.maximum
            ? width : wordCompareDefaults.listWidth,
        linked: typeof value?.linked === 'boolean' ? value.linked : wordCompareDefaults.linked,
        syncMode: modes.includes(value?.syncMode) ? value.syncMode : wordCompareDefaults.syncMode
    };
}

export function readWordComparePreferences() {
    try {
        return checked(JSON.parse(window.localStorage.getItem(key)));
    } catch {
        return { ...wordCompareDefaults };
    }
}

export function saveWordComparePreferences(value) {
    try {
        window.localStorage.setItem(key, JSON.stringify(checked(value)));
    } catch {
        // 同次比较仍可使用当前调整，浏览器拒绝存储时不会影响文档查看。@author WangYunL
    }
}
