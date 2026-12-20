import { nextTick, watch } from 'vue';

const sides = ['original', 'revised'];

/** 切换视图时读取真实视口，只记录当前显示的画布。@author WangYunL */
export async function captureWordPairReadingPosition(viewers, focusSide) {
    let timer;
    const read = Promise.all(sides.filter(side => !focusSide || side === focusSide)
        .map(async side => [side, await viewers[side]?.readVisiblePages()]));
    try {
        const positions = await Promise.race([read, new Promise(resolve => {
            timer = window.setTimeout(() => resolve([]), 1200);
        })]);
        return Object.fromEntries(positions.filter(([, state]) => state));
    } catch {
        return {};
    } finally {
        window.clearTimeout(timer);
    }
}

/** 仅在目标画布就绪时恢复一次，回填期间压住自动跟随。@author WangYunL */
export function useWordPairReadingPosition(viewers, { saved, ready, blocked, independentZoom, begin, end }) {
    let handled;
    watch([saved, ready, blocked], async ([positions, available, busy], _, onCleanup) => {
        if (!positions || positions === handled || !available || busy) return;
        let cancelled = false;
        onCleanup(() => { cancelled = true; });
        await nextTick();
        if (cancelled) return;
        handled = positions;
        begin();
        let success = false;
        try {
            const results = await Promise.all(sides.map(async side => {
                const viewer = viewers[side];
                const state = positions[side];
                if (!state) return true;
                if (!viewer) return false;
                if (state.exactPage) return viewer.jumpToPage(state.first);
                // 各侧独立缩放先恢复原倍率，再按新的画布高度恢复阅读位置。@author WangYunL
                if (independentZoom() && state.zoom) await viewer.setZoom(state.zoom);
                if (saved() !== positions) return false;
                if (Number.isFinite(state.progress) && await viewer.alignScroll(state.progress)) return true;
                return viewer.navigateToPage(state.first - 1, state.count);
            }));
            success = results.every(Boolean);
        } finally {
            end(positions, success);
        }
    }, { flush: 'post' });
}
