<template>
    <section class="image-pixels" aria-label="像素差异" :aria-busy="busy">
        <div class="image-pixels__controls">
            <label>差异阈值
                <input v-model.number="threshold" type="range" min="0" max="64" :disabled="Boolean(error)" />
                <output>{{ threshold }}</output>
            </label>
            <button type="button" :disabled="!stats" :aria-pressed="actualSize" @click="actualSize = !actualSize">
                {{ actualSize ? '适合窗口' : '按像素查看' }}
            </button>
            <label><input v-model="showBounds" type="checkbox" :disabled="!stats?.bounds" />框出变化</label>
            <button type="button" :disabled="busy || !stats" @click="save">下载差异图</button>
        </div>
        <p v-if="error" role="alert">{{ error }}</p>
        <p v-if="busy" role="status">正在计算像素差异…</p>
        <div v-show="stats" class="image-pixels__viewport">
            <div class="image-pixels__stage" :style="stageStyle">
                <canvas ref="canvas" role="img" aria-label="原稿与新版的像素差异图" />
                <span v-if="showBounds && stats?.bounds" class="image-pixels__bounds" :style="boundsStyle" aria-hidden="true" />
            </div>
        </div>
        <div v-if="stats" class="image-pixels__information">
            <p aria-live="polite">{{ countLabel }}<span v-if="stats.extent">，其中尺寸范围变化 {{ format(stats.extent) }} 像素</span></p>
            <p v-if="stats.bounds">{{ dimensions.sampled ? '采样范围' : '差异范围' }} {{ stats.bounds.width }} × {{ stats.bounds.height }}
                像素，起点 ({{ stats.bounds.x }}, {{ stats.bounds.y }})</p>
            <p v-if="dimensions.sampled">大图按同比例采样为 {{ dimensions.width }} × {{ dimensions.height }}，统计基于采样像素。</p>
            <div class="image-pixels__legend">
                <span><i class="image-pixels__chip image-pixels__chip--diff" />颜色或透明度变化</span>
                <span v-if="stats.extent"><i class="image-pixels__chip image-pixels__chip--extent" />仅一侧有像素</span>
            </div>
        </div>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { wordImagePixelDimensions } from '@/utils/wordImagePixels.js';

/** 从已显示且已授权的图片读取像素，关闭本模式即释放后台任务。@author WangYunL */
const props = defineProps({ original: Object, revised: Object, filename: String });
const canvas = ref(null);
const threshold = defineModel('threshold', { type: Number, default: 12 });
const actualSize = ref(false);
const showBounds = ref(true);
const busy = ref(true);
const error = ref('');
const stats = shallowRef(null);
const format = value => value.toLocaleString('zh-CN');
let worker;
let pending;
let job = 0;

const dimensions = computed(() => wordImagePixelDimensions(
    { width: props.original.naturalWidth, height: props.original.naturalHeight },
    { width: props.revised.naturalWidth, height: props.revised.naturalHeight }
));
const stageStyle = computed(() => {
    const { width, height } = dimensions.value;
    const fitWidth = Math.max(1, Math.min(880, Math.max(width, 300), 465 * width / height));
    return { width: actualSize.value ? `${width}px` : `min(100%, ${fitWidth}px)` };
});
const boundsStyle = computed(() => {
    const { width, height, bounds } = stats.value;
    return { left: `${100 * bounds.x / width}%`, top: `${100 * bounds.y / height}%`,
        width: `${100 * bounds.width / width}%`, height: `${100 * bounds.height / height}%` };
});
const countLabel = computed(() => {
    const { changed, total } = stats.value;
    const ratio = changed / total * 100;
    const percent = changed && ratio < .01 ? '<0.01' : ratio.toFixed(2);
    return `变化 ${format(changed)} / ${format(total)} 像素（${percent}%）`;
});

function readImage(image, { width, height }) {
    const surface = document.createElement('canvas');
    surface.width = width;
    surface.height = height;
    try {
        const context = surface.getContext('2d', { willReadFrequently: true });
        context.imageSmoothingQuality = 'high';
        context.drawImage(image, 0, 0, width, height);
        const data = context.getImageData(0, 0, width, height).data;
        return { width, height, data };
    } finally {
        surface.width = 0;
        surface.height = 0;
    }
}

function fail() {
    stop();
    busy.value = false;
    stats.value = null;
    error.value = '暂时无法计算像素差异，可使用并排或叠加查看。';
}

function receive(event) {
    const data = event.data;
    if (!worker || data.job !== job) return;
    if (data.failed) return fail();
    try {
        const { pixels, ...result } = data.result;
        const output = canvas.value;
        output.width = result.width;
        output.height = result.height;
        output.getContext('2d').putImageData(new ImageData(pixels, result.width, result.height), 0, 0);
        stats.value = result;
        busy.value = false;
    } catch {
        fail();
    }
}

function dispatch() {
    if (!worker) return;
    const current = ++job;
    busy.value = true;
    error.value = '';
    clearTimeout(pending);
    pending = setTimeout(() => worker?.postMessage({ job: current, threshold: threshold.value }), 90);
}

function save() {
    if (busy.value || !stats.value || !canvas.value) return;
    const current = job;
    const filename = comparisonExportName(props.filename, '-图片差异.png');
    canvas.value.toBlob(blob => {
        if (blob && worker && current === job) downloadComparisonBlob(blob, filename);
    }, 'image/png');
}

onMounted(() => {
    try {
        const { original, revised } = dimensions.value;
        const images = { original: readImage(props.original, original), revised: readImage(props.revised, revised) };
        worker = new Worker(new URL('../../utils/wordImagePixels.worker.js', import.meta.url), { type: 'module' });
        worker.onmessage = receive;
        worker.onerror = fail;
        worker.postMessage({ job: ++job, images, threshold: threshold.value }, [images.original.data.buffer, images.revised.data.buffer]);
    } catch {
        fail();
    }
});
function stop() {
    clearTimeout(pending);
    worker?.terminate();
    worker = null;
}
watch(threshold, dispatch);
onBeforeUnmount(stop);
</script>

<style scoped>
/* 像素图与边框采用同一坐标，原像素模式可滚动查看。@author WangYunL */
.image-pixels { display: grid; min-width: 0; gap: 8px; }
.image-pixels p { margin: 0; }
.image-pixels__controls, .image-pixels__controls label, .image-pixels__legend { display: flex; gap: 6px 12px; align-items: center; flex-wrap: wrap; }
.image-pixels__controls input[type='range'] { width: min(180px, 38vw); }
.image-pixels__controls button { padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.image-pixels__controls button:disabled { opacity: .55; }
.image-pixels__viewport { max-height: 54dvh; overflow: auto; border: 1px solid var(--office-line); background: var(--office-table-head); }
.image-pixels__stage { position: relative; margin-inline: auto; }
.image-pixels__stage canvas { display: block; width: 100%; }
.image-pixels__bounds { position: absolute; min-width: 1px; min-height: 1px; outline: 2px solid #3746a4; pointer-events: none; }
.image-pixels__information { display: grid; gap: 4px; color: var(--office-muted); }
.image-pixels__chip { display: inline-block; width: 9px; height: 9px; margin-inline-end: 4px; border-radius: 2px; }
.image-pixels__chip--diff { background: #d2204c; }
.image-pixels__chip--extent { background: #f19728; }
</style>
