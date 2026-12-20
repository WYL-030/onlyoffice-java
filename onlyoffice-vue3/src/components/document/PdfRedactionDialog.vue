<template>
    <ElDialog v-model="visible" title="PDF 区域脱敏" class="document-dialog pdf-redaction-dialog"
        width="min(960px, calc(100% - 24px))" append-to-body destroy-on-close @opened="opened = true">
        <div class="pdf-redaction-dialog__layout">
            <section class="pdf-redaction-dialog__preview" aria-label="脱敏预览">
                <div class="pdf-redaction-dialog__pages">
                    <ElButton :disabled="currentPage <= 1 || !!progress" @click="loadPage(currentPage - 1)">上一页</ElButton>
                    <label>页码
                        <input type="number" min="1" :max="pageCount" step="1" :value="currentPage" :disabled="!!progress" @change="selectPage" />
                    </label>
                    <span>/ {{ pageCount }}</span>
                    <ElButton :disabled="currentPage >= pageCount || !!progress" @click="loadPage(currentPage + 1)">下一页</ElButton>
                </div>
                <p v-if="loading" role="status">正在绘制当前页…</p>
                <p v-if="previewError" class="document-dialog__error" role="alert">{{ previewError }}</p>
                <div v-if="image" class="pdf-redaction-dialog__sheet" :class="{ 'is-ready': imageReady && opened && !progress }"
                    @pointerdown="startDrag" @pointermove="moveDrag" @pointerup="endDrag" @pointercancel="clearDrag">
                    <img :src="image" alt="当前 PDF 页，可拖动框选遮盖区域" draggable="false" @load="imageReady = true" />
                    <span v-for="mask in currentMasks" :key="mask.id" class="pdf-redaction-dialog__mask" :style="position(mask)"></span>
                    <span v-for="(rect, index) in currentCandidate" :key="'candidate-' + index"
                        class="pdf-redaction-dialog__candidate" :style="position(rect)"></span>
                    <span v-if="draft" class="pdf-redaction-dialog__draft" :style="position(draft)"></span>
                </div>
            </section>
            <section class="pdf-redaction-dialog__options" aria-label="脱敏设置">
                <p>拖动标记要遮盖的位置。导出的每一页都会保存为图像。</p>
                <PdfTextRedactionSearch v-if="visible && documentPdf" :document-pdf="documentPdf" :current-page="currentPage"
                    :marked-keys="markedKeys" :disabled="!!progress || pageCount > maximumRedactionPages"
                    @preview="showCandidate" @mark="markCandidates" @searching="searching = $event" />
                <details>
                    <summary>输入区域比例</summary>
                    <fieldset :disabled="!!progress || loading || !imageReady">
                        <legend>当前页位置（%）</legend>
                        <div>
                            <label v-for="edge in edges" :key="edge.key">{{ edge.label }}
                                <input v-model.number="manual[edge.key]" type="number" min="0" max="100" step="0.1" />
                            </label>
                        </div>
                        <ElButton :disabled="!validManual" @click="addManual">添加遮盖</ElButton>
                    </fieldset>
                </details>
                <p role="status">已标记 {{ masks.length }} 处，涉及 {{ affectedPages }} 页</p>
                <ol v-if="masks.length" class="pdf-redaction-dialog__list" aria-label="遮盖区域">
                    <li v-for="(mask, index) in masks" :key="mask.id">
                        <ElButton link :disabled="!!progress" @click="loadPage(mask.page)">第 {{ mask.page }} 页 · 区域 {{ index + 1 }}</ElButton>
                        <ElButton link :disabled="!!progress" :aria-label="`移除区域 ${index + 1}`" @click="remove(mask.id)">移除</ElButton>
                    </li>
                </ol>
                <label class="pdf-redaction-dialog__dpi">分辨率
                    <select v-model.number="dpi" :disabled="!!progress" aria-label="脱敏分辨率">
                        <option v-for="value in pdfRedactionDpiChoices" :key="value" :value="value">{{ value }} DPI</option>
                    </select>
                </label>
                <p v-if="pageCount > maximumRedactionPages" class="document-dialog__error" role="alert">每份脱敏副本最多处理 {{ maximumRedactionPages }} 页。</p>
                <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
                <p v-if="notice" role="status">{{ notice }}</p>
                <p v-if="progress" role="status">已处理 {{ progress.done }} / {{ progress.total }} 页</p>
            </section>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton @click="close">关闭</ElButton>
                <ElButton v-if="progress" @click="cancelExport">取消导出</ElButton>
                <ElButton v-else type="primary" :disabled="!masks.length || pageCount > maximumRedactionPages || loading || searching"
                    @click="download">下载脱敏副本</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { comparisonExportName } from '@/utils/comparisonExportFiles.js';
import { exportRedactedPdf, maximumRedactionPages, pdfRedactionDpiChoices, renderRedactionSample } from '@/utils/pdfPageRedaction.js';
import PdfTextRedactionSearch from './PdfTextRedactionSearch.vue';

/** 以源页序保存遮盖框，所有导出都基于同一个已加载文档。@author WangYunL */
const props = defineProps({ fileName: { type: String, required: true } });
const visible = ref(false);
const opened = ref(false);
const image = ref('');
const imageReady = ref(false);
const loading = ref(false);
const previewError = ref('');
const error = ref('');
const notice = ref('');
const currentPage = ref(1);
const pageCount = ref(0);
const dpi = ref(150);
const masks = ref([]);
const draft = shallowRef(null);
const activeCandidate = shallowRef(null);
const searching = ref(false);
const progress = shallowRef(null);
const manual = reactive({ left: 10, top: 10, width: 20, height: 10 });
const edges = [
    { key: 'left', label: '距左侧' }, { key: 'top', label: '距顶部' }, { key: 'width', label: '区域宽度' }, { key: 'height', label: '区域高度' }
];
const documentPdf = shallowRef(null);
let preview;
let transfer;
let drag;
let nextMask = 0;

const currentMasks = computed(() => masks.value.filter(item => item.page === currentPage.value));
const currentCandidate = computed(() => activeCandidate.value?.page === currentPage.value ? activeCandidate.value.rectangles : []);
const markedKeys = computed(() => new Set(masks.value.map(mask => mask.textKey).filter(Boolean)));
const affectedPages = computed(() => new Set(masks.value.map(item => item.page)).size);
const validManual = computed(() => Object.values(manual).every(value => Number.isFinite(value) && value >= 0) &&
    manual.width > 0 && manual.height > 0 && manual.left + manual.width <= 100 && manual.top + manual.height <= 100);

function position(rect) {
    return { left: rect.left * 100 + '%', top: rect.top * 100 + '%',
        width: (rect.right - rect.left) * 100 + '%', height: (rect.bottom - rect.top) * 100 + '%' };
}

function release() {
    preview?.abort();
    transfer?.abort();
    preview = null;
    transfer = null;
    documentPdf.value = null;
    clearDrag();
}

function show(pdf, page) {
    release();
    documentPdf.value = pdf;
    visible.value = true;
    opened.value = false;
    image.value = '';
    imageReady.value = false;
    previewError.value = '';
    progress.value = null;
    error.value = '';
    notice.value = '';
    masks.value = [];
    activeCandidate.value = null;
    searching.value = false;
    pageCount.value = pdf.numPages;
    void loadPage(page);
}

async function loadPage(number) {
    if (!documentPdf.value || progress.value || number < 1 || number > pageCount.value) return;
    if (currentPage.value === number && image.value) return;
    preview?.abort();
    clearDrag();
    currentPage.value = number;
    imageReady.value = false;
    image.value = '';
    loading.value = true;
    previewError.value = '';
    const request = new AbortController();
    preview = request;
    try {
        const result = await renderRedactionSample(documentPdf.value, number, request.signal);
        if (!request.signal.aborted) image.value = result;
    } catch {
        if (!request.signal.aborted) previewError.value = '暂时无法绘制此页。';
    } finally {
        if (preview === request) {
            preview = null;
            loading.value = false;
        }
    }
}

function selectPage(event) {
    const field = event.target;
    const number = Number(field.value);
    if (!Number.isInteger(number) || number < 1 || number > pageCount.value) field.value = String(currentPage.value);
    else void loadPage(number);
}

function point(event, bounds) {
    const fraction = (value, start, scale) => Math.max(0, Math.min(1, (value - start) / scale));
    return { x: fraction(event.clientX, bounds.left, bounds.width), y: fraction(event.clientY, bounds.top, bounds.height) };
}

function startDrag(event) {
    if (!opened.value || !imageReady.value || progress.value || !event.isPrimary || event.button !== 0) return;
    const bounds = event.currentTarget.getBoundingClientRect();
    drag = { id: event.pointerId, bounds, start: point(event, bounds) };
    event.currentTarget.setPointerCapture(event.pointerId);
}

function moveDrag(event) {
    if (event.pointerId !== drag?.id) return;
    const end = point(event, drag.bounds);
    const start = drag.start;
    draft.value = {
        left: Math.min(start.x, end.x), top: Math.min(start.y, end.y),
        right: Math.max(start.x, end.x), bottom: Math.max(start.y, end.y)
    };
}

function clearDrag() {
    drag = null;
    draft.value = null;
}

function endDrag(event) {
    if (event.pointerId !== drag?.id) return;
    moveDrag(event);
    if (draft.value.right > draft.value.left && draft.value.bottom > draft.value.top) addMask(draft.value);
    clearDrag();
}

function addMask(rect) {
    masks.value.push({ ...rect, id: ++nextMask, page: currentPage.value });
    notice.value = '';
}

/** 橙色候选只出现在复核预览，确认后才与手动遮盖一起进入导出。@author WangYunL */
function showCandidate(item) {
    activeCandidate.value = item;
    if (item) void loadPage(item.page);
}

function markCandidates(items) {
    if (progress.value) return;
    const known = new Set(markedKeys.value);
    for (const item of items) {
        item.rectangles.forEach((rect, index) => {
            const key = `${item.id}:${index}`;
            if (!known.has(key)) {
                known.add(key);
                masks.value.push({ ...rect, id: ++nextMask, page: item.page, textKey: key });
            }
        });
    }
    activeCandidate.value = null;
    notice.value = '';
}

function addManual() {
    if (!validManual.value || progress.value || !imageReady.value) return;
    addMask({ left: manual.left / 100, top: manual.top / 100,
        right: (manual.left + manual.width) / 100, bottom: (manual.top + manual.height) / 100 });
}

function remove(id) {
    masks.value = masks.value.filter(item => item.id !== id);
    notice.value = '';
}

function cancelExport() {
    transfer?.abort();
    transfer = null;
    progress.value = null;
    notice.value = '已取消导出。';
}

async function download() {
    if (!documentPdf.value || !masks.value.length || progress.value || loading.value || searching.value) return;
    const current = new AbortController();
    transfer = current;
    progress.value = { done: 0, total: pageCount.value };
    error.value = '';
    notice.value = '';
    clearDrag();
    try {
        const blob = await exportRedactedPdf(documentPdf.value, masks.value.map(item => ({ ...item })), dpi.value, current.signal, done => {
            if (!current.signal.aborted) progress.value = { done, total: pageCount.value };
        });
        if (!current.signal.aborted) {
            saveDownload(blob, comparisonExportName(props.fileName || 'PDF', '-脱敏副本.pdf'));
            notice.value = '已生成脱敏副本并开始下载。';
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法导出脱敏副本。');
    } finally {
        if (transfer === current) {
            transfer = null;
            progress.value = null;
        }
    }
}

function close() { visible.value = false; }
watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 选中区域在样张上与成品同色，窄屏按先预览后设置的顺序排列。@author WangYunL */
.pdf-redaction-dialog__layout { display: grid; grid-template-columns: minmax(0, 1.6fr) minmax(220px, 1fr); gap: 12px; }
.pdf-redaction-dialog__preview { min-width: 0; text-align: center; padding: 8px; border: 1px solid var(--office-line); border-radius: 8px; background: var(--office-table-head); }
.pdf-redaction-dialog__pages, .pdf-redaction-dialog__pages label, .pdf-redaction-dialog__dpi { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 5px; }
.pdf-redaction-dialog__pages { margin-bottom: 8px; }
.pdf-redaction-dialog__pages input { width: 3.8em; }
.pdf-redaction-dialog__sheet { position: relative; display: inline-block; max-width: 100%; line-height: 0; overflow: hidden; touch-action: none; user-select: none; }
.pdf-redaction-dialog__sheet.is-ready { cursor: crosshair; }
.pdf-redaction-dialog__sheet img { display: block; max-width: 100%; max-height: 56dvh; }
.pdf-redaction-dialog__mask, .pdf-redaction-dialog__draft, .pdf-redaction-dialog__candidate { position: absolute; pointer-events: none; }
.pdf-redaction-dialog__mask { background: #000; }
.pdf-redaction-dialog__draft { border: 1px dashed var(--el-color-primary); background: rgb(0 0 0 / 45%); }
.pdf-redaction-dialog__candidate { border: 1px dashed #a2560b; background: rgb(255 170 50 / 28%); }
.pdf-redaction-dialog__options { min-width: 0; }
.pdf-redaction-dialog__options p { margin: 6px 0; overflow-wrap: anywhere; }
.pdf-redaction-dialog__options details { border: 1px solid var(--office-line); border-radius: 7px; padding: 7px; }
.pdf-redaction-dialog__options summary { cursor: pointer; }
.pdf-redaction-dialog__options fieldset { padding: 0; border: 0; margin: 5px 0 0; min-width: 0; }
.pdf-redaction-dialog__options fieldset div { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; margin-bottom: 6px; }
.pdf-redaction-dialog__options fieldset input { width: 100%; }
.pdf-redaction-dialog__list { max-height: min(23dvh, 180px); overflow: auto; list-style: none; margin: 8px 0; padding: 0 3px 0 0; }
.pdf-redaction-dialog__list li { display: flex; justify-content: space-between; gap: 5px; }
.pdf-redaction-dialog__dpi { justify-content: flex-start; margin-top: 8px; }
.pdf-redaction-dialog input, .pdf-redaction-dialog select { min-width: 0; box-sizing: border-box; padding: 4px; border: 1px solid var(--office-line); border-radius: 6px; color: var(--office-ink); background: var(--office-surface); }
@media (max-width: 650px) {
    :global(.pdf-redaction-dialog.el-dialog) { margin-block: 12px; }
    .pdf-redaction-dialog__layout { grid-template-columns: minmax(0, 1fr); }
    .pdf-redaction-dialog__sheet img { max-height: 34dvh; }
}
</style>
