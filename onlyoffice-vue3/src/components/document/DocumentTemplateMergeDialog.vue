<template>
    <ElDialog v-model="visible" title="从 Word 模板批量生成" class="document-dialog" width="min(1000px, calc(100% - 28px))"
        append-to-body :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving" @close="stopRead">
        <div class="merge-dialog">
            <p class="merge-template"><strong>{{ template?.name }}</strong></p>
            <p v-if="loading && !fields.length" class="form-help" role="status">正在检查模板字段…</p>
            <p v-else-if="!fields.length && !error" class="form-help">请在模板正文、表格或页眉页脚中写入 {{ fieldExample }}，然后保存为个人模板。</p>

            <template v-if="fields.length">
                <div class="merge-heading">
                    <ElButton :loading="outputMode === 'input'" :disabled="saving" @click="downloadInputWorkbook">下载 XLSX 填写表</ElButton>
                    <ElButton :loading="uploading" :disabled="loading || saving" @click="dataFileInput?.click()">上传 XLSX / CSV 到文件库</ElButton>
                    <input ref="dataFileInput" type="file" accept=".xlsx,.csv" hidden @change="uploadDataFile">
                    <span class="form-help">填好后可直接上传并使用，也可从下方选择已有文件。</span>
                </div>
                <div class="merge-source">
                    <label class="merge-field">数据文件
                        <ElSelect v-model="sourceId" aria-label="数据文件" placeholder="搜索文件库中的 XLSX 或 CSV" filterable
                            :disabled="loading || saving" popper-class="merge-source-options" @change="chooseSource">
                            <ElOption v-for="source in availableSources" :key="source.id" :value="source.id" :label="source.name">
                                <span class="merge-source-name">{{ source.name }}</span>
                                <small>{{ formatSize(source.size) }} · {{ formatDate(source.updatedAt) }}</small>
                            </ElOption>
                        </ElSelect>
                    </label>
                    <label v-if="!csvSource" class="merge-field">工作表
                        <select v-model="sheet" :disabled="loading || saving || !sheets.length" @change="chooseRows">
                            <option value="">请选择</option>
                            <option v-for="name in sheets" :key="name" :value="name">{{ name }}</option>
                        </select>
                    </label>
                    <template v-else>
                        <label class="merge-field">CSV 编码
                            <select v-model="encoding" aria-label="CSV 编码" :disabled="saving" @change="chooseRows">
                                <option value="UTF-8">UTF-8</option><option value="GB18030">GB18030（兼容 GBK）</option>
                                <option value="UTF-16LE">UTF-16 LE</option><option value="UTF-16BE">UTF-16 BE</option>
                            </select>
                        </label>
                        <label class="merge-field">CSV 分隔符
                            <select v-model="separator" aria-label="CSV 分隔符" :disabled="saving" @change="chooseRows">
                                <option value="comma">逗号</option><option value="tab">制表符</option>
                                <option value="semicolon">分号</option><option value="pipe">竖线</option>
                            </select>
                        </label>
                    </template>
                </div>
                <p v-if="loading" class="form-help" role="status">正在读取数据…</p>
                <p v-else-if="!availableSources.length" class="form-help">文件库暂无可用于填充的 XLSX 或 CSV 文件。</p>
                <p v-else-if="sourceId && !csvSource && !sheets.length && !error" class="form-help">这个工作簿没有可见的工作表。</p>
                <div v-if="columns.length" class="merge-steps">
                    <section aria-labelledby="merge-mapping-title">
                        <h3 id="merge-mapping-title">字段对应</h3>
                        <div class="merge-mapping">
                            <label v-for="(field, index) in fields" :key="field" class="merge-field">
                                <span>{{ field }}</span>
                                <select v-model.number="mapping[index]" :disabled="saving" :aria-label="`字段 ${field} 对应的列`">
                                    <option :value="-1">请选择数据列</option>
                                    <option v-for="(column, position) in columns" :key="column" :value="position">{{ column }}</option>
                                </select>
                            </label>
                        </div>
                    </section>
                    <section aria-labelledby="merge-rows-title">
                        <div class="merge-heading">
                            <h3 id="merge-rows-title">确认数据行</h3>
                            <span class="form-help" role="status">选中 {{ selected.size }} / {{ rows.length }} 行，每批最多 {{ limit }} 行</span>
                            <ElButton link :disabled="saving || onlySelected || !filteredRows.length" @click="chooseFirst">
                                {{ searchWords.length ? `改选前 ${limit} 条匹配` : `选前 ${limit} 行` }}
                            </ElButton>
                            <ElButton v-if="processed.size" link :disabled="saving || onlySelected || !nextRows.length" @click="chooseNext">选下一批未生成行</ElButton>
                            <ElButton link :disabled="saving || !selected.size" @click="selected.clear()">清空勾选</ElButton>
                        </div>
                        <div v-if="rows.length" class="merge-row-filter" role="search" aria-label="筛选待生成记录">
                            <input v-model="rowQuery" type="search" maxlength="160" placeholder="查找编号、名称或其它内容"
                                aria-label="查找数据行" :disabled="saving">
                            <label><input v-model="onlySelected" type="checkbox" :disabled="saving"> 只看已选</label>
                            <label v-if="completed.DOCX.size || completed.PDF.size">生成进度
                                <select v-model="progressFormat" :disabled="saving">
                                    <option value="DOCX">DOCX</option>
                                    <option value="PDF">PDF</option>
                                </select>
                            </label>
                            <label v-if="processed.size"><input v-model="onlyUnprocessed" type="checkbox" :disabled="saving"> 只看未生成</label>
                        </div>
                        <p v-if="completed.DOCX.size || completed.PDF.size" class="form-help" role="status">本次设置已生成 {{ progressFormat }} {{ processed.size }} / {{ rows.length }} 行。样稿不计入。</p>
                        <p v-if="searchWords.length || onlySelected || onlyUnprocessed" class="form-help" role="status">
                            筛选匹配 {{ filteredRows.length }} / {{ rows.length }} 行
                            <template v-if="hiddenSelection"> · 另有 {{ hiddenSelection }} 行已勾选，仍参与生成。</template>
                        </p>
                        <div v-if="filteredRows.length" class="merge-table-wrap">
                            <table class="merge-table">
                                <thead><tr><th scope="col">选择</th><th scope="col">{{ csvSource ? 'CSV 记录号' : 'Excel 行' }}</th><th v-for="column in columns" :key="column" scope="col">{{ column }}</th></tr></thead>
                                <tbody><tr v-for="row in visibleRows" :key="row.number">
                                    <td><input type="checkbox" :aria-label="csvSource ? `选择 CSV 第 ${row.number} 条记录` : `选择 Excel 第 ${row.number} 行`" :checked="selected.has(row.number)"
                                        :disabled="saving || (!selected.has(row.number) && selected.size >= limit)" @change="toggleRow(row.number, $event.target.checked)"></td>
                                    <td>{{ row.number }}<small v-if="processed.has(row.number)" class="merge-row-state">已生成</small></td>
                                    <td v-for="(value, index) in row.values" :key="index">{{ value }}</td>
                                </tr></tbody>
                            </table>
                        </div>
                        <p v-else class="form-help">{{ rows.length ? '当前筛选没有匹配的记录。' : '当前数据表没有可填充的记录。' }}</p>
                        <div v-if="rowPages > 1" class="merge-pagination">
                            <ElButton :disabled="page <= 1" @click="page--">上一页</ElButton>
                            <span class="form-help">第 {{ page }} / {{ rowPages }} 页</span>
                            <ElButton :disabled="page >= rowPages" @click="page++">下一页</ElButton>
                        </div>
                    </section>
                    <form class="merge-names" @submit.prevent="generate">
                        <label class="merge-field">文件名前缀<input v-model.trim="prefix" maxlength="100" required :disabled="saving"></label>
                        <label class="merge-field">文件名附加列
                            <select v-model.number="nameColumn" :disabled="saving">
                                <option :value="-1">只使用前缀和{{ csvSource ? ' CSV 记录号' : ' Excel 行号' }}</option>
                                <option v-for="(column, index) in columns" :key="column" :value="index">{{ column }}</option>
                            </select>
                        </label>
                        <div class="merge-output-actions">
                            <ElButton type="primary" native-type="submit" value="save" :loading="outputMode === 'save'"
                                :disabled="!canGenerate">批量生成 DOCX</ElButton>
                            <ElButton native-type="submit" value="zip" :loading="outputMode === 'zip'"
                                :disabled="!canGenerate">下载 DOCX ZIP</ElButton>
                            <ElButton native-type="submit" value="pdf-zip" :loading="outputMode === 'pdf-zip'"
                                :disabled="!canGenerate">下载 PDF ZIP</ElButton>
                        </div>
                        <div v-if="selectedRows.length" class="merge-sample">
                            <label class="merge-field">试生成记录
                                <select :value="sampleRow?.number" aria-label="试生成记录" :disabled="saving"
                                    @change="sampleNumber = Number($event.target.value)">
                                    <option v-for="row in selectedRows" :key="row.number" :value="row.number">{{ nameFor(row) }}</option>
                                </select>
                            </label>
                            <ElButton native-type="submit" value="sample" :loading="outputMode === 'sample'" :disabled="!canGenerate">
                                下载 DOCX 样稿
                            </ElButton>
                            <ElButton native-type="submit" value="pdf-sample" :loading="outputMode === 'pdf-sample'" :disabled="!canGenerate">
                                下载 PDF 样稿
                            </ElButton>
                            <ElButton :aria-expanded="showSampleValues" aria-controls="merge-sample-values" @click="showSampleValues = !showSampleValues">
                                {{ showSampleValues ? '收起填充值' : '核对填充值' }}
                            </ElButton>
                        </div>
                    </form>
                    <section v-if="showSampleValues && sampleRow" id="merge-sample-values" class="merge-value-panel" aria-labelledby="merge-sample-values-title">
                        <h3 id="merge-sample-values-title">填充值核对</h3>
                        <p class="form-help">样稿 {{ nameFor(sampleRow) }} · 已选 {{ selectedRows.length }} 行中，{{ blankRowCount }} 行含空值</p>
                        <dl>
                            <template v-for="entry in sampleValues" :key="entry.field">
                                <dt>{{ entry.field }} <small v-if="entry.column">← {{ entry.column }}</small></dt>
                                <dd v-if="entry.column === undefined" class="form-help">未选择数据列</dd>
                                <dd v-else-if="isBlankValue(entry.value)" class="form-help">空值</dd>
                                <dd v-else>{{ entry.value }}</dd>
                            </template>
                        </dl>
                    </section>
                    <p v-if="exampleName" class="form-help">例如 {{ exampleName }}</p>
                </div>
            </template>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <section v-if="results.length" class="merge-results" aria-labelledby="merge-results-title">
                <div class="merge-heading">
                    <h3 id="merge-results-title">最近生成</h3>
                    <span class="form-help" role="status">{{ results.length }} 份已保存至文件库</span>
                    <ElButton :loading="downloading" @click="downloadZip">下载结果 ZIP</ElButton>
                </div>
                <ul>
                    <li v-for="result in results" :key="result.file.id"><span>{{ result.file.name }}</span>
                        <ElButton link :aria-label="`查看 ${result.file.name}`" @click="open(result.file)">查看</ElButton>
                        <a class="document-dialog__link" :href="apiUrl(`documents/${encode(result.file.id)}/download`)">下载</a>
                    </li>
                </ul>
            </section>
        </div>
        <template #footer><ElButton :disabled="saving" @click="visible = false">关闭</ElButton></template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ElButton, ElDialog, ElOption, ElSelect } from 'element-plus';
import { apiUrl, encode, message, post, request } from '@/api/http.js';
import { downloadDocumentsZip } from '@/utils/documentZip.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { newOperation } from '@/utils/operationId.js';

/** 开始生成前展示表格、映射、文件名和所选行，网络重试复用同一操作标识。@author WangYunL */
const props = defineProps({ pending: { type: Array, default: () => [] } });
const emit = defineEmits(['open', 'reload']);
const template = ref(null);
const visible = ref(false);
const loading = ref(false);
const outputMode = ref('');
const uploading = ref(false);
const dataFileInput = ref(null);
const saving = computed(() => Boolean(outputMode.value) || uploading.value);
const downloading = ref(false);
const error = ref('');
const notice = ref('');
const fieldExample = '{{字段名}}';
const endpoint = 'document-templates';
const fields = ref([]);
const sources = ref([]);
const sourceId = ref('');
const encoding = ref('UTF-8');
const separator = ref('comma');
const sheets = ref([]);
const sheet = ref('');
const columns = ref([]);
const rows = ref([]);
const mapping = ref([]);
const selected = reactive(new Set());
/** 两种格式独立记录已生成行，继续用同一套筛选和续选规则。@author WangYunL */
const completed = reactive({ DOCX: new Set(), PDF: new Set() });
const progressFormat = ref('DOCX');
const processed = computed(() => completed[progressFormat.value]);
const prefix = ref('');
const nameColumn = ref(-1);
const results = ref([]);
const limit = 20;
const page = ref(1);
const perPage = 10;
const rowQuery = ref('');
const onlySelected = ref(false);
const onlyUnprocessed = ref(false);
const sampleNumber = ref(0);
const showSampleValues = ref(false);
let reader;
let lastBatch;
let outputTransfer;
let uploadTransfer;
let disposed = false;

const availableSources = computed(() => sources.value.filter(file => !props.pending.includes(file.id)));
const csvSource = computed(() => sources.value.find(file => file.id === sourceId.value)?.fileType === 'csv');
const searchWords = computed(() => normalizeRowText(rowQuery.value).trim().split(/\s+/u).filter(Boolean));
/** 查找只改变屏幕上的行，批量生成继续按实际勾选的源记录计算。@author WangYunL */
const searchableRows = computed(() => rows.value.map(row => ({ row, search: row.values.map(normalizeRowText) })));
const filteredRows = computed(() => {
    const words = searchWords.value;
    return searchableRows.value.filter(({ row, search }) => (!onlySelected.value || selected.has(row.number))
        && (!onlyUnprocessed.value || !processed.value.has(row.number))
        && words.every(word => search.some(text => text.includes(word)))).map(entry => entry.row);
});
const nextRows = computed(() => filteredRows.value.filter(row => !processed.value.has(row.number)).slice(0, limit));
const hiddenSelection = computed(() => selected.size - filteredRows.value.filter(row => selected.has(row.number)).length);
const rowPages = computed(() => Math.ceil(filteredRows.value.length / perPage));
const visibleRows = computed(() => filteredRows.value.slice((page.value - 1) * perPage, page.value * perPage));
const selectedRows = computed(() => rows.value.filter(row => selected.has(row.number)));
const sampleRow = computed(() => selectedRows.value.find(row => row.number === sampleNumber.value) ?? selectedRows.value[0]);
/** 核对面板与提交请求读取同一列映射，空白统计只计算已映射的字段。@author WangYunL */
const sampleValues = computed(() => fields.value.map((field, index) => {
    const position = mapping.value[index];
    return { field, column: columns.value[position], value: sampleRow.value ? mappedValue(sampleRow.value, index) : undefined };
}));
const blankRowCount = computed(() => selectedRows.value.filter(row =>
    mapping.value.some((column, index) => column >= 0 && isBlankValue(mappedValue(row, index)))
).length);
const canGenerate = computed(() => !loading.value && !saving.value && prefix.value.trim() && selectedRows.value.length
    && fields.value.length && mapping.value.length === fields.value.length && mapping.value.every(value => value >= 0));
const exampleName = computed(() => selectedRows.value.length && prefix.value ? nameFor(selectedRows.value[0]) : '');

function normalizeRowText(value) {
    return value.normalize('NFKC').toLocaleLowerCase();
}

watch([rowQuery, onlySelected, onlyUnprocessed, progressFormat], () => { page.value = 1; });
watch(rowPages, count => { if (page.value > count) page.value = Math.max(1, count); });
/** 字段对应或成品命名改变时，旧批次不代表当前设置的结果。@author WangYunL */
watch([() => [...mapping.value], prefix, nameColumn], resetProgress);

function resetProgress() {
    completed.DOCX.clear();
    completed.PDF.clear();
    progressFormat.value = 'DOCX';
    onlyUnprocessed.value = false;
}

function stopRead() {
    reader?.abort();
    loading.value = false;
}

async function read(action) {
    stopRead();
    const current = new AbortController();
    reader = current;
    loading.value = true;
    error.value = '';
    try {
        await action(current.signal);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取数据，请重试。');
    } finally {
        if (reader === current) loading.value = false;
    }
}

function clearTable() {
    columns.value = [];
    rows.value = [];
    mapping.value = [];
    selected.clear();
    resetProgress();
    nameColumn.value = -1;
    rowQuery.value = '';
    onlySelected.value = false;
    onlyUnprocessed.value = false;
    sampleNumber.value = 0;
    showSampleValues.value = false;
    page.value = 1;
}

function show(item) {
    if (saving.value) return;
    template.value = item;
    prefix.value = [...item.name.replace(/\.docx$/iu, '')].slice(0, 45).join('');
    fields.value = [];
    sources.value = [];
    sourceId.value = '';
    sheets.value = [];
    sheet.value = '';
    results.value = [];
    lastBatch = null;
    notice.value = '';
    clearTable();
    visible.value = true;
    void read(async signal => {
        const [placeholders, files] = await Promise.all([
            request(`${endpoint}/${encode(item.id)}/merge-fields`, { signal }),
            request(`${endpoint}/merge-sources?includeCsv=true`, { signal })
        ]);
        if (!signal.aborted) {
            fields.value = placeholders;
            sources.value = files;
        }
    });
}

/** 使用文件库上传接口，成功后才替换当前数据源，并沿用工作表和列映射流程。@author WangYunL */
async function uploadDataFile(event) {
    const input = event.target;
    const file = input.files?.[0];
    input.value = '';
    if (!file || loading.value || saving.value) return;
    error.value = '';
    notice.value = '';
    if (!/\.(xlsx|csv)$/iu.test(file.name)) {
        error.value = '请选择 XLSX 或 CSV 文件。';
        return;
    }
    const current = new AbortController();
    uploadTransfer = current;
    uploading.value = true;
    try {
        const body = new FormData();
        body.append('file', file);
        const uploaded = await request('documents', { method: 'POST', body, signal: current.signal });
        if (current.signal.aborted) return;
        sources.value = [uploaded, ...sources.value];
        sourceId.value = uploaded.id;
        notice.value = '已上传至文件库，并选为当前数据文件。';
        emit('reload');
        chooseSource();
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '上传数据文件失败，请重试。');
    } finally {
        uploading.value = false;
        uploadTransfer = undefined;
    }
}

/** 工作表与 CSV 共用字段匹配、勾选及成品流程。@author WangYunL */
async function readRows(signal) {
    if (!csvSource.value && !sheet.value) return;
    const settings = csvSource.value ? { encoding: encoding.value, separator: separator.value } : { sheet: sheet.value };
    const table = await request(`${endpoint}/merge-sources/${encode(sourceId.value)}/rows`, {
        method: 'POST', json: settings, signal
    });
    if (signal.aborted) return;
    columns.value = table.columns;
    rows.value = table.rows;
    mapping.value = fields.value.map(field => table.columns.indexOf(field));
    chooseFirst();
}

function chooseSource() {
    sheets.value = [];
    sheet.value = '';
    clearTable();
    encoding.value = 'UTF-8';
    separator.value = 'comma';
    if (!sourceId.value) return;
    if (csvSource.value) {
        void read(readRows);
        return;
    }
    void read(async signal => {
        const data = await request(`${endpoint}/merge-sources/${encode(sourceId.value)}/sheets`, { signal });
        if (signal.aborted) return;
        sheets.value = data;
        sheet.value = data[0] || '';
        await readRows(signal);
    });
}

function chooseRows() {
    clearTable();
    void read(readRows);
}

function chooseFirst() {
    if (onlySelected.value || !filteredRows.value.length) return;
    replaceSelection(filteredRows.value.slice(0, limit));
}

/** 在当前筛选中替换勾选，并滚到新一批首行所在的表格页。@author WangYunL */
function chooseNext() {
    if (saving.value || onlySelected.value || !nextRows.value.length) return;
    const chosen = nextRows.value;
    page.value = Math.floor(filteredRows.value.indexOf(chosen[0]) / perPage) + 1;
    replaceSelection(chosen);
}

function replaceSelection(chosen) {
    selected.clear();
    chosen.forEach(row => selected.add(row.number));
}

function toggleRow(number, checked) {
    if (!checked) selected.delete(number);
    else if (selected.size < limit) selected.add(number);
}

function nameFor(row) {
    const value = (row.values[nameColumn.value] || '').trim().replace(/[\\/:*?"<>|\s]+/g, '-');
    const suffix = [...value].slice(0, 36).join('');
    return `${prefix.value}-${row.number}${suffix ? '-' + suffix : ''}.docx`;
}

/** 保留数据列原始文本，核对时单独识别空串和纯空白。@author WangYunL */
function mappedValue(row, fieldIndex) {
    return row.values[mapping.value[fieldIndex]];
}

function isBlankValue(value) {
    return value == null || value.trim() === '';
}

async function generate(event) {
    if (!canGenerate.value) return;
    error.value = '';
    notice.value = '';
    const action = event.submitter?.value;
    const sampling = action === 'sample' || action === 'pdf-sample';
    const packing = action === 'zip' || action === 'pdf-zip';
    const pdf = action === 'pdf-sample' || action === 'pdf-zip';
    const format = pdf ? 'PDF' : 'DOCX';
    const data = (sampling ? [sampleRow.value] : selectedRows.value).map(row => ({
        row: row.number, name: nameFor(row),
        values: Object.fromEntries(fields.value.map((field, index) => [field, mappedValue(row, index)]))
    }));
    const sourceType = csvSource.value ? 'csv' : 'xlsx';
    const fingerprint = JSON.stringify({ sourceType, data });
    if (!sampling && lastBatch?.fingerprint !== fingerprint) lastBatch = { fingerprint, id: newOperation() };
    const requestBody = { operationId: sampling ? newOperation() : lastBatch.id, sourceType, rows: data };
    const base = `${endpoint}/${encode(template.value.id)}`;
    outputMode.value = packing || sampling ? action : 'save';
    try {
        if (sampling) {
            const path = pdf ? 'merge-pdf-sample' : 'merge-sample';
            await downloadOutput(`${base}/${path}`, `Word-模板样稿.${format.toLowerCase()}`, requestBody, `${format} 样稿已生成。`);
        } else if (packing) {
            const path = pdf ? 'merge-pdf-zip' : 'merge-zip';
            const name = pdf ? 'Word-模板批量PDF.zip' : 'Word-模板批量生成.zip';
            const downloaded = await downloadOutput(`${base}/${path}`, name, requestBody,
                `已打包 ${data.length} 份 ${format}，并开始下载。`);
            if (downloaded) markCompleted(data, format);
        } else {
            const files = await post(`${base}/merge`, requestBody);
            if (disposed) return;
            results.value = files;
            markCompleted(files, 'DOCX');
            emit('reload');
        }
    } catch (failure) {
        if (!disposed) error.value = message(failure, '批量生成未完成，请重试。');
    } finally {
        outputMode.value = '';
    }
}

function markCompleted(rows, format) {
    rows.forEach(item => completed[format].add(item.row));
    progressFormat.value = format;
}

/** 填写表按模板生成，无需预先选择数据文件。@author WangYunL */
async function downloadInputWorkbook() {
    if (saving.value) return;
    outputMode.value = 'input';
    error.value = '';
    notice.value = '';
    try {
        await downloadOutput(`${endpoint}/${encode(template.value.id)}/merge-input`, 'Word-模板填写表.xlsx',
            undefined, 'XLSX 填写表已生成。');
    } catch (failure) {
        if (!disposed) error.value = message(failure, '暂时无法下载填写表。');
    } finally {
        outputMode.value = '';
    }
}

/** 填写表、样稿和 ZIP 共用下载生命周期，保留表单便于继续生成。@author WangYunL */
async function downloadOutput(path, fallback, requestBody, status) {
    const current = new AbortController();
    outputTransfer = current;
    try {
        await downloadAttachment(path, fallback, current.signal, requestBody ? { method: 'POST', json: requestBody } : {});
        if (!current.signal.aborted) notice.value = status;
        return !current.signal.aborted;
    } finally {
        if (outputTransfer === current) outputTransfer = undefined;
    }
}

async function downloadZip() {
    if (downloading.value) return;
    downloading.value = true;
    error.value = '';
    try {
        await downloadDocumentsZip(results.value.map(result => result.file.id), '批量生成文档.zip');
    } catch (failure) {
        error.value = message(failure, '暂时无法打包生成结果。');
    } finally {
        downloading.value = false;
    }
}

function open(file) {
    visible.value = false;
    emit('open', { title: file.name, source: { fileId: file.id }, mode: 'view', layout: 'full' });
}

onBeforeUnmount(() => {
    disposed = true;
    outputTransfer?.abort();
    uploadTransfer?.abort();
    stopRead();
});
defineExpose({ show });
</script>

<style scoped>
/* 工作表和映射保持可读，横向滚动只发生在数据表中。@author WangYunL */
.merge-dialog { display: grid; gap: 10px; }
.merge-dialog p, .merge-dialog h3 { margin: 0; }
.merge-template, .merge-source-name { overflow-wrap: anywhere; }
.merge-source, .merge-names { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(150px, 1fr); gap: 10px; align-items: end; }
.merge-names { grid-template-columns: minmax(0, 1.2fr) minmax(145px, 1fr) auto; }
.merge-output-actions { display: flex; flex-wrap: wrap; gap: 6px; }
.merge-output-actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
.merge-sample { grid-column: 1 / -1; display: flex; flex-wrap: wrap; align-items: end; gap: 6px 10px; }
.merge-sample .merge-field { flex: 0 1 320px; max-width: 100%; }
.merge-value-panel { border: 1px solid var(--office-line); border-radius: 8px; padding: 10px; overflow-wrap: anywhere; }
.merge-value-panel dl { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 2fr); gap: 6px 12px; margin: 8px 0 0; max-height: 32vh; overflow: auto; }
.merge-value-panel small { display: block; color: var(--office-muted); }
.merge-value-panel dd { margin: 0; white-space: pre-wrap; }
.merge-field { display: grid; gap: 5px; min-width: 0; }
.merge-field :is(input, select) { min-width: 0; min-height: 32px; padding: 4px 7px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
.merge-steps { display: grid; gap: 12px; }
.merge-mapping { display: grid; gap: 8px; margin-top: 8px; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); }
.merge-heading, .merge-pagination { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.merge-row-filter { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; margin: 7px 0; }
.merge-row-filter input[type='search'] { flex: 0 1 260px; min-width: 0; padding: 5px 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
.merge-heading :deep(.el-button), .merge-pagination :deep(.el-button) { margin: 0; }
.merge-table-wrap { max-height: 38vh; max-width: 100%; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; margin-top: 6px; }
.merge-table { border-collapse: collapse; min-width: 100%; text-align: start; }
.merge-table :is(th, td) { padding: 6px 9px; border-bottom: 1px solid var(--office-line); }
.merge-table th { background: var(--office-table-head); position: sticky; top: 0; white-space: nowrap; }
.merge-table td { max-width: 280px; overflow-wrap: anywhere; white-space: pre-wrap; }
.merge-row-state { display: block; color: var(--office-muted); white-space: nowrap; }
.merge-pagination { justify-content: end; margin-top: 8px; }
.merge-results ul { margin: 6px 0 0; padding: 0; list-style: none; max-height: 27vh; overflow: auto; }
.merge-results li { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; align-items: center; gap: 8px; padding: 5px 8px; border-top: 1px solid var(--office-line); overflow-wrap: anywhere; }
.merge-source-name, :global(.merge-source-options .el-select-dropdown__item small) { display: block; }
:global(.merge-source-options .el-select-dropdown__item) { height: auto; padding-block: 7px; white-space: normal; line-height: 1.5; }
@media (max-width: 600px) { .merge-source, .merge-names { grid-template-columns: minmax(0, 1fr); } }
</style>
