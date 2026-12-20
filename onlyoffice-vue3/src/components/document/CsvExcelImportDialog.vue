<template>
    <ElDialog v-model="visible" title="CSV 导入 Excel" width="min(820px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving"
        @close="stopPreview" @closed="discardPastedText">
        <form class="document-dialog__stack csv-import" @submit.prevent="create">
            <p class="form-help">{{ folder ? '目标文件夹 · ' + folder.path : '目标位置 · 文件库未归档' }}</p>
            <p v-if="ocrSource" class="form-help">已带入 {{ ocrSource }} 中含制表符的 {{ ocrRowCount }} 行，可编辑后再预览分列。</p>
            <fieldset class="csv-import__source" :disabled="saving">
                <legend>数据来源</legend>
                <label><input v-model="sourceMode" type="radio" value="file" @change="changeSourceMode"> 本地文件</label>
                <label><input v-model="sourceMode" type="radio" value="paste" @change="changeSourceMode"> 粘贴文本</label>
            </fieldset>
            <label v-if="sourceMode === 'file'">CSV 文件
                <input type="file" accept=".csv,.tsv,.txt,text/csv,text/tab-separated-values,text/plain"
                    :disabled="saving" @change="chooseFile">
            </label>
            <label v-else>表格文本
                <textarea v-model="pastedText" :disabled="saving" aria-describedby="csv-import-paste-help"
                    rows="5" @input="clearPreview"></textarea>
            </label>
            <p v-if="sourceMode === 'paste'" id="csv-import-paste-help" class="form-help">
                将从表格复制的内容粘贴到上方，默认按制表符分列。文本最多 2 MiB。
            </p>
            <div class="csv-import__settings">
                <label v-if="sourceMode === 'file'">编码
                    <select v-model="encoding" :disabled="saving" @change="clearPreview">
                        <option value="UTF-8">UTF-8</option><option value="GB18030">GB18030（兼容 GBK）</option>
                        <option value="UTF-16LE">UTF-16 LE</option><option value="UTF-16BE">UTF-16 BE</option>
                    </select>
                </label>
                <label>分隔符
                    <select v-model="separator" :disabled="saving" @change="clearPreview">
                        <option value="comma">逗号</option><option value="tab">制表符</option>
                        <option value="semicolon">分号</option><option value="pipe">竖线</option>
                    </select>
                </label>
                <label>起始记录
                    <input v-model.number="firstRow" type="number" min="1" :max="maxRows" step="1"
                        :disabled="saving" @input="clearPreview">
                </label>
                <ElButton native-type="button" :loading="loading" :disabled="!validSource || saving || !validStart" @click="loadPreview">预览分列</ElButton>
            </div>
            <div class="csv-import__settings">
                <input ref="planInput" type="file" accept=".json,application/json" hidden @change="choosePlan">
                <ElButton native-type="button" :disabled="!validSource || loading || saving" @click="planInput?.click()">载入导入方案</ElButton>
                <ElButton native-type="button" :disabled="!canExportPlan || loading || saving" @click="exportPlan">下载导入方案</ElButton>
                <p v-if="planNotice" class="form-help" role="status">{{ planNotice }}</p>
            </div>
            <p v-if="sourceMode === 'file' && file" class="form-help">{{ file.name }}</p>
            <p v-if="pastedTooLarge" class="document-dialog__error" role="alert">粘贴文本超过 2 MiB，请减少内容后再预览。</p>
            <p v-if="validSource && !validStart" class="form-help" role="status">请输入 1 到 {{ maxRows }} 之间的整数记录号。</p>
            <p v-else-if="validSource && firstRow > 1" class="form-help">双引号内的换行属于同一条记录。</p>
            <label>Excel 文件名
                <ElInput v-model="name" maxlength="195" :disabled="saving" @input="resetOperation">
                    <template #append>.xlsx</template>
                </ElInput>
            </label>
            <template v-if="preview">
                <div class="csv-import__settings">
                    <p role="status">从第 {{ firstRow }} 条记录导入 · {{ preview.rows }} 行 · {{ preview.columns }} 列，预览前 {{ preview.sample.length }} 行</p>
                    <label><input v-model="header" type="checkbox" :disabled="saving || loading" @change="resetOperation"> 导入首行作为表头</label>
                </div>
                <div v-if="widthReport" class="csv-import__widths">
                    <label><input v-model="strictRecordWidths" type="checkbox" :disabled="saving || loading" @change="resetOperation">
                        仅导入列数一致的数据</label>
                    <details v-if="widthIssues">
                        <summary>列数不一致 {{ widthIssues }} 条（缺列 {{ widthReport.fewerRows }} 条，多列 {{ widthReport.extraRows }} 条）</summary>
                        <p>以第 {{ firstRow }} 条记录的 {{ widthReport.expectedColumns }} 列为准。引号内的换行计入同一条记录。</p>
                        <ul>
                            <li v-for="item in widthReport.sample" :key="item.record">
                                第 {{ item.record }} 条记录有 {{ item.columns }} 列
                            </li>
                        </ul>
                        <p v-if="widthIssues > widthReport.sample.length">仅列出前 {{ widthReport.sample.length }} 条异常记录。</p>
                    </details>
                    <p v-if="strictRecordWidths && widthIssues" role="status">请修正不一致记录后重新预览，或取消严格导入。</p>
                </div>
                <CsvImportColumnPicker :model-value="columnOrder" :width="preview.columns" :headings="header ? preview.sample[0] : []"
                    :column-label="columnLabel" :disabled="saving || loading" @update:model-value="setColumnOrder" />
                <p class="form-help">默认全按文本导入。勾选数值列后，可按原值写入的十进制数字才转为数值，前导零和超精度值保留文本。</p>
                <div class="csv-import__preview" tabindex="0" role="region" aria-label="CSV 分列预览">
                    <table>
                        <thead>
                            <tr>
                                <th v-for="(column, index) in columnOrder" :key="column" scope="col">
                                    <label><input type="checkbox" :checked="numeric.has(column)" :disabled="saving || loading"
                                        :aria-label="columnLabel(column) + ' 列按数值导入'" @change="markNumeric(column, $event.target.checked)">
                                        {{ columnLabel(index + 1) }} 列数值
                                    </label>
                                    <small v-if="column !== index + 1">来自源 {{ columnLabel(column) }} 列</small>
                                </th>
                            </tr>
                        </thead>
                        <tbody>
                            <tr v-for="(row, index) in preview.sample" :key="index" :class="{ 'csv-import__header': header && index === 0 }">
                                <td v-for="column in columnOrder" :key="column" :title="row[column - 1]">{{ row[column - 1] }}</td>
                            </tr>
                        </tbody>
                    </table>
                </div>
            </template>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                <ElButton native-type="submit" value="save" :disabled="!canCreate || saving">仅创建</ElButton>
                <ElButton type="primary" native-type="submit" :loading="saving" :disabled="!canCreate">创建并编辑</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { message, request } from '@/api/http.js';
import { newOperation } from '@/utils/operationId.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { csvImportPlanSizeLimit, makeCsvExcelImportPlan, readCsvExcelImportPlan, requireCsvExcelPlanMatch } from '@/utils/csvExcelImportPlan.js';
import CsvImportColumnPicker from './CsvImportColumnPicker.vue';

/** 预览和发布提交同一份本地文件及分列参数。@author WangYunL */
const emit = defineEmits(['created']);
const visible = ref(false);
const folder = shallowRef(null);
const file = shallowRef(null);
const sourceMode = ref('file');
const pastedText = ref('');
const ocrSource = ref('');
const ocrRowCount = ref(0);
const name = ref('');
const encoding = ref('UTF-8');
const separator = ref('comma');
const maxRows = 20000;
const firstRow = ref(1);
const validStart = computed(() => Number.isInteger(firstRow.value) && firstRow.value >= 1 && firstRow.value <= maxRows);
const header = ref(true);
const strictRecordWidths = ref(false);
const numeric = shallowRef(new Set());
const columnOrder = shallowRef([]);
const preview = shallowRef(null);
const widthReport = computed(() => preview.value?.recordWidths);
const widthIssues = computed(() => widthReport.value ? widthReport.value.fewerRows + widthReport.value.extraRows : 0);
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const planInput = ref(null);
const planNotice = ref('');
const canExportPlan = computed(() => Boolean(preview.value && columnOrder.value.length && (!header.value || preview.value.headerFingerprint)));
const sizeLimit = 2 * 1024 * 1024;
/** 粘贴值保留原始分隔符和换行，预览与生成共用同一份 UTF-8 文件数据。@author WangYunL */
const pastedFile = computed(() => new File([pastedText.value], '粘贴数据.txt', { type: 'text/plain;charset=utf-8' }));
const pastedTooLarge = computed(() => sourceMode.value === 'paste'
    && (pastedText.value.length > sizeLimit || pastedFile.value.size > sizeLimit));
const validSource = computed(() => sourceMode.value === 'file' ? Boolean(file.value)
    : !pastedTooLarge.value && Boolean(pastedText.value.trim()));
const canCreate = computed(() => Boolean(preview.value && name.value.trim() && columnOrder.value.length) && validSource.value && validStart.value && !loading.value
    && (!strictRecordWidths.value || !widthIssues.value));
let previewController;
let operationId;

function resetOperation() {
    operationId = undefined;
}

function stopPreview() {
    previewController?.abort();
    previewController = undefined;
    loading.value = false;
}

function clearPreview() {
    stopPreview();
    preview.value = null;
    columnOrder.value = [];
    numeric.value = new Set();
    error.value = '';
    planNotice.value = '';
    resetOperation();
}

/** OCR 带入的表格仍需预览和确认，默认不把第一行视为表头。@author WangYunL */
function show(target, table = null) {
    folder.value = target || null;
    file.value = null;
    sourceMode.value = table ? 'paste' : 'file';
    pastedText.value = table?.text || '';
    ocrSource.value = table ? table.sourceName + (table.page ? ` 第 ${table.page} 页` : '') : '';
    ocrRowCount.value = table?.rowCount || 0;
    name.value = table ? table.sourceName.replace(/\.[^.]+$/u, '').slice(0, 170) + '-识别表格' : '';
    encoding.value = 'UTF-8';
    separator.value = table ? 'tab' : 'comma';
    firstRow.value = 1;
    header.value = !table;
    strictRecordWidths.value = false;
    clearPreview();
    visible.value = true;
}

/** 切换输入来源后重新预览，关闭弹窗后释放尚未提交的粘贴内容。@author WangYunL */
function changeSourceMode() {
    clearPreview();
    firstRow.value = 1;
    ocrSource.value = '';
    if (sourceMode.value === 'paste') {
        separator.value = 'tab';
        name.value = '粘贴数据';
    } else {
        separator.value = /\.tsv$/i.test(file.value?.name || '') ? 'tab' : 'comma';
        name.value = file.value?.name.replace(/\.(?:csv|tsv|txt)$/i, '').slice(0, 195) || '';
    }
}

function discardPastedText() {
    if (!visible.value) {
        pastedText.value = '';
        ocrSource.value = '';
    }
}

function chooseFile(event) {
    const selected = event.target.files?.[0];
    event.target.value = '';
    clearPreview();
    file.value = null;
    firstRow.value = 1;
    if (!selected) return;
    if (selected.size > sizeLimit) {
        error.value = 'CSV 文件最多 2 MiB。';
        return;
    }
    file.value = selected;
    name.value = selected.name.replace(/\.(?:csv|tsv|txt)$/i, '').slice(0, 195);
    separator.value = /\.tsv$/i.test(selected.name) ? 'tab' : 'comma';
}

function formData(settings = { encoding: encoding.value, separator: separator.value, firstRow: firstRow.value }) {
    const body = new FormData();
    const fromFile = sourceMode.value === 'file';
    body.append('file', fromFile ? file.value : pastedFile.value);
    body.append('encoding', fromFile ? settings.encoding : 'UTF-8');
    body.append('separator', settings.separator);
    body.append('firstRow', String(settings.firstRow));
    return body;
}

async function previewOperation(action, fallback) {
    if (!validSource.value || loading.value || saving.value) return;
    const current = new AbortController();
    previewController = current;
    loading.value = true;
    error.value = '';
    planNotice.value = '';
    try {
        await action(current.signal);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, fallback);
    } finally {
        if (previewController === current) stopPreview();
    }
}

function requestPreview(settings, signal) {
    return request('documents/csv-excel/preview', { method: 'POST', body: formData(settings), signal });
}

function loadPreview() {
    if (!validStart.value) return;
    return previewOperation(async signal => {
        const result = await requestPreview(undefined, signal);
        signal.throwIfAborted();
        if (preview.value?.columns !== result.columns) {
            setColumnOrder(Array.from({ length: result.columns }, (_, index) => index + 1));
        }
        preview.value = result;
    }, '无法预览 CSV 文件。');
}

/** 先用方案解析同一来源并核对表头，再一次性应用新设置。@author WangYunL */
function choosePlan(event) {
    const selected = event.target.files?.[0];
    event.target.value = '';
    if (!selected) return;
    return previewOperation(async signal => {
        if (selected.size > csvImportPlanSizeLimit) throw new Error('CSV 导入方案最多 16 KiB。');
        const plan = readCsvExcelImportPlan(await selected.text());
        signal.throwIfAborted();
        const result = await requestPreview(plan, signal);
        signal.throwIfAborted();
        requireCsvExcelPlanMatch(plan, result);
        encoding.value = sourceMode.value === 'file' ? plan.encoding : 'UTF-8';
        separator.value = plan.separator;
        firstRow.value = plan.firstRow;
        header.value = plan.header;
        strictRecordWidths.value = plan.strictRecordWidths;
        setColumnOrder(plan.columnOrder);
        numeric.value = new Set(plan.numericColumns);
        preview.value = result;
        planNotice.value = plan.header ? '方案已载入，来源表头及列数一致。' : '方案已载入，来源列数一致，请核对预览的列含义。';
    }, '无法载入 CSV 导入方案。');
}

function exportPlan() {
    if (!canExportPlan.value || loading.value || saving.value) return;
    const plan = makeCsvExcelImportPlan({
        encoding: sourceMode.value === 'file' ? encoding.value : 'UTF-8',
        separator: separator.value, firstRow: firstRow.value, header: header.value, strictRecordWidths: strictRecordWidths.value,
        columns: preview.value.columns, headerFingerprint: preview.value.headerFingerprint, columnOrder: columnOrder.value, numeric: numeric.value
    });
    saveDownload(new Blob([JSON.stringify(plan, null, 2) + '\n'], { type: 'application/json;charset=utf-8' }), 'CSV-导入方案.json');
}

function columnLabel(column) {
    let label = '';
    for (let value = column; value > 0; value = Math.floor((value - 1) / 26)) {
        label = String.fromCharCode(65 + (value - 1) % 26) + label;
    }
    return label;
}

/** 列变更重新计算输出身份，数值开关始终保留源列编号。@author WangYunL */
function setColumnOrder(order) {
    columnOrder.value = order;
    resetOperation();
}

function markNumeric(index, enabled) {
    const changed = new Set(numeric.value);
    if (enabled) changed.add(index);
    else changed.delete(index);
    numeric.value = changed;
    resetOperation();
}

async function create(event) {
    if (!canCreate.value || saving.value) return;
    const edit = event.submitter?.value !== 'save';
    const body = formData();
    body.append('name', name.value.trim());
    body.append('header', String(header.value));
    if (strictRecordWidths.value) body.append('strictRecordWidths', 'true');
    body.append('operationId', operationId ||= newOperation());
    if (folder.value) body.append('folderId', folder.value.id);
    const originalOrder = columnOrder.value.length === preview.value.columns && columnOrder.value.every((column, index) => column === index + 1);
    if (!originalOrder) body.append('columnOrder', columnOrder.value.join(','));
    for (const column of columnOrder.value) {
        if (numeric.value.has(column)) body.append('numericColumns', String(column));
    }
    saving.value = true;
    error.value = '';
    try {
        const created = await request('documents/csv-excel', { method: 'POST', body });
        visible.value = false;
        emit('created', created, edit, folder.value, Boolean(ocrSource.value));
    } catch (failure) {
        error.value = message(failure, '无法生成 Excel 文件。');
    } finally {
        saving.value = false;
    }
}

onBeforeUnmount(stopPreview);
defineExpose({ show });
</script>

<style scoped>
/* 预览在有限高度内滚动，保留列选项与原值。@author WangYunL */
.csv-import p { margin: 0; overflow-wrap: anywhere; }
.csv-import__source { display: flex; flex-wrap: wrap; gap: 8px 16px; padding: 6px 10px; border: 1px solid var(--office-line); }
.csv-import textarea { box-sizing: border-box; width: 100%; resize: vertical; color: var(--office-ink); background: var(--office-surface); }
.csv-import__settings { display: flex; flex-wrap: wrap; gap: 10px 14px; align-items: center; justify-content: start; }
.csv-import__settings select { padding: 5px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.csv-import__settings input[type='number'] { width: 6em; }
.csv-import__widths { display: grid; gap: 6px; padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.csv-import__widths summary { cursor: pointer; }
.csv-import__widths ul { display: flex; flex-wrap: wrap; gap: 4px 22px; padding-inline-start: 18px; margin-block: 5px; }
.csv-import__preview { overflow: auto; max-height: 38dvh; border: 1px solid var(--office-line); }
.csv-import__preview table { border-collapse: separate; border-spacing: 0; }
.csv-import__preview :is(th, td) { min-width: 115px; max-width: 150px; padding: 7px; text-align: start; border-bottom: 1px solid var(--office-line); }
.csv-import__preview th { position: sticky; top: 0; background: var(--office-surface); white-space: nowrap; }
.csv-import__preview th small { display: block; color: var(--office-muted); }
.csv-import__preview td { white-space: pre; overflow: hidden; text-overflow: ellipsis; }
.csv-import__header { font-weight: 700; background: var(--el-color-primary-light-9); }
</style>
