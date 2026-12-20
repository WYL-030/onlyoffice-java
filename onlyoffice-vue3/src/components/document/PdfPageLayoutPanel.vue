<template>
    <aside class="pdf-page-layout" aria-label="PDF 页面版式">
        <div class="pdf-page-layout__bar">
            <strong>页面版式</strong>
            <button v-if="progress !== null" type="button" @click="stop">停止读取</button>
            <button v-else-if="!report" type="button" @click="read">重新读取</button>
        </div>
        <p v-if="progress !== null" role="status">已读取 {{ progress }} / {{ documentPdf.numPages }} 页</p>
        <p v-else-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p v-if="report.unreadable.length" role="status">有 {{ report.unreadable.length }} 页的尺寸无法读取。</p>
            <p v-if="report.pages.length" role="status">已检查 {{ report.pages.length }} 页 · {{ formats.length }} 种纸型 · {{ orientations.length }} 种方向</p>
            <div v-if="report.pages.length" class="pdf-page-layout__bar">
                <select v-model="format" aria-label="筛选纸型">
                    <option value="">全部纸型</option>
                    <option v-for="[name, count] in formats" :key="name" :value="name">{{ name }}（{{ count }}）</option>
                </select>
                <select v-model="orientation" aria-label="筛选方向">
                    <option value="">全部方向</option>
                    <option v-for="[name, count] in orientations" :key="name" :value="name">{{ pageOrientations[name] }}（{{ count }}）</option>
                </select>
                <button type="button" :disabled="!filtered.length" @click="downloadPdfPageLayout(filtered, pageLabels, fileName)">导出 CSV</button>
                <button v-if="canExtract" type="button" :disabled="!filtered.length" @click="extractPages">提取当前版式页</button>
            </div>
            <p role="status">匹配 {{ filtered.length }} 页</p>
            <ol v-if="visible.length" :key="group + ':' + format + ':' + orientation">
                <li v-for="entry in visible" :key="entry.number">
                    <button type="button" :aria-current="entry.number === page ? 'page' : undefined" @click="emit('page', entry.number)">
                        <strong>第 {{ entry.number }} 页</strong>
                        <span v-if="pageLabels[entry.number - 1]">标签 {{ pageLabels[entry.number - 1] }}</span>
                        <span>{{ entry.format }} · {{ pageOrientations[entry.orientation] }}</span>
                        <small>{{ entry.width.toFixed(1) }} × {{ entry.height.toFixed(1) }} mm · 旋转 {{ entry.rotation }}°</small>
                    </button>
                </li>
            </ol>
            <div v-if="groupCount > 1" class="pdf-page-layout__bar" aria-label="版式清单分页" role="group">
                <button type="button" :disabled="group <= 1" @click="group--">上一组</button>
                <span>{{ group }} / {{ groupCount }}</span>
                <button type="button" :disabled="group >= groupCount" @click="group++">下一组</button>
            </div>
        </template>
    </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { downloadPdfPageLayout, pageOrientations, scanPdfPageLayout } from '@/utils/pdfPageLayout.js';

/** 页面定位沿用物理页号，清单展示和导出可带原页码标签。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    fileName: { type: String, required: true },
    page: { type: Number, required: true },
    canExtract: Boolean,
    pageLabels: { type: Array, default: () => [] }
});
const emit = defineEmits(['page', 'extract']);
const report = shallowRef(null);
const progress = ref(null);
const notice = ref('');
const format = ref('');
const orientation = ref('');
const group = ref(1);
const groupSize = 24;
let controller;

function counts(field) {
    const totals = new Map();
    for (const entry of report.value?.pages || []) {
        totals.set(entry[field], (totals.get(entry[field]) || 0) + 1);
    }
    return [...totals];
}

const formats = computed(() => counts('format'));
const orientations = computed(() => counts('orientation'));
const filtered = computed(() => (report.value?.pages || []).filter(entry =>
    (!format.value || entry.format === format.value) && (!orientation.value || entry.orientation === orientation.value)));
const groupCount = computed(() => Math.ceil(filtered.value.length / groupSize));
const visible = computed(() => filtered.value.slice((group.value - 1) * groupSize, group.value * groupSize));

/** 输出完整筛选页集合，按源页序保留所有匹配页。@author WangYunL */
function extractPages() {
    if (!props.canExtract || !filtered.value.length) return;
    emit('extract', {
        layout: [format.value || '全部纸型', pageOrientations[orientation.value] || '全部方向'].join(' · '),
        pages: filtered.value.map(entry => entry.number),
        unreadable: report.value.unreadable.length
    });
}

function stop() {
    controller?.abort();
    notice.value = '已停止读取页面版式。';
    progress.value = null;
}

async function read() {
    controller?.abort();
    const current = new AbortController();
    controller = current;
    report.value = null;
    notice.value = '';
    progress.value = 0;
    format.value = '';
    orientation.value = '';
    try {
        const result = await scanPdfPageLayout(props.documentPdf, current.signal, done => { progress.value = done; });
        if (!current.signal.aborted) report.value = result;
    } catch {
        if (!current.signal.aborted) notice.value = '无法读取页面版式，请重试。';
    } finally {
        if (controller === current) progress.value = null;
    }
}

watch(() => props.documentPdf, read, { immediate: true });
watch([format, orientation, report], () => { group.value = 1; });
onBeforeUnmount(() => controller?.abort());
</script>

<style scoped>
/* 页面清单独立滚动，窄屏时放在阅读画布上方。@author WangYunL */
.pdf-page-layout { min-width: 0; max-height: min(56dvh, 780px); overflow: auto; padding: 9px; border-inline-end: 1px solid var(--office-line); }
.pdf-page-layout p, .pdf-page-layout small { color: var(--office-muted); font-size: 13px; }
.pdf-page-layout__bar { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.pdf-page-layout__bar > strong { margin-inline-end: auto; }
.pdf-page-layout select { max-width: 100%; }
.pdf-page-layout ol { display: grid; gap: 4px; margin: 0 0 8px; padding: 0; list-style: none; }
.pdf-page-layout li button { display: grid; gap: 2px; width: 100%; text-align: start; overflow-wrap: anywhere; }
.pdf-page-layout li button[aria-current] { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
@media (max-width: 640px) {
    .pdf-page-layout { max-height: 35dvh; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
