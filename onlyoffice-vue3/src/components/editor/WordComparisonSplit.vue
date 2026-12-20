<template>
    <div ref="scroller" class="word-split-scroll" tabindex="0" role="region" :aria-label="label">
        <div ref="pair" class="word-split-pair" :class="{ 'is-dragging': draft !== null, 'has-focus-side': focusSide }" :style="columns">
            <template v-for="(side, index) in sides" :key="side.key">
                <section :id="sideId(side)" class="word-split-pane"
                    :class="{ 'word-split-pane--parked': isParked(side.key) }" :inert="isParked(side.key)"
                    :style="{ gridColumn: focusSide ? '1 / -1' : (index === 0 ? 1 : 3), '--parked-width': parkedWidths[side.key] }"
                    :aria-label="side.label">
                    <div class="word-split-heading">
                        <slot name="heading" :side="side" />
                    </div>
                    <slot name="pane" :side="side" />
                </section>
                <div v-if="index === 0 && !focusSide" class="word-split-divider" role="separator" tabindex="0"
                    aria-orientation="vertical" :aria-label="side.label + '宽度'"
                    :aria-controls="sideId(side)" :aria-valuemin="minimum" :aria-valuemax="100 - minimum"
                    :aria-valuenow="visualRatio" :aria-valuetext="`原稿 ${visualRatio}%，新版 ${100 - visualRatio}%`"
                    aria-keyshortcuts="ArrowLeft ArrowRight Home End 0" title="拖动或用左右方向键调整，双击或按 0 恢复均分"
                    @keydown="onKey" @pointerdown="begin" @pointermove="move" @pointerup="release"
                    @pointercancel="cancel" @lostpointercapture="cancel" @dblclick="setRatio(50)"></div>
            </template>
            <div v-if="draft !== null" class="word-split-guide" :style="{ left: guideLeft + 'px' }" aria-hidden="true"></div>
        </div>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, useId, watch } from 'vue';

/** 给 Word 两侧保留可操作的最小空间，拖动预览线后一次更新画布宽度。@author WangYunL */
const props = defineProps({
    label: { type: String, required: true },
    sides: { type: Array, required: true },
    focusSide: String
});
const ratio = defineModel({ type: Number, default: 50 });
const handleWidth = 12;
const minPaneWidth = 260;
const baseMinimum = 25;
const scroller = ref(null);
const pair = ref(null);
const width = ref(0);
const draft = ref(null);
const parkedWidths = shallowRef({});
const id = useId();
const available = computed(() => Math.max(0, width.value - handleWidth));
const minimum = computed(() => available.value ? Math.min(50, Math.max(baseMinimum, Math.ceil(minPaneWidth / available.value * 100))) : baseMinimum);
const displayed = computed(() => clamp(Number.isFinite(ratio.value) ? ratio.value : 50));
const visualRatio = computed(() => draft.value === null ? displayed.value : clamp(draft.value));
const guideLeft = computed(() => available.value * visualRatio.value / 100 + handleWidth / 2);
const columns = computed(() => ({
    '--word-left': `${displayed.value}fr`, '--word-right': `${100 - displayed.value}fr`, '--word-divider': `${handleWidth}px`
}));
let observer;
let dragging;

const sideId = side => `word-split-${id}-${side.key}`;
const isParked = key => Boolean(props.focusSide && props.focusSide !== key);

/** 保留隐藏画布的非零布局与实例供联动和定位使用，回到并排时沿用原宽度比例。@author WangYunL */
watch(() => props.focusSide, (side, previous) => {
    if (!side || previous) return;
    finish(false);
    parkedWidths.value = Object.fromEntries(props.sides.map(item => {
        const width = document.getElementById(sideId(item))?.clientWidth;
        return [item.key, width ? `${width}px` : undefined];
    }));
});
function clamp(value) { return Math.min(100 - minimum.value, Math.max(minimum.value, Math.round(value))); }
function setRatio(value) { ratio.value = clamp(value); }
function measure() { width.value = pair.value?.clientWidth || 0; }

/** 捕获指针并临时关闭 iframe 的命中测试，拖过任一画布时仍保持拖动。@author WangYunL */
function begin(event) {
    if (dragging || event.button !== 0 || !event.isPrimary) return;
    measure();
    if (!available.value || minimum.value === 50) return;
    const target = event.currentTarget;
    try { target.setPointerCapture(event.pointerId); } catch { return; }
    event.preventDefault();
    target.focus({ preventScroll: true });
    dragging = { pointer: event.pointerId, x: event.clientX, left: scroller.value.scrollLeft, ratio: displayed.value, target };
    draft.value = displayed.value;
}

function move(event) {
    if (event.pointerId !== dragging?.pointer || !available.value) return;
    const displacement = event.clientX - dragging.x + scroller.value.scrollLeft - dragging.left;
    draft.value = clamp(dragging.ratio + displacement / available.value * 100);
}

function finish(commit) {
    if (!dragging) return;
    const { pointer, target } = dragging;
    const value = draft.value;
    dragging = null;
    draft.value = null;
    if (target.hasPointerCapture(pointer)) target.releasePointerCapture(pointer);
    if (commit && value !== displayed.value) setRatio(value);
}

function release(event) {
    if (event.pointerId !== dragging?.pointer) return;
    move(event);
    finish(true);
}

function cancel(event) {
    if (event.pointerId === dragging?.pointer) finish(false);
}

function onKey(event) {
    if (event.altKey || event.ctrlKey || event.metaKey) return;
    if (dragging) {
        if (event.key === 'Escape') {
            event.preventDefault();
            event.stopPropagation();
            finish(false);
        }
        return;
    }
    const step = event.shiftKey ? 1 : 5;
    const values = { ArrowLeft: displayed.value - step, ArrowRight: displayed.value + step,
        Home: minimum.value, End: 100 - minimum.value, 0: 50 };
    if (!Object.hasOwn(values, event.key)) return;
    event.preventDefault();
    setRatio(values[event.key]);
}

onMounted(() => {
    measure();
    observer = new ResizeObserver(measure);
    observer.observe(pair.value);
});
onBeforeUnmount(() => {
    finish(false);
    observer?.disconnect();
});
</script>

<style scoped>
/* 两个标题共用首行高度，栏宽查询由标题容器承担，避免使子网格失效。@author WangYunL */
.word-split-scroll { min-width: 0; min-height: 0; overflow-x: auto; }
.word-split-pair {
    position: relative; display: grid; grid-template-columns: minmax(0,var(--word-left)) var(--word-divider) minmax(0,var(--word-right));
    grid-template-rows: auto minmax(0,1fr); height: 100%; min-width: 52rem; direction: ltr;
}
.word-split-pane { display: grid; grid-row: 1 / 3; grid-template-rows: subgrid; min-width: 0; min-height: 0; }
.word-split-heading { display: grid; min-width: 0; container: word-compare-pane / inline-size; }
.word-split-divider {
    position: relative; grid-column: 2; grid-row: 1 / 3; min-height: 0; cursor: col-resize; touch-action: none;
    background: var(--office-table-head); border-inline: 1px solid var(--office-line);
}
.word-split-divider::after {
    content: ''; position: absolute; inset: 0; width: 4px; height: 34px; margin: auto; border-radius: 4px;
    background: var(--office-muted);
}
.word-split-divider:hover, .word-split-divider:focus-visible { background: var(--office-accent-soft); }
.word-split-divider:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.word-split-guide { position: absolute; z-index: 2; inset-block: 0; width: 2px; background: var(--office-accent); pointer-events: none; }
.word-split-pair.is-dragging { cursor: col-resize; user-select: none; }
.word-split-pair.is-dragging .word-split-pane { pointer-events: none; }
@media (max-width: 760px) {
    .word-split-pair { min-width: max(44rem, 170vw); }
}
/* 只改变两侧的排布，隐藏的 Word 仍按独立尺寸工作。@author WangYunL */
.word-split-pair.has-focus-side { grid-template-columns: minmax(0,1fr); min-width: 0; overflow: clip; }
.word-split-pane--parked {
    position: absolute; inset: 0 auto 0 0; width: var(--parked-width, min(32rem, 100%));
    grid-template-rows: auto minmax(0,1fr); visibility: hidden; pointer-events: none;
}
</style>
