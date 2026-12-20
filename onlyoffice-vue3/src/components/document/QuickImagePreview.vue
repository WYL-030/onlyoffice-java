<template>
    <section class="quick-image" aria-label="图片预览">
        <div v-if="natural" class="quick-image__tools">
            <slot name="tools" />
            <label>缩放
                <select v-model="zoom" aria-label="图片缩放">
                    <option value="fit">适合窗口</option>
                    <option v-for="level in levels" :key="level" :value="level">{{ level }}%</option>
                </select>
            </label>
            <button v-if="!crop" type="button" @click="rotateRight">向右旋转 90°</button>
            <button v-if="!crop" type="button" :aria-pressed="flipHorizontal" @click="toggleFlip('horizontal')">水平翻转</button>
            <button v-if="!crop" type="button" :aria-pressed="flipVertical" @click="toggleFlip('vertical')">垂直翻转</button>
            <button v-if="!crop" type="button" :disabled="!transformed && zoom === 'fit'" @click="reset">重置视图</button>
            <button type="button" :aria-pressed="Boolean(crop)" :disabled="exporting || preparingCopy" @click="toggleCrop">
                {{ crop ? '退出裁剪' : '裁剪与调整尺寸' }}
            </button>
            <button v-if="crop" type="button" :disabled="preparingCopy" @click="cropOcr.show()">识别选区文字</button>
            <span v-if="crop" class="form-help">拖动框选，拖动边角调整范围</span>
            <button v-if="!crop && (transformed || exporting)" type="button" :disabled="exporting" @click="downloadAdjusted">
                {{ exporting ? '正在生成 PNG…' : flipHorizontal || flipVertical ? '下载调整后的 PNG' : '下载旋转 PNG' }}
            </button>
        </div>
        <p v-if="exportError" class="document-dialog__error" role="alert">{{ exportError }}</p>
        <div :class="{ 'quick-image__workspace': crop }">
            <div ref="viewport" class="quick-image__viewport" tabindex="0" role="region" aria-label="图片画布">
                <div class="quick-image__surface">
                    <div class="quick-image__frame" :style="frameSize">
                        <img ref="previewImage" :src="url" :alt="name" :style="imageStyle" @load="readSize" @error="emit('error')" />
                        <ImageCropSelection v-if="crop" v-model="crop" :bounds="bounds" :disabled="preparingCopy" />
                    </div>
                </div>
            </div>
            <ImageCropPanel v-if="crop" v-model="crop" :source="previewImage" :name="name" :bounds="bounds"
                :rotation="rotation" :flip-horizontal="flipHorizontal" :flip-vertical="flipVertical" :can-save="canSave"
                @busy="preparingCopy = $event" @copy="emit('copy', $event)" />
        </div>
        <ImageCropOcrDialog v-if="crop" ref="cropOcr" :image="previewImage" :crop="crop" :rotation="rotation"
            :horizontal="flipHorizontal" :vertical="flipVertical" :enable-table-import="enableTableImport"
            @ocr-table="emit('ocr-table', $event)" />
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { useElementSize } from '@vueuse/core';
import { rasterImage } from '@/utils/ocrRaster.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import ImageCropSelection from './ImageCropSelection.vue';
import ImageCropPanel from './ImageCropPanel.vue';
import ImageCropOcrDialog from './ImageCropOcrDialog.vue';

/** 整图识别读取原图，选区识别单独采用当前方向与像素范围。@author WangYunL 2026-12-20 */
const props = defineProps({ url: { type: String, required: true }, name: { type: String, required: true },
    canSave: Boolean, enableTableImport: Boolean, initialCrop: Boolean });
const emit = defineEmits(['loaded', 'error', 'copy', 'ocr-table']);
const cropOcr = ref(null);
const crop = ref(null);
const preparingCopy = ref(false);
const viewport = ref(null);
const previewImage = ref(null);
const natural = shallowRef(null);
const zoom = ref('fit');
const rotation = ref(0);
const flipHorizontal = ref(false);
const flipVertical = ref(false);
const transformed = computed(() => Boolean(rotation.value || flipHorizontal.value || flipVertical.value));
const exporting = ref(false);
const exportError = ref('');
const maxEdge = 8192;
const maxPixels = 20000000;
let disposed = false;
const levels = [50, 100, 150, 200, 300, 400];
const { width: canvasWidth, height: canvasHeight } = useElementSize(viewport);

const rotated = computed(() => rotation.value % 180 !== 0);
const bounds = computed(() => {
    if (!natural.value) return null;
    const { width, height } = natural.value;
    return rotated.value ? { width: height, height: width } : { width, height };
});
const factor = computed(() => {
    if (zoom.value !== 'fit') return zoom.value / 100;
    if (!bounds.value || !canvasWidth.value || !canvasHeight.value) return 1;
    return Math.min(1, canvasWidth.value / bounds.value.width, canvasHeight.value / bounds.value.height);
});
const scaledSize = ({ width, height }) => ({ width: `${width * factor.value}px`, height: `${height * factor.value}px` });
const frameSize = computed(() => bounds.value ? scaledSize(bounds.value) : {});
const imageStyle = computed(() => natural.value
    ? { ...scaledSize(natural.value), transform: `translate(-50%, -50%) scale(${flipHorizontal.value ? -1 : 1}, ${flipVertical.value ? -1 : 1}) rotate(${rotation.value}deg)` } : {});

/**
 * 图片加载后按实际像素初始化预览，裁剪工具入口默认选取全图。
 * @param {Event} event 图片加载事件。
 * @returns {void} 更新尺寸并通知父层。
 * @author WangYunL 2026-12-20
 */
function readSize(event) {
    const { naturalWidth, naturalHeight } = event.currentTarget;
    natural.value = { width: naturalWidth, height: naturalHeight };
    if (props.initialCrop && !crop.value) toggleCrop();
    emit('loaded');
}

function rotateRight() {
    rotation.value = (rotation.value + 90) % 360;
    exportError.value = '';
}

/**
 * 以当前方向的整张图开启裁剪，退出时还原原来的预览方向和缩放。
 * @returns {void} 开关本地选区，不修改原图和已有预览状态。
 * @author WangYunL 2026-12-19
 */
function toggleCrop() {
    if (!bounds.value || exporting.value || preparingCopy.value) return;
    exportError.value = '';
    crop.value = crop.value ? null : { x: 0, y: 0, ...bounds.value };
}

/** 翻转按当前画面的水平或垂直方向计算。@author WangYunL */
function toggleFlip(axis) {
    const state = axis === 'horizontal' ? flipHorizontal : flipVertical;
    state.value = !state.value;
    exportError.value = '';
}

function reset() {
    rotation.value = 0;
    flipHorizontal.value = flipVertical.value = false;
    zoom.value = 'fit';
    exportError.value = '';
    viewport.value?.scrollTo(0, 0);
}

/** PNG 使用源像素和点击时的方向，不受预览缩放影响。@author WangYunL */
async function downloadAdjusted() {
    if (exporting.value || !transformed.value || !natural.value || !previewImage.value) return;
    const angle = rotation.value;
    const horizontal = flipHorizontal.value;
    const vertical = flipVertical.value;
    const { width, height } = bounds.value;
    if (Math.max(width, height) > maxEdge || width * height > maxPixels) {
        exportError.value = '图片尺寸过大，无法生成 PNG 副本。';
        return;
    }
    exporting.value = true;
    exportError.value = '';
    const canvas = document.createElement('canvas');
    try {
        canvas.width = width;
        canvas.height = height;
        const context = canvas.getContext('2d');
        if (!context) throw new Error('无法建立图像画布');
        context.translate(width / 2, height / 2);
        context.scale(horizontal ? -1 : 1, vertical ? -1 : 1);
        context.rotate(angle * Math.PI / 180);
        context.drawImage(previewImage.value, -natural.value.width / 2, -natural.value.height / 2);
        const blob = await new Promise(resolve => canvas.toBlob(resolve, 'image/png'));
        if (!blob) throw new Error('无法编码 PNG');
        if (!disposed) {
            const name = props.name.replace(/\.[^.]+$/u, '');
            const changes = [angle ? `旋转${angle}度` : '', horizontal ? '水平翻转' : '', vertical ? '垂直翻转' : ''];
            saveDownload(blob, `${name}-${changes.filter(Boolean).join('-')}.png`);
        }
    } catch {
        if (!disposed) exportError.value = '暂时无法生成 PNG 副本，请重试。';
    } finally {
        canvas.width = canvas.height = 0;
        exporting.value = false;
    }
}

function raster(signal) {
    return rasterImage(previewImage.value, signal);
}

defineExpose({ raster });
onBeforeUnmount(() => { disposed = true; });
</script>

<style scoped>
/* 图片外框按旋转后的宽高占位，使放大时可滚动到四个边缘。@author WangYunL */
.quick-image__tools { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 8px; margin-block: 8px; }
.quick-image__tools :is(button, select), .quick-image__tools :slotted(button) { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.quick-image__tools button:disabled { opacity: .55; }
.quick-image__tools button[aria-pressed='true'] { border-color: var(--office-accent); color: var(--office-accent); }
.quick-image__viewport { height: min(56dvh, 680px); overflow: auto; background: var(--office-table-head); }
.quick-image__surface { display: grid; place-items: center; width: max-content; min-width: 100%; min-height: 100%; }
.quick-image__frame { position: relative; }
.quick-image img { position: absolute; inset: 50% auto auto 50%; display: block; max-width: none; }
/* 裁剪面板独立于滚动画布，选区和原图始终共用同一显示矩形。@author WangYunL 2026-12-19 */
.quick-image__workspace { display: grid; grid-template-columns: minmax(0, 1fr) 260px; gap: 14px; }
.quick-image__workspace .quick-image__viewport { min-width: 0; height: clamp(340px, 56dvh, 680px); }
@media (max-width: 760px) {
    .quick-image__workspace { grid-template-columns: minmax(0, 1fr); }
    .quick-image__workspace .quick-image__viewport { min-height: 0; height: min(38dvh, 360px); }
}
</style>
