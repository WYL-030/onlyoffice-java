<template>
    <div ref="handle" class="change-list-divider" role="separator" :tabindex="adjustable ? 0 : -1"
        aria-orientation="vertical" aria-label="差异清单宽度" :aria-controls="controls"
        :aria-disabled="!adjustable" :aria-valuemin="minimum" :aria-valuemax="maximum" :aria-valuenow="draft ?? width"
        :aria-valuetext="(draft ?? width) + ' 像素'" aria-keyshortcuts="ArrowLeft ArrowRight Home End 0"
        title="拖动或用方向键调整差异清单宽度，双击或按 0 恢复自动宽度"
        @pointerdown="begin" @pointermove="move" @pointerup="release" @pointercancel="cancel"
        @lostpointercapture="cancel" @keydown="onKey" @dblclick="reset">
        <span v-if="draft !== null" class="change-list-divider__guide" :style="{ left: (draft - width) + 'px' }" aria-hidden="true"></span>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { wordListSizing } from '@/utils/wordComparePreferences.js';

/** 拖动时仅预览清单边界，提交后才改变 Word 画布尺寸。@author WangYunL */
const props = defineProps({ controls: { type: String, required: true } });
const selected = defineModel({ type: Number, default: 0 });
const emit = defineEmits(['dragging']);
const { minimum, maximum: limit, canvas, divider } = wordListSizing;
const handle = ref(null);
const width = ref(minimum);
const maximum = ref(minimum);
const draft = ref(null);
const adjustable = computed(() => maximum.value > minimum);
let observer;
let dragging;

function measure() {
    const sidebar = document.getElementById(props.controls);
    if (!sidebar || !handle.value) return;
    const available = handle.value.parentElement.clientWidth - canvas - divider;
    maximum.value = Math.max(minimum, Math.min(limit, available));
    width.value = Math.round(sidebar.getBoundingClientRect().width);
}

function clamp(value) { return Math.min(maximum.value, Math.max(minimum, Math.round(value))); }
function reset() { selected.value = 0; }

function begin(event) {
    if (dragging || event.button !== 0 || !event.isPrimary) return;
    measure();
    if (!adjustable.value) return;
    const target = event.currentTarget;
    try { target.setPointerCapture(event.pointerId); } catch { return; }
    event.preventDefault();
    target.focus({ preventScroll: true });
    dragging = { pointer: event.pointerId, x: event.clientX, width: width.value, target };
    draft.value = width.value;
    emit('dragging', true);
}

function move(event) {
    if (event.pointerId !== dragging?.pointer) return;
    draft.value = clamp(dragging.width + event.clientX - dragging.x);
}

function finish(commit) {
    if (!dragging) return;
    const { pointer, target } = dragging;
    const value = draft.value;
    dragging = undefined;
    draft.value = null;
    emit('dragging', false);
    if (target.hasPointerCapture(pointer)) target.releasePointerCapture(pointer);
    if (commit && value !== width.value) selected.value = value;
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
    if (event.key === '0') {
        event.preventDefault();
        reset();
        return;
    }
    if (!adjustable.value) return;
    const step = event.shiftKey ? 4 : 16;
    const values = { ArrowLeft: width.value - step, ArrowRight: width.value + step, Home: minimum, End: maximum.value };
    if (!Object.hasOwn(values, event.key)) return;
    event.preventDefault();
    const value = clamp(values[event.key]);
    if (value !== width.value) selected.value = value;
}

onMounted(() => {
    measure();
    observer = new ResizeObserver(measure);
    const sidebar = document.getElementById(props.controls);
    observer.observe(handle.value.parentElement);
    if (sidebar) observer.observe(sidebar);
});
onBeforeUnmount(() => {
    finish(false);
    observer?.disconnect();
});
</script>

<style scoped>
/* 清单与正文之间的握把独立于左右 Word 画布的分隔条。@author WangYunL */
.change-list-divider { position: relative; z-index: 1; min-width: 0; cursor: col-resize; touch-action: none; background: var(--office-table-head); }
.change-list-divider[aria-disabled=true] { cursor: default; }
.change-list-divider::after { content: ''; position: absolute; inset: 0; margin: auto; width: 3px; height: 34px; border-radius: 4px; background: var(--office-muted); }
.change-list-divider:hover, .change-list-divider:focus-visible { background: var(--office-accent-soft); }
.change-list-divider:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.change-list-divider__guide { position: absolute; z-index: 2; inset-block: 0; width: 2px; background: var(--office-accent); pointer-events: none; }
@media (max-width: 760px) { .change-list-divider { display: none; } }
</style>
