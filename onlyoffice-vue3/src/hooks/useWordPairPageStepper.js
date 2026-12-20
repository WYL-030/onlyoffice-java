import { computed, reactive, shallowRef } from 'vue';
import { captureWordPairReadingPosition } from './useWordPairReadingPosition.js';

/** 原生跳页可能让上一页仍露出一小段。确认目标后，以该页继续逐页浏览。@author WangYunL */
export function useWordPairPageStepper(viewers, pageStates, limits, sides, focusSide) {
    const confirmed = reactive({});
    const previousPositions = shallowRef({});
    const nextPositions = shallowRef({});

    function currentPage(key) {
        const state = pageStates[key];
        if (!state || !limits[key]) return null;
        const remembered = confirmed[key];
        const sameViewport = remembered && remembered.first === state.first && remembered.last === state.last && remembered.count === state.count;
        return sameViewport ? remembered.page : state.first;
    }

    function visibleSides(requestedSide) {
        const selected = focusSide() || requestedSide;
        return sides().filter(side => !selected || side.key === selected);
    }

    function targets(direction, requestedSide) {
        return visibleSides(requestedSide).flatMap(side => {
            const current = currentPage(side.key);
            if (current === null) return [];
            const page = current + direction;
            return page > 0 && page <= limits[side.key] ? [{ ...side, page }] : [];
        });
    }

    /** 跳转首末页使用各文档自己的页数，独显时可见侧优先于工具栏选项。@author WangYunL */
    function boundaryTargets(toEnd, requestedSide) {
        return visibleSides(requestedSide).flatMap(side => {
            const current = currentPage(side.key);
            const page = toEnd ? limits[side.key] : 1;
            return current === null || current === page ? [] : [{ ...side, page }];
        });
    }

    /** 各侧页码均通过当前版式校验后再定位，空白侧保持原视口。@author WangYunL */
    function pairTargets({ originalPage, revisedPage }) {
        const pages = { original: originalPage, revised: revisedPage };
        const requested = sides().filter(side => pages[side.key] !== null);
        if (requested.some(side => !(pages[side.key] >= 1 && pages[side.key] <= limits[side.key]))) return [];
        return requested.map(side => ({ ...side, page: pages[side.key] }));
    }

    async function jump({ key, page }) {
        const viewer = viewers[key];
        if (!await viewer?.jumpToPage(page)) {
            confirmed[key] = null;
            return false;
        }
        const position = await viewer.readVisiblePages();
        if (position) pageStates[key] = position;
        confirmed[key] = position && page >= position.first && page <= position.last ? { ...position, page } : null;
        return true;
    }

    /** 只记录成功跳转的侧，未受本次翻页影响的位置不参与返回。@author WangYunL */
    async function jumpWithReturn(targetsToJump) {
        const before = await captureWordPairReadingPosition(viewers, targetsToJump.length === 1 ? targetsToJump[0].key : undefined);
        const results = await Promise.all(targetsToJump.map(jump));
        if (results.some(Boolean)) {
            previousPositions.value = Object.fromEntries(targetsToJump.flatMap(({ key }, index) =>
                results[index] && before[key] ? [[key, before[key]]] : []));
            nextPositions.value = {};
        }
        return results;
    }

    /** 往返阅读时保存离开前的视口，只转移已成功恢复的位置。@author WangYunL */
    async function moveThroughJumpHistory(forward) {
        const source = forward ? nextPositions : previousPositions;
        const destination = forward ? previousPositions : nextPositions;
        const positions = source.value;
        const available = visibleSides().filter(({ key }) => positions[key]);
        if (!available.length) return false;
        const leaving = await captureWordPairReadingPosition(viewers, available.length === 1 ? available[0].key : undefined);
        const results = await Promise.all(available.map(async ({ key }) => {
            try {
                const state = positions[key];
                const viewer = viewers[key];
                if (Number.isFinite(state.progress) && await viewer?.alignScroll(state.progress)) {
                    confirmed[key] = null;
                    // 主动读取已恢复的可见页，避免工具栏继续按跳转后的页码判断按钮。@author WangYunL
                    const current = await viewer.readVisiblePages();
                    if (current) pageStates[key] = current;
                    return true;
                }
                return await jump({ key, page: state.first });
            } catch {
                return false;
            }
        }));
        const remaining = { ...positions };
        const inverse = { ...destination.value };
        for (const [index, { key }] of available.entries()) {
            if (!results[index]) continue;
            delete remaining[key];
            if (leaving[key]) inverse[key] = leaving[key];
        }
        source.value = remaining;
        destination.value = inverse;
        return results.every(Boolean);
    }

    return {
        targets, boundaryTargets, pairTargets, jumpWithReturn, moveThroughJumpHistory,
        canReturn: computed(() => visibleSides().some(({ key }) => previousPositions.value[key])),
        canGoForward: computed(() => visibleSides().some(({ key }) => nextPositions.value[key])),
        canChooseSide: computed(() => !focusSide())
    };
}
