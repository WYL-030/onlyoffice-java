<template>
    <ElDialog v-model="visible" title="Excel 打印页预览" class="document-dialog" width="min(1460px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="stop">
        <div class="workbook-print__toolbar">
            <label>原表工作表
                <select v-model="originalSheet" aria-label="原表打印工作表" @change="selectionChanged">
                    <option value="">跳过原表</option>
                    <option v-for="name in originalSheets" :key="name" :value="name">{{ name }}</option>
                </select>
            </label>
            <label>新版工作表
                <select v-model="revisedSheet" aria-label="新版打印工作表" @change="selectionChanged">
                    <option value="">跳过新版</option>
                    <option v-for="name in revisedSheets" :key="name" :value="name">{{ name }}</option>
                </select>
            </label>
            <ElButton type="primary" :disabled="(!originalSheet && !revisedSheet) || stale" :loading="loading" @click="prepare">
                生成打印页
            </ElButton>
            <div v-if="navigationCount" class="workbook-print__paging" aria-label="打印页导航">
                <ElButton :disabled="position <= 1" @click="move(-1)">{{ ready ? '上一组' : '上一页' }}</ElButton>
                <label v-if="ready">对照组
                    <select class="workbook-print__groups" aria-label="打印差异组"
                        :value="selectedGroup?.pair.id" @change="chooseFromList">
                        <option v-for="group in visibleGroups" :key="group.pair.id" :value="group.pair.id">
                            {{ groupOption(group) }}
                        </option>
                    </select>
                </label>
                <label v-else>页码
                    <input aria-label="打印页码" type="number" min="1" :max="pageCount" :value="page" @change="jump" />
                </label>
                <span v-if="!ready || onlyChanges">共 {{ navigationCount }} {{ ready ? '组' : '页' }}</span>
                <ElButton :disabled="position >= navigationCount" @click="move(1)">{{ ready ? '下一组' : '下一页' }}</ElButton>
                <label>缩放
                    <select v-model.number="zoom" aria-label="打印页缩放">
                        <option :value="100">适合宽度</option>
                        <option :value="125">125%</option>
                        <option :value="150">150%</option>
                        <option :value="200">200%</option>
                    </select>
                </label>
            </div>
        </div>
        <div v-if="canCompare" class="workbook-print__toolbar workbook-print__comparison">
            <label>查看方式
                <select v-model="mode" aria-label="打印页查看方式">
                    <option value="pages">按页号预览</option>
                    <option value="content">按内容比较</option>
                </select>
            </label>
            <template v-if="ready">
                <label><input v-model="onlyChanges" type="checkbox" />仅显示差异</label>
                <label><input v-model="highlight" type="checkbox" />显示高亮</label>
                <ElButton :disabled="!visibleGroups.length" @click="exportPages">导出页差清单 CSV</ElButton>
                <ElButton @click="reportExport.show()">导出对照 PDF</ElButton>
                <span class="workbook-print__muted" aria-live="polite">共 {{ groups.length }} 组 · {{ changeCount }} 组有变化</span>
            </template>
        </div>
        <p v-if="analyzing" class="workbook-print__message" role="status">正在分析打印页 {{ analyzedPages }} / {{ totalPages }}…</p>
        <p v-if="mode === 'content' && analysisFailure" class="workbook-print__message" role="alert">{{ analysisFailure }}</p>
        <p v-if="loading" class="workbook-print__message" role="status">正在按工作表保存的设置生成打印页…</p>
        <div v-else-if="failure" class="document-dialog__error" role="alert">
            <p>{{ failure }}</p>
            <ElButton v-if="stale" @click="recompare">重新比较</ElButton>
        </div>
        <div v-if="ready && !visibleGroups.length" class="workbook-print__message" role="status">
            两侧打印页未见差异。
        </div>
        <div v-if="ready && selectedGroup" class="workbook-print__status" role="status">
            <strong>{{ pdfComparisonLabels[selectedGroup.pair.state] }}</strong>
            <span v-if="selectedGroup.pair.sizeChanged">纸张尺寸变化</span>
            <span v-if="selectedGroup.pair.textChanged">文字层变化</span>
            <span v-if="highlight && selectedGroup.pair.state === 'changed'" class="workbook-print__legend">
                <span>原表红色</span><span>新版绿色</span>
            </span>
        </div>
        <div v-if="documents && activePages" class="workbook-print__viewport" aria-label="左右打印页面">
            <div class="workbook-print__pair" :style="{ '--print-zoom': zoom / 100 }">
                <section v-for="side in sides" :key="side.key" :aria-label="side.label">
                    <header class="workbook-print__heading">
                        <div>
                            <strong>{{ side.label }}</strong>
                            <span v-if="side.sheet">{{ side.sheet }}</span>
                        </div>
                        <small v-if="side.loaded">
                            {{ side.number ? '第 ' + side.number + ' / ' : '共 ' }}{{ side.loaded.pdf.numPages }} 页
                        </small>
                        <ElButton v-if="side.loaded" link type="primary" :aria-label="'下载' + side.label + '打印 PDF'"
                            @click="download(side)">下载 PDF</ElButton>
                    </header>
                    <p v-if="!side.number" class="workbook-print__message">
                        {{ missingLabel(side) }}
                    </p>
                    <div :ref="element => setPaper(side.key, element)" class="workbook-print__paper"
                        :aria-label="side.number ? side.label + '第 ' + side.number + ' 页' : undefined"></div>
                </section>
            </div>
        </div>
        <p v-if="drawing" class="workbook-print__message" role="status">正在绘制打印页面…</p>
        <p v-if="renderFailure" class="document-dialog__error" role="alert">{{ renderFailure }}</p>
        <PdfComparisonExportDialog v-if="ready" ref="reportExport" :comparison="reportComparison"
            :pairs="reportPairs" :selected="selectedGroup?.pair.id" :display-highlight="highlight"
            :render-pair="renderForReport" />
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import PdfComparisonExportDialog from './PdfComparisonExportDialog.vue';
import { useWorkbookPrintPageComparison } from '@/hooks/useWorkbookPrintPageComparison.js';
import { message, request } from '@/api/http.js';
import { workbookComparisonSources } from '@/utils/workbookComparisonSources.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { pdfCompareMaxBytes, releaseComparisonPair, renderComparisonPair } from '@/utils/pdfComparisonRenderer.js';
import { pdfComparisonCsv, pdfComparisonLabels } from '@/utils/pdfComparisonReport.js';
import { loadPdfApi, openPdfDocument } from '@/utils/pdfPreviewViewer.js';

/** 两侧使用同一次有版本校验的打印响应，关闭或换表时释放画布与 PDF Worker。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true }, revision: String, records: Object, sheetPairs: Array, selectedSheetsOnly: Boolean,
    sheets: { type: Array, default: () => [] }, preferred: Object });
const emit = defineEmits(['recompare']);

const visible = ref(false);
const originalSheet = ref('');
const revisedSheet = ref('');
const page = ref(1);
const zoom = ref(100);
const loading = ref(false);
const drawing = ref(false);
const failure = ref('');
const renderFailure = ref('');
const reportExport = ref(null);
const stale = ref(false);
const documents = shallowRef(null);
const { mode, groups, canCompare, ready, onlyChanges, highlight, analyzing, analyzedPages, totalPages, analysisFailure,
    changeCount, visibleGroups, groupIndex, selectedGroup, chooseGroup, resetComparison } = useWorkbookPrintPageComparison(documents);
const paper = {};
const tasks = new Set();
let preparation;
let rendering;
let canvases;

const originalSheets = computed(() => props.sheets.map(sheet => sheet.originalName).filter(Boolean));
const revisedSheets = computed(() => props.sheets.map(sheet => sheet.revisedName).filter(Boolean));
const activePages = computed(() => {
    if (!documents.value) return null;
    if (ready.value) return selectedGroup.value?.pair || null;
    return { left: page.value <= (documents.value.left?.pdf.numPages || 0) ? page.value : null,
        right: page.value <= (documents.value.right?.pdf.numPages || 0) ? page.value : null };
});
const sides = computed(() => [
    { key: 'left', label: '原表', sheet: originalSheet.value, loaded: documents.value?.left,
        fileName: props.comparison.originalName, number: activePages.value?.left },
    { key: 'right', label: '新版', sheet: revisedSheet.value, loaded: documents.value?.right,
        fileName: props.comparison.revisedName, number: activePages.value?.right }
]);
const pageCount = computed(() => Math.max(documents.value?.left?.pdf.numPages || 0, documents.value?.right?.pdf.numPages || 0));
const navigationCount = computed(() => ready.value ? visibleGroups.value.length : pageCount.value);
const position = computed(() => ready.value ? groupIndex.value : page.value);
const reportPairs = computed(() => groups.value?.map(group => group.pair) || []);
const reportComparison = computed(() => ({
    workbookPrint: true,
    original: { name: props.comparison.originalName, sheet: originalSheet.value },
    revised: { name: props.comparison.revisedName, sheet: revisedSheet.value }
}));

function setPaper(side, element) {
    paper[side] = element;
}

function clearPaper() {
    rendering?.abort();
    rendering = null;
    drawing.value = false;
    renderFailure.value = '';
    paper.left?.replaceChildren();
    paper.right?.replaceChildren();
    releaseComparisonPair(canvases);
    canvases = null;
}

function clearDocuments() {
    reportExport.value?.dismiss();
    resetComparison();
    clearPaper();
    documents.value = null;
    for (const task of tasks) void task.destroy().catch(() => {});
    tasks.clear();
}

function stop() {
    preparation?.abort();
    preparation = null;
    loading.value = false;
    clearDocuments();
}

function selectionChanged() {
    stop();
    failure.value = '';
}

function show() {
    const preferred = props.preferred;
    originalSheet.value = preferred?.originalName ?? (preferred ? '' : originalSheets.value[0] || '');
    revisedSheet.value = preferred?.revisedName ?? (preferred ? '' : revisedSheets.value[0] || '');
    stale.value = false;
    failure.value = '';
    zoom.value = 100;
    visible.value = true;
    if (originalSheet.value || revisedSheet.value) void prepare();
}
defineExpose({ show });

async function loadPart(form, side, expected, api, signal) {
    if (!expected) return null;
    const file = form.get(side);
    if (!(file instanceof Blob) || !file.size || file.size > pdfCompareMaxBytes) {
        throw new Error('未取得有效的打印 PDF。');
    }
    const data = new Uint8Array(await file.arrayBuffer());
    signal.throwIfAborted();
    const task = openPdfDocument(api, { data });
    tasks.add(task);
    const pdf = await task.promise;
    signal.throwIfAborted();
    return { pdf, file };
}

async function prepare() {
    stop();
    const current = new AbortController();
    preparation = current;
    const { signal } = current;
    failure.value = '';
    loading.value = true;
    try {
        const sheets = { originalSheet: originalSheet.value, revisedSheet: revisedSheet.value };
        const json = { ...workbookComparisonSources(props.comparison),
            revision: props.revision, ...sheets };
        if (props.records) json.records = props.records;
        if (props.sheetPairs?.length) json.sheetPairs = props.sheetPairs;
        if (props.selectedSheetsOnly) json.selectedSheetsOnly = true;
        const [api, { blob, headers }] = await Promise.all([
            loadPdfApi(),
            request('documents/compare-workbooks/print-preview', { method: 'POST', json, binary: true, includeHeaders: true, signal })
        ]);
        signal.throwIfAborted();
        const form = await new Response(blob, { headers: { 'Content-Type': headers.get('Content-Type') } }).formData();
        const [left, right] = await Promise.all([
            loadPart(form, 'original', sheets.originalSheet, api, signal),
            loadPart(form, 'revised', sheets.revisedSheet, api, signal)
        ]);
        signal.throwIfAborted();
        page.value = 1;
        documents.value = { left, right };
    } catch (error) {
        if (!signal.aborted) {
            current.abort();
            clearDocuments();
            stale.value = error?.status === 409;
            failure.value = message(error, '暂时无法生成打印页。');
        }
    } finally {
        if (preparation === current) loading.value = false;
    }
}

async function draw() {
    clearPaper();
    const loaded = documents.value;
    const target = activePages.value;
    if (!loaded || !target) return;
    const current = new AbortController();
    rendering = current;
    drawing.value = true;
    try {
        const pair = await renderComparisonPair({ left: loaded.left?.pdf, right: loaded.right?.pdf },
            target, current.signal, ready.value && highlight.value);
        if (current.signal.aborted) {
            releaseComparisonPair(pair);
            return;
        }
        canvases = pair;
        const width = Math.max(pair.left?.width || 0, pair.right?.width || 0);
        for (const side of ['left', 'right']) {
            if (pair[side]) {
                const sheet = document.createElement('div');
                sheet.className = 'workbook-print__sheet';
                sheet.style.width = `${100 * pair[side].width / width}%`;
                sheet.append(pair[side]);
                if (pair[side + 'Mask']) sheet.append(pair[side + 'Mask']);
                paper[side]?.replaceChildren(sheet);
            }
        }
    } catch (error) {
        if (!current.signal.aborted) renderFailure.value = message(error, '这一页暂时无法绘制。');
    } finally {
        if (rendering === current) drawing.value = false;
    }
}

function jump(event) {
    const value = Number(event.target.value);
    if (Number.isInteger(value) && value >= 1 && value <= pageCount.value) page.value = value;
    event.target.value = page.value;
}

function move(offset) {
    const target = position.value + offset;
    if (ready.value) chooseGroup(target);
    else page.value = target;
}

function groupOption({ pair, number }) {
    return `第 ${number} 组 · 原表 ${pair.left || '无'} / 新版 ${pair.right || '无'} · ${pdfComparisonLabels[pair.state]}`;
}

function chooseFromList(event) {
    chooseGroup(visibleGroups.value.findIndex(group => group.pair.id === event.target.value) + 1);
}

function missingLabel(side) {
    if (ready.value) return '该侧没有对应页。';
    return side.loaded ? '该侧没有这一页。' : '该侧未选工作表。';
}

function exportPages() {
    const csv = pdfComparisonCsv(visibleGroups.value, reportComparison.value);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(props.comparison.originalName, '-打印页差异.csv'));
}

/** 报告使用当前分析过的打印 PDF，渲染时保留实际页码及共用比例。@author WangYunL */
function renderForReport(pair, signal, highlightChanges) {
    const snapshot = documents.value;
    return renderComparisonPair({ left: snapshot.left.pdf, right: snapshot.right.pdf }, pair, signal, highlightChanges);
}

function download(side) {
    downloadComparisonBlob(side.loaded.file, comparisonExportName(side.fileName, `-${side.sheet}-打印.pdf`));
}

function recompare() {
    visible.value = false;
    emit('recompare');
}

watch([activePages, highlight], async () => {
    await nextTick();
    if (visible.value && documents.value) void draw();
}, { flush: 'post' });
onBeforeUnmount(stop);
</script>

<style scoped>
.workbook-print__toolbar, .workbook-print__paging { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.workbook-print__toolbar { margin-bottom: 14px; }
.workbook-print__toolbar label { display: inline-flex; align-items: center; gap: 7px; max-width: 100%; }
.workbook-print__toolbar :is(select, input) {
    min-height: 32px; border: 1px solid var(--el-border-color); border-radius: 6px; color: var(--el-text-color-regular);
    background: var(--el-fill-color-blank); padding: 4px 8px; font: inherit;
}
.workbook-print__toolbar select { min-width: 96px; max-width: min(230px, 58vw); }
.workbook-print__paging .workbook-print__groups { max-width: min(340px, 58vw); }
.workbook-print__paging input { width: 64px; }
.workbook-print__comparison input[type="checkbox"] { min-height: auto; }
.workbook-print__status { display: flex; flex-wrap: wrap; gap: 8px 15px; align-items: center; margin-bottom: 8px; }
.workbook-print__status > strong { color: var(--el-color-primary); }
.workbook-print__legend { display: inline-flex; gap: 10px; }
.workbook-print__legend > span:first-child { color: #b73552; }
.workbook-print__legend > span:last-child { color: #20835a; }
.workbook-print__viewport { overflow: auto; max-height: 70vh; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.workbook-print__pair {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
    width: calc(100% * var(--print-zoom, 1));
    min-width: calc(630px * var(--print-zoom, 1));
    padding: 12px;
    background: var(--el-fill-color-light);
}
.workbook-print__pair section { min-width: 0; }
.workbook-print__heading {
    display: flex; align-items: center; flex-wrap: wrap; gap: 6px 12px; min-height: 38px; margin-bottom: 10px;
}
.workbook-print__heading div { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.workbook-print__heading span { margin-left: 8px; }
.workbook-print__heading small, .workbook-print__message, .workbook-print__muted { color: var(--el-text-color-secondary); }
.workbook-print__message { margin: 10px 0; }
.workbook-print__paper { display: flex; justify-content: center; align-items: flex-start; }
.workbook-print__paper :deep(.workbook-print__sheet) { position: relative; }
.workbook-print__paper :deep(canvas) { width: 100%; height: auto; display: block; background: #fff; box-shadow: 0 1px 5px #161e3030; }
.workbook-print__paper :deep(.pdf-pair__mask) { position: absolute; inset: 0; pointer-events: none; background: transparent; box-shadow: none; }
</style>
