<template>
    <ElDialog v-model="visible" title="裁剪 PDF 页边" class="document-dialog pdf-crop-dialog"
        width="min(850px, calc(100% - 24px))" append-to-body destroy-on-close @opened="opened = true">
        <form class="pdf-crop-dialog__form" @submit.prevent="download">
            <div class="pdf-crop-dialog__layout">
                <section class="pdf-crop-dialog__preview" aria-label="裁剪预览">
                    <div class="pdf-crop-dialog__sample">
                        <label>样张页
                            <input type="number" min="1" :max="pdfPages" step="1" :value="samplePage"
                                :disabled="saving" @change="changeSample" />
                        </label>
                        <span>共 {{ pdfPages }} 页</span>
                    </div>
                    <p>框选要保留的区域</p>
                    <p v-if="loading" role="status">正在生成预览…</p>
                    <p v-if="previewError" class="document-dialog__error" role="alert">{{ previewError }}</p>
                    <div v-if="image" ref="sheet" class="pdf-crop-dialog__sheet" :class="{ 'is-ready': imageReady && opened }" @pointerdown="startDrag"
                        @pointermove="moveDrag" @pointerup="endDrag" @pointercancel="cancelDrag">
                        <img :src="image" alt="当前 PDF 页，可拖动框选保留区域" draggable="false" @load="imageReady = true" />
                        <span v-if="validMargins" class="pdf-crop-dialog__selection" :style="selection"></span>
                    </div>
                </section>
                <section class="pdf-crop-dialog__settings" aria-label="裁剪设置">
                    <fieldset :disabled="saving">
                        <legend>应用范围</legend>
                        <label><input v-model="scope" type="radio" value="current" />当前第 {{ samplePage }} 页</label>
                        <label><input v-model="scope" type="radio" value="range" />指定页码</label>
                        <label><input v-model="scope" type="radio" value="all" />整份 PDF</label>
                        <input v-if="scope === 'range'" v-model.trim="range" type="text" :maxlength="pdfPageRangeLimit"
                            aria-label="裁剪页码" placeholder="例如 1,3-5 或 1-9/2" />
                    </fieldset>
                    <fieldset :disabled="saving">
                        <legend>去除边距（%）</legend>
                        <div class="pdf-crop-dialog__margins">
                            <label v-for="edge in edges" :key="edge.key">{{ edge.label }}
                                <input v-model.number="margins[edge.key]" type="number" min="0" max="99.9" step="0.1" required />
                            </label>
                        </div>
                        <ElButton link :disabled="!changed" @click="resetMargins">重置边距</ElButton>
                    </fieldset>
                    <p v-if="pagePlan.error" class="document-dialog__error" role="alert">{{ pagePlan.error }}</p>
                    <p v-if="!validMargins" class="document-dialog__error" role="alert">请保留有效的页面区域。</p>
                    <p v-else-if="changed && !pagePlan.error" class="pdf-crop-dialog__muted">将调整 {{ pagePlan.count }} 页的可见区域。</p>
                    <p class="pdf-crop-dialog__muted">裁剪改变页面的可见区域，框外内容仍保存在 PDF 里。</p>
                </section>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer pdf-crop-dialog__actions">
                <ElButton @click="close">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :loading="saving" :disabled="loading || !changed || !validMargins || !!pagePlan.error">
                    下载裁剪副本
                </ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';
import { pdfPageRangeLimit, planPdfCopyPages } from '@/utils/pdfPageRanges.js';

/** 框选和数值编辑共用按可视页归一化的四边比例。@author WangYunL */
const props = defineProps({ copySource: Object });
const visible = ref(false);
const opened = ref(false);
const loading = ref(false);
const saving = ref(false);
const previewError = ref('');
const error = ref('');
const notice = ref('');
const image = ref('');
const imageReady = ref(false);
const sheet = ref(null);
const scope = ref('current');
const range = ref('1');
const samplePage = ref(1);
const pdfPages = ref(0);
const margins = reactive({ left: 0, top: 0, right: 0, bottom: 0 });
const edges = [
    { key: 'left', label: '左边距' }, { key: 'top', label: '上边距' }, { key: 'right', label: '右边距' }, { key: 'bottom', label: '下边距' }
];
let preview;
let transfer;
let drag;
let documentPdf;

const changed = computed(() => Object.values(margins).some(edge => Number.isFinite(edge) && edge > 0));
const validMargins = computed(() => Object.values(margins).every(edge => Number.isFinite(edge) && edge >= 0 && edge < 100)
    && margins.left + margins.right < 100 && margins.top + margins.bottom < 100);
const selection = computed(() => Object.fromEntries(edges.map(({ key }) => [key, margins[key] + '%'])));
const pagePlan = computed(() => planPdfCopyPages(scope.value, range.value, samplePage.value, pdfPages.value));

function resetMargins() {
    Object.assign(margins, { left: 0, top: 0, right: 0, bottom: 0 });
}

function release() {
    preview?.abort();
    transfer?.abort();
    preview = null;
    transfer = null;
    drag = null;
    documentPdf = null;
}

function show(pdf, pageNumber) {
    release();
    documentPdf = pdf;
    visible.value = true;
    opened.value = false;
    saving.value = false;
    error.value = '';
    notice.value = '';
    scope.value = 'current';
    range.value = String(pageNumber);
    pdfPages.value = pdf.numPages;
    resetMargins();
    void loadSample(pageNumber);
}

/** 更换样张时保留边距和输出范围，废弃先前的画布渲染。@author WangYunL */
async function loadSample(pageNumber) {
    preview?.abort();
    drag = null;
    samplePage.value = pageNumber;
    loading.value = true;
    previewError.value = '';
    image.value = '';
    imageReady.value = false;
    const current = new AbortController();
    preview = current;
    try {
        const result = await renderPdfPageThumbnail(documentPdf, pageNumber, 0, current.signal, { width: 700, height: 820 });
        if (!current.signal.aborted) image.value = result;
    } catch {
        if (!current.signal.aborted) previewError.value = '暂时无法显示样张，可以输入边距。';
    } finally {
        if (preview === current) {
            preview = null;
            loading.value = false;
        }
    }
}

function changeSample(event) {
    const input = event.target;
    const number = Number(input.value);
    if (!Number.isInteger(number) || number < 1 || number > pdfPages.value) {
        input.value = String(samplePage.value);
        return;
    }
    if (number !== samplePage.value) void loadSample(number);
}

function distance(value, start, length) {
    return Math.max(0, Math.min(100, (value - start) * 100 / length));
}

function point(event, bounds) {
    return { x: distance(event.clientX, bounds.left, bounds.width), y: distance(event.clientY, bounds.top, bounds.height) };
}

/** 拖动结束后按 0.1% 精度同步输入框，触摸设备也可框选。@author WangYunL */
function startDrag(event) {
    if (saving.value || !opened.value || !imageReady.value || !event.isPrimary || event.button !== 0) return;
    const bounds = sheet.value.getBoundingClientRect();
    drag = { pointerId: event.pointerId, bounds, start: point(event, bounds), before: { ...margins } };
    event.currentTarget.setPointerCapture(event.pointerId);
}

function moveDrag(event) {
    if (!drag || event.pointerId !== drag.pointerId) return;
    const end = point(event, drag.bounds);
    const { start } = drag;
    if (Math.abs(start.x - end.x) < 0.2 || Math.abs(start.y - end.y) < 0.2) return;
    const round = value => Number(value.toFixed(1));
    Object.assign(margins, {
        left: round(Math.min(start.x, end.x)), right: round(100 - Math.max(start.x, end.x)),
        top: round(Math.min(start.y, end.y)), bottom: round(100 - Math.max(start.y, end.y))
    });
}

function endDrag(event) {
    if (event.pointerId !== drag?.pointerId) return;
    moveDrag(event);
    drag = null;
}

function cancelDrag(event) {
    if (event.pointerId !== drag?.pointerId) return;
    Object.assign(margins, drag.before);
    drag = null;
}

async function download() {
    const file = props.copySource;
    if (!file || saving.value || !changed.value || !validMargins.value || pagePlan.value.error) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        const fractions = Object.fromEntries(edges.map(({ key }) => [key, margins[key] / 100]));
        await downloadAttachment(`pdf-crop/${encode(file.id)}`, 'PDF-裁剪副本.pdf', current.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt, pages: pagePlan.value.value, margins: fractions }
        });
        if (!current.signal.aborted) notice.value = '已生成裁剪副本并开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法下载裁剪副本。');
    } finally {
        if (transfer === current) {
            transfer = null;
            saving.value = false;
        }
    }
}

function close() { visible.value = false; }

watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 可见范围在样张上实时显示，窄屏把数值编辑移到样张下方。@author WangYunL */
.pdf-crop-dialog__layout { display: grid; grid-template-columns: minmax(0, 1.6fr) minmax(210px, 1fr); gap: 12px; }
.pdf-crop-dialog__preview { min-width: 0; text-align: center; background: var(--office-table-head); border: 1px solid var(--office-line); border-radius: 8px; padding: 7px; }
.pdf-crop-dialog__preview p { margin: 4px 0 7px; color: var(--office-muted); }
.pdf-crop-dialog__sample, .pdf-crop-dialog__sample label { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 5px; }
.pdf-crop-dialog__sample input { width: 3.7em; min-width: 0; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; padding: 4px; }
.pdf-crop-dialog__sample span { color: var(--office-muted); }
.pdf-crop-dialog__sheet { position: relative; display: inline-block; max-width: 100%; line-height: 0; overflow: hidden; touch-action: none; user-select: none; }
.pdf-crop-dialog__sheet.is-ready { cursor: crosshair; }
.pdf-crop-dialog__sheet img { display: block; max-width: 100%; max-height: 54dvh; }
.pdf-crop-dialog__selection { position: absolute; border: 1px solid var(--el-color-primary); box-shadow: 0 0 0 1200px rgb(23 40 62 / 33%); pointer-events: none; }
.pdf-crop-dialog__settings fieldset { display: grid; gap: 5px; min-width: 0; margin: 0 0 9px; padding: 7px; border: 1px solid var(--office-line); border-radius: 6px; }
.pdf-crop-dialog__settings legend { padding-inline: 3px; }
.pdf-crop-dialog__settings label { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; }
.pdf-crop-dialog__margins { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 6px; }
.pdf-crop-dialog__settings input:not([type="radio"]) { min-width: 0; width: 100%; box-sizing: border-box; border: 1px solid var(--office-line); border-radius: 6px; padding: 5px; color: var(--office-ink); background: var(--office-surface); }
.pdf-crop-dialog__muted { color: var(--office-muted); font-size: 13px; }
.pdf-crop-dialog__actions { margin-top: 12px; }
@media (max-width: 650px) {
    :global(.pdf-crop-dialog.el-dialog) { margin-block: 12px; }
    .pdf-crop-dialog__layout { grid-template-columns: minmax(0, 1fr); }
    .pdf-crop-dialog__sheet img { max-height: 27dvh; }
}
</style>
