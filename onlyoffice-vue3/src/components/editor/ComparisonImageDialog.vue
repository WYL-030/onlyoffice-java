<template>
    <ElDialog v-model="visible" title="图片对照" class="document-dialog image-compare" width="min(980px, calc(100% - 28px))"
        append-to-body destroy-on-close @closed="releaseWhenClosed">
        <div v-if="item" class="image-compare__body">
            <div class="image-compare__toolbar">
                <strong aria-live="polite">#{{ entries[index].ordinal }} · {{ item.label }}</strong>
                <label>对照方式
                    <select v-model="mode" aria-label="图片对照方式">
                        <option value="side">并排</option>
                        <option value="wipe" :disabled="!bothReady">滑动对照</option>
                        <option value="blend" :disabled="!bothReady">透明叠加</option>
                        <option value="pixels" :disabled="!bothReady">像素差异</option>
                    </select>
                </label>
            </div>
            <div v-if="entries.length > 1" class="image-compare__toolbar" role="group" aria-label="切换图片差异">
                <ElButton :disabled="index <= 0" @click="move(-1)">上一张</ElButton>
                <span role="status">第 {{ index + 1 }} / {{ entries.length }} 组</span>
                <ElButton :disabled="index >= entries.length - 1" @click="move(1)">下一张</ElButton>
            </div>
            <div class="image-compare__pair">
                <figure v-for="side in sides" :key="side.key" class="image-compare__figure">
                    <figcaption>
                        <strong>{{ side.label }}</strong>
                        <span>{{ side.name }}</span>
                        <small v-if="images[side.key].width">{{ images[side.key].width }} × {{ images[side.key].height }} 像素</small>
                        <small v-if="item[side.key + 'ImageKind'] === 'fallback'">兼容位图 · 矢量变化请在 Word 中查看</small>
                        <ElButton v-if="images[side.key].blob" link :aria-label="'下载' + side.label + '图片'"
                            @click="downloadSide(side)">下载图片</ElButton>
                    </figcaption>
                    <div v-show="effectiveMode === 'side'" class="image-compare__photo">
                        <img v-if="images[side.key].url" :key="images[side.key].url" :src="images[side.key].url" :alt="`${side.label}图片`"
                            :style="sideStyle(side.key)" @load="readSize(side.key, $event)" @error="showDecodeError(side.key, $event)" />
                        <p v-else-if="images[side.key].error" role="status">{{ images[side.key].error }}</p>
                        <p v-else-if="images[side.key].loading" role="status">正在读取图片…</p>
                        <p v-else>{{ emptyText(side.key) }}</p>
                    </div>
                </figure>
            </div>
            <ComparisonImagePixels v-if="effectiveMode === 'pixels'" v-model:threshold="pixelThreshold"
                :original="images.original.element" :revised="images.revised.element"
                :filename="comparison.revisedName" />
            <div v-else-if="effectiveMode !== 'side'" class="image-compare__overlap">
                <div class="image-compare__canvas" :style="canvasStyle" role="img" :aria-label="mode === 'wipe' ? '左右滑动图片对照' : '透明叠加原稿和新版图片'">
                    <div v-for="side in sides" :key="side.key" class="image-compare__layer" :style="layerStyle(side.key)">
                        <img :src="images[side.key].url" alt="" :style="photoStyle(side.key)">
                    </div>
                    <span v-if="mode === 'wipe'" class="image-compare__divider" :style="{ left: `${slider}%` }" aria-hidden="true"></span>
                </div>
                <label class="image-compare__slider">
                    <span>{{ mode === 'wipe' ? '分界位置' : '新版透明叠加强度' }}</span>
                    <input v-model.number="slider" type="range" min="0" max="100" :aria-label="mode === 'wipe' ? '分界位置' : '新版透明叠加强度'">
                    <output>{{ slider }}%</output>
                </label>
            </div>
            <p v-if="packageError" class="document-dialog__error" role="alert">{{ packageError }}</p>
        </div>
        <template #footer>
            <ElButton v-if="images.original.blob && images.revised.blob" :loading="packing" @click="downloadPair">下载两侧图片 ZIP</ElButton>
            <ElButton v-if="item" :disabled="!locateReady" @click="locate">在 Word 中定位</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { packStoredZip } from '@/utils/storedZip.js';
import ComparisonImagePixels from './ComparisonImagePixels.vue';

/** 只在打开差异时取出两侧图片，并在比较切换或关闭时释放图片对象地址。@author WangYunL */
const props = defineProps({
    snapshotRequest: { type: Object, required: true },
    comparison: { type: Object, required: true },
    locateReady: Boolean
});
const emit = defineEmits(['locate']);
const visible = ref(false);
const entries = shallowRef([]);
const index = ref(-1);
const item = computed(() => entries.value[index.value]?.change);
const mode = ref('side');
const slider = ref(50);
const pixelThreshold = ref(12);
const newImageState = () => ({ url: '', blob: null, error: '', width: 0, height: 0, element: null, loading: false });
const images = reactive({ original: newImageState(), revised: newImageState() });
const packing = ref(false);
const packageError = ref('');
const extensions = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/gif': 'gif', 'image/bmp': 'bmp', 'image/webp': 'webp' };
const sides = computed(() => [
    { key: 'original', label: '原稿', name: props.comparison.originalName },
    { key: 'revised', label: '新版', name: props.comparison.revisedName }
]);
const bothReady = computed(() => Boolean(images.original.width && images.revised.width));
const effectiveMode = computed(() => bothReady.value ? mode.value : 'side');
const maxWidth = computed(() => Math.max(images.original.width, images.revised.width, 1));
const maxHeight = computed(() => Math.max(images.original.height, images.revised.height, 1));
const canvasStyle = computed(() => {
    const width = Math.max(1, Math.min(880, Math.max(maxWidth.value, 300), 465 * maxWidth.value / maxHeight.value));
    return { width: `min(100%, ${width}px)`, aspectRatio: `${maxWidth.value} / ${maxHeight.value}` };
});
let transfer;

function emptyText(side) {
    if (item.value?.[side + 'ImageKind'] === 'external') return '该侧引用外链图片，请在 Word 中查看。';
    return '该侧没有图片。';
}

function release() {
    transfer?.abort();
    transfer = null;
    packing.value = false;
    packageError.value = '';
    for (const key of Object.keys(images)) {
        if (images[key].url) URL.revokeObjectURL(images[key].url);
        images[key] = newImageState();
    }
}

function releaseWhenClosed() {
    if (!visible.value) release();
}

/** 两边都按左上角与同一像素比例显示，滑动分界使用统一的画布。@author WangYunL */
function photoStyle(key) {
    return { width: `${images[key].width / maxWidth.value * 100}%`, height: `${images[key].height / maxHeight.value * 100}%` };
}

function sideStyle(key) {
    const width = images[key].width;
    return width > 0 && width < 180 ? { width: `${Math.min(180, width * 3)}px` } : {};
}

function layerStyle(key) {
    const original = key === 'original';
    if (mode.value === 'blend') return { opacity: original ? (100 - slider.value) / 100 : slider.value / 100 };
    return { clipPath: original ? `inset(0 ${100 - slider.value}% 0 0)` : `inset(0 0 0 ${slider.value}%)` };
}

function readSize(side, event) {
    const element = event.target;
    if (images[side].url !== element.currentSrc) return;
    // 像素对照复用现有已解码图片，不再次请求源文件。@author WangYunL
    images[side].element = element;
    images[side].width = element.naturalWidth;
    images[side].height = element.naturalHeight;
}

function showDecodeError(side, event) {
    const image = images[side];
    if (image.url !== event.target.src) return;
    if (image.url) URL.revokeObjectURL(image.url);
    images[side] = { ...newImageState(), error: '浏览器无法显示这张图片，可返回 Word 查看。' };
}

async function load(side, change, snapshot, signal) {
    const kind = change[side + 'ImageKind'];
    if (kind !== 'embedded' && kind !== 'fallback') return;
    const image = images[side];
    image.loading = true;
    try {
        const blob = await request('onlyoffice/compare/image', {
            method: 'POST', json: { ...snapshot, side, changeId: change.id }, binary: true, signal
        });
        if (!signal.aborted) {
            image.blob = blob;
            image.url = URL.createObjectURL(blob);
        }
    } catch (failure) {
        if (!signal.aborted) image.error = message(failure, '暂时无法读取图片。');
    } finally {
        if (!signal.aborted) image.loading = false;
    }
}

function show(changeId, sequence) {
    const first = sequence.findIndex(entry => entry.change.id === changeId);
    if (first < 0) return;
    entries.value = sequence;
    mode.value = 'side';
    slider.value = 50;
    pixelThreshold.value = 12;
    visible.value = true;
    showEntry(first);
}

/** 切换时先取消旧取件并释放对象 URL，保留本窗口的对照设置。@author WangYunL */
function showEntry(target) {
    release();
    index.value = target;
    const current = new AbortController();
    transfer = current;
    for (const side of sides.value) void load(side.key, item.value, props.snapshotRequest, current.signal);
}

function move(offset) {
    const target = index.value + offset;
    if (entries.value[target]) showEntry(target);
}

/** 图片下载复用对照接口返回的原字节，兼容位图在文件名中明确标记。@author WangYunL */
function imageFile(side) {
    const blob = images[side.key].blob;
    if (!blob) return null;
    const extension = extensions[blob.type];
    if (!extension) return null;
    const kind = item.value[side.key + 'ImageKind'] === 'fallback' ? '兼容位图' : '图片';
    const suffix = '-差异' + entries.value[index.value].ordinal + '-' + side.label + kind + '.' + extension;
    return { blob, name: comparisonExportName(side.name, suffix) };
}

function downloadSide(side) {
    const file = imageFile(side);
    if (file) downloadComparisonBlob(file.blob, file.name);
}

async function downloadPair() {
    const current = transfer;
    const files = sides.value.map(imageFile);
    if (!current || packing.value || files.some(file => !file)) return;
    const name = comparisonExportName(props.comparison.revisedName, '-差异' + entries.value[index.value].ordinal + '-两侧图片.zip');
    packing.value = true;
    packageError.value = '';
    try {
        const blob = await packStoredZip(files, current.signal);
        if (!current.signal.aborted && visible.value) downloadComparisonBlob(blob, name);
    } catch (failure) {
        if (!current.signal.aborted) packageError.value = message(failure, '暂时无法打包两侧图片。');
    } finally {
        if (current === transfer) packing.value = false;
    }
}

function locate() {
    visible.value = false;
    emit('locate', item.value);
}

onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 图片看原始比例，小图适当放大；移动端保留两侧标题并就地换行。@author WangYunL */
.image-compare__body { display: grid; gap: 10px; }
.image-compare__toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
.image-compare__toolbar label, .image-compare__slider { display: flex; align-items: center; gap: 8px; }
.image-compare__toolbar select { min-height: 28px; background: var(--office-surface); color: var(--office-ink); border: 1px solid var(--office-line); border-radius: 5px; }
.image-compare__pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.image-compare__figure { margin: 0; border: 1px solid var(--office-line); border-radius: 8px; min-width: 0; overflow: hidden; }
.image-compare__figure figcaption { display: grid; gap: 3px; padding: 8px 10px; overflow-wrap: anywhere; }
.image-compare__figure figcaption :deep(.el-button) { justify-self: start; }
.image-compare__figure small { color: var(--office-muted); }
.image-compare__photo { display: grid; place-items: center; border-top: 1px solid var(--office-line); min-height: 170px; max-height: 55vh; overflow: auto; background: var(--office-table-head); }
.image-compare__photo p { margin: 0; padding: 10px 14px; color: var(--office-muted); }
.image-compare__photo img { display: block; width: auto; max-width: 100%; max-height: 55vh; object-fit: contain; }
.image-compare__overlap { display: grid; gap: 9px; justify-items: center; min-width: 0; }
.image-compare__canvas { position: relative; overflow: hidden; border: 1px solid var(--office-line); background: var(--office-table-head); }
.image-compare__layer { position: absolute; inset: 0; }
.image-compare__layer img { display: block; }
.image-compare__divider { position: absolute; inset-block: 0; width: 2px; background: var(--office-accent); pointer-events: none; }
.image-compare__slider { width: min(100%, 500px); }
.image-compare__slider span, .image-compare__slider output { flex-shrink: 0; }
.image-compare__slider input { flex: 1; min-width: 0; }
@media (max-width: 540px) { .image-compare__pair { gap: 6px; } .image-compare__photo { min-height: 105px; } }
</style>
