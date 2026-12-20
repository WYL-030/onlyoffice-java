<template>
    <ElDialog v-model="visible" title="Excel 打印检查" class="document-dialog" width="min(1000px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="form-help">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取工作表的打印设置…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <section v-if="sheet" class="workbook-print-inspection" aria-label="工作表打印设置">
            <div class="workbook-print-inspection__actions">
                <label>工作表
                    <select v-model="selected" :disabled="copying" aria-label="打印检查工作表">
                        <option v-for="entry in report.sheets" :key="entry.name" :value="entry.name">
                            {{ entry.name }}{{ entry.visibility === 'VISIBLE' ? '' : '（隐藏）' }}
                        </option>
                    </select>
                </label>
                <label>临时打印范围
                    <input v-model.trim="printArea" aria-label="临时打印范围" placeholder="例如 B2:F20"
                        maxlength="24" :disabled="sheet.visibility !== 'VISIBLE' || printing || copying">
                </label>
                <ElButton :disabled="sheet.visibility !== 'VISIBLE' || stale || printing || copying || Boolean(printAreaError) || (Boolean(pdf) && previewMode === 'single')"
                    :loading="printing && previewMode === 'single'"
                    @click="preview">生成打印预览</ElButton>
                <ElButton v-if="pdf" @click="download">下载打印 PDF</ElButton>
                <ElButton v-if="printArea || hasLayout" :disabled="stale || printing || copying || Boolean(printAreaError)"
                    @click="downloadLayoutCopy(singlePrintOptions())">下载打印设置副本</ElButton>
                <ElButton v-if="canSave && (printArea || hasLayout)" :disabled="stale || printing || copying || Boolean(printAreaError)"
                    @click="saveAndOpenLayoutCopy(singlePrintOptions())">保存并编辑副本</ElButton>
            </div>
            <p v-if="printAreaError" class="document-dialog__error" role="alert">{{ printAreaError }}</p>
            <p v-else-if="printArea && pdf && previewMode === 'single'" class="form-help">当前预览使用临时范围 {{ printArea.toUpperCase() }}。</p>
            <details v-if="sheet.visibility === 'VISIBLE'">
                <summary>展开临时页面设置</summary>
                <div class="workbook-print-inspection__actions workbook-print-inspection__layout">
                    <WorkbookPrintLayoutFields v-model="layout" :disabled="printing || copying" />
                    <ElButton :disabled="!hasLayout || printing || copying" @click="resetLayout">使用保存的版式</ElButton>
                </div>
                <p v-if="hasLayout && pdf && previewMode === 'single'" class="form-help">当前预览使用所选的临时版式。</p>
            </details>
            <p v-if="sheet.visibility !== 'VISIBLE'" class="form-help">该工作表已隐藏，可以核对打印设置。</p>
            <dl class="workbook-print-inspection__fields">
                <div><dt>打印区域</dt><dd>{{ sheet.printArea || '未设置，按打印引擎默认范围' }}</dd></div>
                <div><dt>重复打印标题行</dt><dd>{{ sheet.repeatingRows || '未设置' }}</dd></div>
                <div><dt>重复打印标题列</dt><dd>{{ sheet.repeatingColumns || '未设置' }}</dd></div>
                <div v-for="label in highlights" :key="label"><dt>{{ label }}</dt><dd>{{ sheet.settings[label] }}</dd></div>
            </dl>
            <details>
                <summary>展开其他打印设置</summary>
                <dl class="workbook-print-inspection__fields">
                    <div v-for="[label, value] in details" :key="label"><dt>{{ label }}</dt><dd>{{ value }}</dd></div>
                </dl>
            </details>
        </section>
        <WorkbookPrintBatchSelection v-if="report" ref="batchSelection" :sheets="availableSheets" :busy="printing || extracting || copying"
            :disabled="stale" :can-save="canSave"
            @prepare="previewBatch" @copy-layout="downloadLayoutCopy" @save-layout="saveAndOpenLayoutCopy" @change="invalidateBatch" />
        <WorkbookPrintPresets v-if="report" :file-id="file.id" :revision="report.revision" :single="singlePresetOptions" :batch="batchPresetOptions"
            :sources="presetSourceWorkbooks" :target-sheets="availableSheets"
            :disabled="stale || printing || extracting || copying" @apply="applyPreset" />
        <p v-if="printing" role="status">{{ previewMode === 'batch' ? '正在按所选顺序生成合并打印 PDF…' : '正在按本次选择生成工作表打印 PDF…' }}</p>
        <p v-if="copying" role="status">正在生成 XLSX 打印设置副本…</p>
        <form v-if="pdf && pageState.total" class="workbook-print-inspection__actions workbook-print-inspection__pages"
            @submit.prevent="downloadSelectedPages">
            <label>打印页码
                <input v-model.trim="pageRange" aria-label="选页下载范围" placeholder="例如 1-3,5" maxlength="400">
            </label>
            <ElButton native-type="button" @click="pageRange = String(pageState.page)">使用当前页</ElButton>
            <ElButton native-type="submit" :disabled="!pageRange || Boolean(rangeError)" :loading="extracting">下载所选页 PDF</ElButton>
            <span role="status">共 {{ pageState.total }} 页</span>
        </form>
        <p v-if="rangeError || extractError" class="document-dialog__error" role="alert">{{ rangeError || extractError }}</p>
        <PortablePdfPreview v-if="url" :key="url" :url="url" @page-state="pageState = $event" />
        <template #footer>
            <ElButton v-if="error" :disabled="loading || printing" @click="load">重新检查</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { newOperation } from '@/utils/operationId.js';
import { readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { workbookPrintAreaError } from '@/utils/workbookPrintOptions.js';
import PortablePdfPreview from './PortablePdfPreview.vue';
import WorkbookPrintBatchSelection from './WorkbookPrintBatchSelection.vue';
import WorkbookPrintLayoutFields from './WorkbookPrintLayoutFields.vue';
import WorkbookPrintPresets from './WorkbookPrintPresets.vue';

/** 设置与打印预览绑定同一份已保存的工作簿版本。@author WangYunL */
const visible = ref(false);
const props = defineProps({ workbooks: { type: Array, default: () => [] } });
const file = shallowRef(null);
const presetSourceWorkbooks = computed(() => props.workbooks.filter(item => item.fileType === 'xlsx' && item.id !== file.value?.id));
const canSave = computed(() => Boolean(file.value?.fileManagementAllowed));
const emit = defineEmits(['saved-copy']);
const report = shallowRef(null);
const batchSelection = ref(null);
const selected = ref('');
const printArea = ref('');
const layout = shallowRef({});
const hasLayout = computed(() => Object.keys(layout.value).length > 0);
const error = ref('');
const stale = ref(false);
const loading = ref(false);
const printing = ref(false);
const copying = ref(false);
const pdf = shallowRef(null);
const previewMode = ref('');
const pdfSuffix = ref('');
const url = ref('');
const pageState = shallowRef({ page: 1, total: 0 });
const pageRange = ref('');
const extracting = ref(false);
const extractError = ref('');
const maxSelectedPages = 300;
const printAreaError = computed(() => workbookPrintAreaError(printArea.value));
const rangeError = computed(() => {
    if (!pageRange.value || !pageState.value.total) return '';
    const plan = readPdfPageRanges(pageRange.value, pageState.value.total);
    return plan.error || (plan.count > maxSelectedPages ? '每次最多下载 300 页。' : '');
});
const highlights = ['纸张与方向', '打印缩放', '页边距'];
const sheet = computed(() => report.value?.sheets.find(entry => entry.name === selected.value));
const availableSheets = computed(() => report.value?.sheets.filter(entry => entry.visibility === 'VISIBLE').map(entry => entry.name) ?? []);
const singlePresetOptions = computed(() => availableSheets.value.includes(selected.value) && !printAreaError.value ? singlePrintOptions() : null);
const batchPresetOptions = computed(() => batchSelection.value?.optionsForPreset() ?? null);
const details = computed(() => Object.entries(sheet.value?.settings ?? {}).filter(([label]) => !highlights.includes(label)));
let inspectionRequest;
let previewRequest;
let extractRequest;
let copyRequest;
let savedCopyAttempt;

function clearPreview() {
    previewRequest?.abort();
    extractRequest?.abort();
    printing.value = false;
    previewMode.value = '';
    pdfSuffix.value = '';
    extracting.value = false;
    pageState.value = { page: 1, total: 0 };
    pageRange.value = '';
    extractError.value = '';
    if (url.value) URL.revokeObjectURL(url.value);
    url.value = '';
    pdf.value = null;
}

function cancel() {
    inspectionRequest?.abort();
    copyRequest?.abort();
    copying.value = false;
    loading.value = false;
    clearPreview();
}

function show(document) {
    file.value = document;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    report.value = null;
    error.value = '';
    stale.value = false;
    loading.value = true;
    const operation = new AbortController();
    inspectionRequest = operation;
    try {
        const result = await request(`documents/${encode(file.value.id)}/workbook-print`, { signal: operation.signal });
        operation.signal.throwIfAborted();
        report.value = result;
        selected.value = (result.sheets.find(entry => entry.visibility === 'VISIBLE') ?? result.sheets[0])?.name ?? '';
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '暂时无法读取工作簿打印设置。');
    } finally {
        if (!operation.signal.aborted) loading.value = false;
    }
}

function singlePrintOptions() {
    const options = { sheet: selected.value, ...layout.value };
    if (printArea.value) options.range = printArea.value;
    return options;
}

/** 预设只还原输入，发生工作表变化时提示重新选择。@author WangYunL */
async function applyPreset(options) {
    const names = options.sheets ?? [options.sheet];
    if (!names.every(name => availableSheets.value.includes(name))) {
        error.value = '预设中的工作表不存在或已隐藏，请重新设置。';
        return;
    }
    clearPreview();
    error.value = '';
    if (options.sheets) {
        batchSelection.value?.applyOptions(options);
        return;
    }
    selected.value = options.sheet;
    await nextTick();
    const { range = '', ...settings } = options;
    delete settings.sheet;
    printArea.value = range;
    layout.value = settings;
}

function preview() {
    if (!sheet.value || sheet.value.visibility !== 'VISIBLE' || stale.value || printing.value || copying.value || printAreaError.value) return;
    const suffix = '-' + comparisonExportName(selected.value, printArea.value ? '-范围打印' : (hasLayout.value ? '-版式打印' : '-打印'));
    return renderPreview('preview', singlePrintOptions(), 'single', suffix);
}

function previewBatch(options) {
    if (stale.value || printing.value || extracting.value || copying.value) return;
    return renderPreview('batch-preview', options, 'batch', '-合并打印');
}

function invalidateBatch() {
    if (previewMode.value === 'batch') clearPreview();
}

/** 单表和多表生成后复用同一份 PDF 阅读、下载和选页功能。@author WangYunL */
async function renderPreview(path, options, mode, suffix) {
    clearPreview();
    error.value = '';
    const operation = new AbortController();
    previewRequest = operation;
    printing.value = true;
    previewMode.value = mode;
    pdfSuffix.value = suffix;
    try {
        const blob = await request(`documents/${encode(file.value.id)}/workbook-print/${path}`, {
            method: 'POST', json: { revision: report.value.revision, ...options }, binary: true, signal: operation.signal
        });
        operation.signal.throwIfAborted();
        pdf.value = blob;
        url.value = URL.createObjectURL(blob);
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法生成该工作表的打印预览。');
        }
    } finally {
        if (!operation.signal.aborted) printing.value = false;
    }
}

function download() {
    downloadComparisonBlob(pdf.value, comparisonExportName(file.value.name, pdfSuffix.value + '.pdf'));
}

/** 导出点击时的配置，保留正在查看的 PDF。@author WangYunL */
async function downloadLayoutCopy(options) {
    if (!report.value || stale.value || printing.value || copying.value) return;
    const operation = new AbortController();
    copyRequest = operation;
    copying.value = true;
    error.value = '';
    const name = comparisonExportName(file.value.name, '-打印设置副本.xlsx');
    try {
        await downloadAttachment(`documents/${encode(file.value.id)}/workbook-print/layout-copy`, name, operation.signal, {
            method: 'POST', json: { revision: report.value.revision, ...options }
        });
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载打印设置副本。');
        }
    } finally {
        if (!operation.signal.aborted) copying.value = false;
    }
}

/** 同一配置保存失败后保留操作标识，重试不会再发布一个副本。@author WangYunL */
async function saveAndOpenLayoutCopy(options) {
    if (!canSave.value || !report.value || stale.value || printing.value || copying.value) return;
    const id = file.value.id;
    const json = { revision: report.value.revision, ...options };
    const key = JSON.stringify([id, json]);
    if (savedCopyAttempt?.key !== key) savedCopyAttempt = { key, operationId: newOperation() };
    const operation = new AbortController();
    copyRequest = operation;
    copying.value = true;
    error.value = '';
    try {
        const copy = await request(`documents/${encode(id)}/workbook-print/layout-copy/save`, {
            method: 'POST', json: { ...json, operationId: savedCopyAttempt.operationId }, signal: operation.signal
        });
        operation.signal.throwIfAborted();
        savedCopyAttempt = undefined;
        visible.value = false;
        emit('saved-copy', copy);
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法保存打印设置副本。');
        }
    } finally {
        if (!operation.signal.aborted) copying.value = false;
    }
}

/** 直接使用屏幕中的 PDF 提取页面，避免重新分页或混用其他工作表。@author WangYunL */
async function downloadSelectedPages() {
    if (!pdf.value || !pageRange.value || rangeError.value || extracting.value || !pageState.value.total) return;
    const operation = new AbortController();
    extractRequest = operation;
    extracting.value = true;
    extractError.value = '';
    const body = new FormData();
    body.append('pdf', pdf.value, 'workbook-print.pdf');
    body.append('range', pageRange.value);
    const name = comparisonExportName(file.value.name, pdfSuffix.value + '选页.pdf');
    try {
        const result = await request('documents/pdf-pages/extract-temporary', {
            method: 'POST', body, binary: true, signal: operation.signal
        });
        operation.signal.throwIfAborted();
        downloadComparisonBlob(result, name);
    } catch (failure) {
        if (!operation.signal.aborted) extractError.value = message(failure, '暂时无法提取所选打印页。');
    } finally {
        if (!operation.signal.aborted) extracting.value = false;
    }
}

function resetLayout() {
    layout.value = {};
}

watch(selected, () => {
    printArea.value = '';
    resetLayout();
    clearPreview();
    if (!stale.value) error.value = '';
});
// 修改临时范围后，屏幕上的单表 PDF 已不代表当前设置。@author WangYunL
watch([printArea, layout], () => {
    if (previewMode.value === 'single') clearPreview();
    if (!stale.value) error.value = '';
});
watch(pageRange, () => { extractError.value = ''; });
onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.workbook-print-inspection { display: grid; gap: 10px; }
.workbook-print-inspection__actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.workbook-print-inspection__actions select { max-width: 56vw; }
.workbook-print-inspection__pages { margin: 12px 0; }
.workbook-print-inspection__layout { margin-top: 8px; }
.workbook-print-inspection__pages input { max-width: 55vw; }
.workbook-print-inspection__fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr)); gap: 8px; margin: 0; }
.workbook-print-inspection__fields div { padding: 7px 10px; border: 1px solid var(--office-line); border-radius: 6px; min-width: 0; }
.workbook-print-inspection__fields dt { font-weight: 600; }
.workbook-print-inspection__fields dd { margin: 3px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.workbook-print-inspection summary { cursor: pointer; }
.workbook-print-inspection details dl { margin-top: 8px; }
</style>
