<template>
    <div class="image-crop" :class="{ 'is-disabled': disabled }" role="group"
        :tabindex="disabled ? -1 : 0" :aria-disabled="disabled" :aria-label="description"
        @pointerdown="begin" @pointermove="update" @pointerup="finish" @pointercancel="cancel"
        @lostpointercapture="cancel" @keydown="adjust">
        <div class="image-crop__box" :class="{ 'is-full': full }" :style="position" aria-hidden="true">
            <span v-for="handle in handles" :key="handle" class="image-crop__handle" :data-handle="handle"></span>
        </div>
    </div>
</template>

<script setup>
import { computed, watch } from 'vue';

/** 选区始终使用已旋转、翻转后的图片像素，显示比例只参与指针换算。@author WangYunL 2026-12-19 */
const props = defineProps({
    bounds: { type: Object, required: true },
    modelValue: { type: Object, required: true },
    disabled: Boolean
});
const emit = defineEmits(['update:modelValue']);
const handles = ['n', 's', 'e', 'w', 'nw', 'ne', 'se', 'sw'];
const arrows = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
const full = computed(() => props.modelValue.width === props.bounds.width && props.modelValue.height === props.bounds.height);
const description = computed(() => {
    const { x, y, width, height } = props.modelValue;
    return `图片裁剪选区，左侧 ${x}，上方 ${y}，宽 ${width}，高 ${height} 像素。方向键移动，Ctrl 加方向键调大小，Shift 加速。`;
});
const position = computed(() => {
    const { x, y, width, height } = props.modelValue;
    return {
        left: x / props.bounds.width * 100 + '%', top: y / props.bounds.height * 100 + '%',
        width: width / props.bounds.width * 100 + '%', height: height / props.bounds.height * 100 + '%'
    };
});
let drag;

/**
 * 将坐标或尺寸限定在指定的像素范围内。
 * @param {number} value 原始数值。
 * @param {number} min 最小值。
 * @param {number} max 最大值。
 * @returns {number} 包含两端的合法值。
 * @author WangYunL 2026-12-19
 */
function clamp(value, min, max) {
    return Math.max(min, Math.min(value, max));
}

/**
 * 按拖动起点的选区计算边界，保持另一侧不动，移动时保持尺寸。
 * @param {object} box 初始矩形。
 * @param {string} mode 移动或八个调整方向之一。
 * @param {number} dx 横向像素偏移。
 * @param {number} dy 纵向像素偏移。
 * @returns {object} 图内至少占一个像素的整数矩形。
 * @author WangYunL 2026-12-19
 */
function offset(box, mode, dx, dy) {
    const { width, height } = props.bounds;
    if (mode === 'move') {
        return { ...box, x: clamp(box.x + dx, 0, width - box.width), y: clamp(box.y + dy, 0, height - box.height) };
    }
    const right = box.x + box.width;
    const bottom = box.y + box.height;
    const x = mode.includes('w') ? clamp(box.x + dx, 0, right - 1) : box.x;
    const y = mode.includes('n') ? clamp(box.y + dy, 0, bottom - 1) : box.y;
    return {
        x, y,
        width: (mode.includes('e') ? clamp(right + dx, x + 1, width) : right) - x,
        height: (mode.includes('s') ? clamp(bottom + dy, y + 1, height) : bottom) - y
    };
}

/**
 * 将当前指针位置换算为原图坐标，保留小数供拖动差值统一取整。
 * @param {PointerEvent} event 覆盖层上的指针事件。
 * @returns {object|null} 映射后的坐标，覆盖层隐藏时返回空值。
 * @author WangYunL 2026-12-19
 */
function point(event) {
    const rect = event.currentTarget.getBoundingClientRect();
    if (!rect.width || !rect.height) return null;
    return {
        x: (event.clientX - rect.left) * props.bounds.width / rect.width,
        y: (event.clientY - rect.top) * props.bounds.height / rect.height
    };
}

/**
 * 记录初始选区和操作方式，捕获指针以便在图片外结束拖动。
 * @param {PointerEvent} event 鼠标主键、触摸或触控笔按下事件。
 * @returns {void} 开始一次可取消的操作。
 * @author WangYunL 2026-12-19
 */
function begin(event) {
    if (drag || props.disabled || !event.isPrimary || event.button !== 0) return;
    const start = point(event);
    if (!start) return;
    const draw = full.value || event.shiftKey || event.target === event.currentTarget;
    const mode = event.target.dataset.handle || (draw ? 'draw' : 'move');
    event.preventDefault();
    event.currentTarget.focus({ preventScroll: true });
    event.currentTarget.setPointerCapture(event.pointerId);
    drag = { id: event.pointerId, start, mode, box: { ...props.modelValue } };
}

/**
 * 按每个轴的起止坐标确定重选范围，允许从任意方向拖回。
 * @param {number} start 起始像素坐标。
 * @param {number} end 当前像素坐标。
 * @param {number} limit 图片在本轴的总像素数。
 * @returns {number[]} 选区起点与长度。
 * @author WangYunL 2026-12-19
 */
function range(start, end, limit) {
    const low = clamp(Math.round(Math.min(start, end)), 0, limit - 1);
    const high = clamp(Math.round(Math.max(start, end)), low + 1, limit);
    return [low, high - low];
}

/**
 * 根据当前位置更新选区，点击未拖动时保留原选区。
 * @param {PointerEvent} event 拖动或抬起事件。
 * @returns {void} 将实际发生的像素变化通知父组件。
 * @author WangYunL 2026-12-19
 */
function update(event) {
    if (!drag || event.pointerId !== drag.id || props.disabled) return;
    const end = point(event);
    if (!end) return;
    const { start, box, mode } = drag;
    const dx = Math.round(end.x - start.x);
    const dy = Math.round(end.y - start.y);
    let next = box;
    if (mode !== 'draw') {
        next = offset(box, mode, dx, dy);
    } else if (dx || dy) {
        const [x, width] = range(start.x, end.x, props.bounds.width);
        const [y, height] = range(start.y, end.y, props.bounds.height);
        next = { x, y, width, height };
    }
    const last = drag.last || box;
    if (Object.keys(next).some(key => next[key] !== last[key])) {
        drag.last = next;
        emit('update:modelValue', next);
    }
}

/**
 * 在抬手位置完成本轮选区更新，浏览器随后自动释放指针。
 * @param {PointerEvent} event 指针抬起事件。
 * @returns {void} 结束拖动。
 * @author WangYunL 2026-12-19
 */
function finish(event) {
    if (!drag || event.pointerId !== drag.id) return;
    update(event);
    drag = null;
}

/**
 * 指针被系统取消或丢失捕获时恢复拖动前的位置。
 * @param {PointerEvent} event 对应的指针事件。
 * @returns {void} 丢弃本次拖动。
 * @author WangYunL 2026-12-19
 */
function cancel(event) {
    if (!drag || event.pointerId !== drag.id) return;
    if (drag.last) emit('update:modelValue', drag.box);
    drag = null;
}

/**
 * 方向键移动，Ctrl 调整右边和底边，Shift 按十像素步长操作，Esc 取消拖动。
 * @param {KeyboardEvent} event 获得焦点后的键盘事件。
 * @returns {void} 更新选区并阻止相应的默认滚动操作。
 * @author WangYunL 2026-12-19
 */
function adjust(event) {
    if (props.disabled) return;
    if (event.key === 'Escape' && drag) {
        event.preventDefault();
        event.stopPropagation();
        const pointerId = drag.id;
        cancel({ pointerId });
        event.currentTarget.releasePointerCapture(pointerId);
        return;
    }
    const vector = arrows[event.key];
    if (drag || !vector || event.altKey || event.metaKey) return;
    event.preventDefault();
    event.stopPropagation();
    const step = event.shiftKey ? 10 : 1;
    emit('update:modelValue', offset(props.modelValue, event.ctrlKey ? 'se' : 'move', vector[0] * step, vector[1] * step));
}

// 旋转后坐标系或操作权限改变时，旧指针不得覆盖新选区。@author WangYunL 2026-12-19
watch([() => props.bounds.width, () => props.bounds.height, () => props.disabled], () => { drag = null; });
</script>

<style scoped>
/* 覆盖层与图片外框等大，选区外遮罩和控制点都限制在图内。@author WangYunL 2026-12-19 */
.image-crop { position: absolute; inset: 0; container-type: size; overflow: hidden; cursor: crosshair; touch-action: none; user-select: none; }
.image-crop:focus-visible { outline: 2px solid var(--office-accent); outline-offset: 2px; }
.image-crop__box { position: absolute; cursor: move; box-shadow: 0 0 0 100cqmax rgb(0 0 0 / 52%), inset 0 0 0 1px white; }
.image-crop__box.is-full { cursor: crosshair; }
.image-crop__box::before, .image-crop__box::after { content: ''; position: absolute; pointer-events: none; border: solid rgb(255 255 255 / 70%); }
.image-crop__box::before { inset: 33.333% 0; border-width: 1px 0; }
.image-crop__box::after { inset: 0 33.333%; border-width: 0 1px; }
.image-crop__handle { position: absolute; display: grid; place-items: center; width: min(32%, 20px); height: min(32%, 20px); }
.image-crop__handle::after { content: ''; width: min(100%, 10px); height: min(100%, 10px); box-sizing: border-box; border: 1px solid #344760; border-radius: 2px; background: white; }
.image-crop__handle[data-handle*="n"] { top: 0; align-items: start; }
.image-crop__handle[data-handle*="s"] { bottom: 0; align-items: end; }
.image-crop__handle[data-handle*="w"] { left: 0; justify-items: start; }
.image-crop__handle[data-handle*="e"] { right: 0; justify-items: end; }
.image-crop__handle:is([data-handle="n"], [data-handle="s"]) { left: 50%; transform: translateX(-50%); cursor: ns-resize; }
.image-crop__handle:is([data-handle="e"], [data-handle="w"]) { top: 50%; transform: translateY(-50%); cursor: ew-resize; }
.image-crop__handle:is([data-handle="nw"], [data-handle="se"]) { cursor: nwse-resize; }
.image-crop__handle:is([data-handle="ne"], [data-handle="sw"]) { cursor: nesw-resize; }
.image-crop.is-disabled, .image-crop.is-disabled * { cursor: default; }
@media (pointer: coarse) {
    .image-crop__handle { width: min(32%, 30px); height: min(32%, 30px); }
    .image-crop__handle::after { width: min(100%, 14px); height: min(100%, 14px); }
}
</style>
