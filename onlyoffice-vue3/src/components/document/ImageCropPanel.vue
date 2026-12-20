<template>
    <section class="crop-panel" aria-label="裁剪和导出设置">
        <div class="crop-panel__row">
            <strong>裁剪范围</strong>
            <small>画面 {{ bounds.width }} × {{ bounds.height }} px</small>
        </div>
        <div class="crop-panel__choices" role="group" aria-label="居中选区">
            <button type="button" :disabled="busy" @click="center()">全图</button>
            <button v-for="[w, h] in presets" :key="w" type="button" :disabled="busy || bounds.width < w || bounds.height < h"
                @click="center(w, h)">{{ w }}:{{ h }}</button>
        </div>
        <div class="crop-panel__grid">
            <label v-for="field in fields" :key="field.key">{{ field.label }}
                <input type="number" step="1" :min="field.min" :max="field.max" :disabled="busy"
                    :aria-label="field.label" :value="modelValue[field.key]" @keydown.enter.prevent="$event.target.blur()"
                    @change="commitField(field, $event.target)">
            </label>
        </div>
        <div class="crop-panel__row crop-panel__divider">
            <strong>输出尺寸</strong>
            <label><input v-model="locked" type="checkbox" :disabled="busy" @change="syncRatio">锁定比例</label>
        </div>
        <div class="crop-panel__grid">
            <label>宽度
                <input type="number" min="1" max="8192" step="1" aria-label="输出宽度" :value="width"
                    :disabled="busy" @input="resize('width', $event.target.valueAsNumber)">
            </label>
            <label>高度
                <input type="number" min="1" max="8192" step="1" aria-label="输出高度" :value="height"
                    :disabled="busy" @input="resize('height', $event.target.valueAsNumber)">
            </label>
        </div>
        <div class="crop-panel__row">
            <button type="button" class="crop-panel__reset" :disabled="busy" @click="resetSize">使用选区原尺寸</button>
            <select v-model="format" aria-label="输出格式" :disabled="busy">
                <option value="png">PNG</option>
                <option value="jpeg">JPEG</option>
                <option value="pdf">PDF</option>
            </select>
        </div>
        <template v-if="format === 'pdf'">
            <label class="crop-panel__row">纸张
                <select v-model="paper" aria-label="PDF 纸张" :disabled="busy">
                    <option value="A4">A4</option>
                    <option value="A3">A3</option>
                    <option value="image">按图片尺寸（96 dpi）</option>
                </select>
            </label>
            <div v-if="paper !== 'image'" class="crop-panel__grid">
                <label>方向
                    <select v-model="orientation" :disabled="busy" aria-label="PDF 方向">
                        <option value="auto">自动</option>
                        <option value="portrait">纵向</option>
                        <option value="landscape">横向</option>
                    </select>
                </label>
                <label>最小边距
                    <select v-model.number="margin" :disabled="busy" aria-label="PDF 最小边距">
                        <option v-for="mm in [0, 5, 10, 15, 20]" :key="mm" :value="mm">{{ mm }} mm</option>
                    </select>
                </label>
            </div>
            <small>单页图片 PDF，按输出尺寸等比居中，文字不可直接选取。</small>
        </template>
        <label v-if="format !== 'png'" class="crop-panel__row">质量
            <input v-model.number="quality" type="range" min="1" max="100" aria-label="JPEG 质量" :disabled="busy">
            <span>{{ quality }}%</span>
        </label>
        <small>{{ format === 'png' ? '保留透明区域。' : '透明区域填充为白色。' }}动图将导出为静态图片。</small>
        <p v-if="error || invalid" role="alert" class="document-dialog__error">{{ error || invalid }}</p>
        <div class="crop-panel__actions">
            <ElButton type="primary" :disabled="Boolean(invalid) || busy" :loading="action === 'download'"
                @click="output('download')">下载 {{ format.toUpperCase() }}</ElButton>
            <ElButton v-if="format === 'pdf'" :disabled="Boolean(invalid) || busy" :loading="action === 'preview'"
                @click="output('preview')">预览 PDF</ElButton>
            <ElButton v-else-if="canSave" :disabled="Boolean(invalid) || busy" :loading="action === 'save'"
                @click="output('save')">另存到文件库</ElButton>
        </div>
        <PdfAssemblyPreviewDialog ref="pdfPreview" title="裁剪图片 PDF 预览" return-label="返回裁剪" />
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { imageCropError, renderImageCrop } from '@/utils/imageCropExport.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { comparisonReportPapers, pdfFromJpegPages } from '@/utils/comparisonReportPdf.js';
import PdfAssemblyPreviewDialog from './PdfAssemblyPreviewDialog.vue';

/** 按当前预览方向编辑选区与成品尺寸，原始图像和下载原件均保持不变。@author WangYunL 2026-12-19 */
const props = defineProps({
    source: { type: Object, required: true },
    name: { type: String, required: true },
    bounds: { type: Object, required: true },
    modelValue: { type: Object, required: true },
    rotation: { type: Number, required: true },
    flipHorizontal: Boolean,
    flipVertical: Boolean,
    canSave: Boolean
});
const emit = defineEmits(['update:modelValue', 'busy', 'copy']);
const presets = [[1, 1], [4, 3], [16, 9]];
const width = ref(props.modelValue.width);
const height = ref(props.modelValue.height);
const locked = ref(true);
const format = ref('png');
const quality = ref(92);
const pdfPreview = ref(null);
const paper = ref('A4');
const orientation = ref('auto');
const margin = ref(10);
const action = ref('');
const busy = computed(() => Boolean(action.value));
const error = ref('');
const lifetime = new AbortController();
const fields = computed(() => [
    { key: 'x', label: '左侧偏移', min: 0, max: props.bounds.width - 1 },
    { key: 'y', label: '顶部偏移', min: 0, max: props.bounds.height - 1 },
    { key: 'width', label: '选区宽度', min: 1, max: props.bounds.width - props.modelValue.x },
    { key: 'height', label: '选区高度', min: 1, max: props.bounds.height - props.modelValue.y }
]);
const options = computed(() => ({
    rotation: props.rotation, flipHorizontal: props.flipHorizontal, flipVertical: props.flipVertical,
    crop: { ...props.modelValue }, width: width.value, height: height.value,
    format: format.value === 'pdf' ? 'jpeg' : format.value, quality: quality.value
}));
const invalid = computed(() => imageCropError(props.source, options.value));

/**
 * 输入源像素坐标。移动左上角超出旧范围时，缩短选区以保留至少一个像素。
 * @param {object} field 输入项的键和界限。
 * @param {HTMLInputElement} input 提交后的数字输入框。
 * @returns {void} 更新合法选区，或提示并恢复上一个有效值。
 * @author WangYunL 2026-12-19
 */
function commitField(field, input) {
    const value = input.valueAsNumber;
    if (!Number.isInteger(value) || value < field.min || value > field.max) {
        input.value = String(props.modelValue[field.key]);
        error.value = field.label + '可填 ' + field.min + ' 至 ' + field.max + ' 的整数，已保留原值。';
        return;
    }
    const next = { ...props.modelValue, [field.key]: value };
    next.width = Math.min(next.width, props.bounds.width - next.x);
    next.height = Math.min(next.height, props.bounds.height - next.y);
    error.value = '';
    emit('update:modelValue', next);
}

/**
 * 在当前方向上生成居中的最大整数比例选区。无参数时选中整张图片。
 * @param {number} w 比例宽度。
 * @param {number} h 比例高度。
 * @returns {void} 将新选区同步到画布和坐标输入框。
 * @author WangYunL 2026-12-19
 */
function center(w, h) {
    const bounds = props.bounds;
    const unit = w ? Math.floor(Math.min(bounds.width / w, bounds.height / h)) : 1;
    const cw = w ? unit * w : bounds.width;
    const ch = h ? unit * h : bounds.height;
    emit('update:modelValue', {
        x: Math.floor((bounds.width - cw) / 2), y: Math.floor((bounds.height - ch) / 2), width: cw, height: ch
    });
}

/**
 * 恢复选区的实际像素大小。仅移动选区时保留已调整的输出尺寸。
 * @returns {void} 回填未缩放的选区宽高。
 * @author WangYunL 2026-12-19
 */
function resetSize() {
    width.value = props.modelValue.width;
    height.value = props.modelValue.height;
    error.value = '';
}

/**
 * 修改输出尺寸，锁定时以选区原始比例换算另一边，避免反复取整带来偏差。
 * @param {'width'|'height'} dimension 本次输入的边。
 * @param {number} value 目标像素，空值由校验拦截。
 * @returns {void} 更新目标宽高。
 * @author WangYunL 2026-12-19
 */
function resize(dimension, value) {
    const horizontal = dimension === 'width';
    const main = horizontal ? width : height;
    main.value = Number.isFinite(value) ? value : null;
    if (!locked.value || !Number.isInteger(value) || value < 1 || value > 8192) return;
    const ratio = props.modelValue.width / props.modelValue.height;
    if (horizontal) height.value = Math.max(1, Math.round(value / ratio));
    else width.value = Math.max(1, Math.round(value * ratio));
}

/**
 * 重新锁定比例时以当前输出宽度为准。
 * @returns {void} 修正高度或等待下一次输入。
 * @author WangYunL 2026-12-19
 */
function syncRatio() {
    if (locked.value) resize('width', width.value);
}

/**
 * 用已裁剪的 JPEG 生成单页成品，按图像尺寸时每英寸使用 96 像素。
 * @param {Blob} image 已应用旋转、翻转及选区的 JPEG。
 * @param {object} target 点选时确认的输出像素尺寸。
 * @returns {Blob} 仅包含选区图像的 PDF。
 * @author WangYunL 2026-12-20
 */
function makePdf(image, { width, height }) {
    if (paper.value === 'image') {
        return pdfFromJpegPages([{ image, width, height, pageWidth: width * 72 / 96, pageHeight: height * 72 / 96 }]);
    }
    const size = comparisonReportPapers[paper.value];
    const horizontal = orientation.value === 'auto' ? width > height : orientation.value === 'landscape';
    return pdfFromJpegPages([{ image, width, height, pageWidth: horizontal ? size.width : size.height,
        pageHeight: horizontal ? size.height : size.width, margin: margin.value * 72 / 25.4 }]);
}

/**
 * 根据已核对的尺寸生成静态图或单页 PDF，文件库另存需在后续窗口确认名称与目录。
 * @param {'download'|'save'|'preview'} kind 本次输出方式。
 * @returns {Promise<void>} 下载图片或交给文件库确认，关闭预览后丢弃未完成的结果。
 * @author WangYunL 2026-12-20
 */
async function output(kind) {
    if (busy.value || invalid.value || (kind === 'save' && !props.canSave)) return;
    action.value = kind;
    emit('busy', true);
    error.value = '';
    try {
        const target = options.value;
        const blob = await renderImageCrop(props.source, target, lifetime.signal);
        if (lifetime.signal.aborted) return;
        const suffix = '-裁剪.' + (format.value === 'jpeg' ? 'jpg' : format.value);
        const stem = props.name.replace(/\.[^.]+$/u, '').slice(0, 200 - suffix.length).replace(/[\ud800-\udbff]$/u, '');
        const filename = (stem || '图片') + suffix;
        if (format.value === 'pdf') {
            const pdf = makePdf(blob, target);
            if (kind === 'preview') pdfPreview.value.show(pdf, filename);
            else saveDownload(pdf, filename);
        } else if (kind === 'download') saveDownload(blob, filename);
        else if (props.canSave) emit('copy', new File([blob], filename, { type: blob.type }));
        else error.value = '当前图片已不可另存，请刷新文件库。';
    } catch (failure) {
        if (!lifetime.signal.aborted) error.value = failure.message || '无法生成图片副本，请缩小输出尺寸后重试。';
    } finally {
        action.value = '';
        if (!lifetime.signal.aborted) emit('busy', false);
    }
}

watch([() => props.modelValue.width, () => props.modelValue.height], resetSize);
watch(options, () => { error.value = ''; });
onBeforeUnmount(() => lifetime.abort());
</script>

<style scoped>
/* 数值和画布使用同一像素坐标，窄屏时由外层切换为上下布局。@author WangYunL 2026-12-19 */
.crop-panel { display: grid; grid-template-columns: minmax(0, 1fr); align-content: start; align-self: start; gap: 12px; border: 1px solid var(--office-line); padding: 14px; border-radius: 8px; }
.crop-panel__row, .crop-panel__actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px; }
.crop-panel__row label { display: flex; align-items: center; gap: 5px; }
.crop-panel__actions :deep(.el-button) { flex: 1; margin: 0; padding-inline: 8px; }
.crop-panel small { color: var(--office-muted); line-height: 1.5; }
.crop-panel__divider { padding-top: 12px; border-top: 1px solid var(--office-line); }
.crop-panel__choices, .crop-panel__grid { display: grid; gap: 8px; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.crop-panel__choices { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.crop-panel__grid label { display: grid; grid-template-columns: minmax(0, 1fr); gap: 4px; }
.crop-panel input { min-width: 0; accent-color: var(--office-accent); }
.crop-panel :is(input[type=number], select), .crop-panel__choices button { min-height: 30px; padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.crop-panel__reset { padding: 0; border: 0; background: transparent; color: var(--office-accent); }
.crop-panel__choices button:hover:not(:disabled) { border-color: var(--office-accent); color: var(--office-accent); }
.crop-panel button:disabled { opacity: .55; }
</style>
