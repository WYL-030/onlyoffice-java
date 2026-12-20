<template>
    <ElDialog v-model="visible" title="Excel 公式检查" width="min(1160px, calc(100% - 24px))" top="6vh" class="document-dialog"
        append-to-body destroy-on-close @close="close">
        <p v-if="file" class="formula-file">{{ file.name }}</p>
        <p v-if="loading" class="form-help" role="status">正在读取已保存的工作簿…</p>
        <div v-else-if="error" class="formula-retry" role="alert">
            <p class="document-dialog__error">{{ error }}</p>
            <ElButton @click="load">重新检查</ElButton>
        </div>
        <template v-else-if="report">
            <div v-show="!nativeShown" @keydown.esc.stop.prevent="visible = false">
                <p class="formula-summary">
                    {{ report.sheets.length }} 张工作表 · {{ formulaCount }} 个公式 · {{ report.counts.problems }} 个单元格有错误或失效引用
                </p>
                <div class="formula-toolbar">
                    <label>工作表
                        <select v-model="sheetIndex">
                            <option :value="-1">全部工作表</option>
                            <option v-for="sheet in report.sheets" :key="sheet.index" :value="sheet.index">
                                {{ sheet.name }}{{ sheet.visibility === 'VISIBLE' ? '' : '（' + visibilityLabel[sheet.visibility] + '）' }}
                            </option>
                        </select>
                    </label>
                    <label>检查项
                        <select v-model="kind">
                            <option v-for="option in formulaFilters" :key="option.code" :value="option.code">
                                {{ option.label }}（{{ scopeCounts[option.code] }}）
                            </option>
                        </select>
                    </label>
                    <label>搜索
                        <input v-model="query" type="search" placeholder="表名、地址或公式">
                    </label>
                </div>
                <p v-if="partial" class="form-help" role="status">结果过多，当前范围共 {{ scopeCounts[kind] }} 项，已载入 {{ foundCount }} 项；搜索和导出基于已载入的记录。</p>
                <p v-if="!filtered.length" class="formula-empty" role="status">当前范围没有匹配的检查项。</p>
                <div v-else class="formula-table-wrap">
                    <table class="formula-table">
                        <thead><tr><th scope="col">位置</th><th scope="col">检查结果</th><th scope="col">公式与依赖</th></tr></thead>
                        <tbody>
                            <tr v-for="entry in paged" :key="entry.sheet + ':' + entry.address">
                                <td>
                                    <span>{{ report.sheets[entry.sheet].name }}</span>
                                    <button v-if="report.sheets[entry.sheet].visibility === 'VISIBLE'" type="button"
                                        class="formula-address" :aria-label="'定位 ' + report.sheets[entry.sheet].name + ' ' + entry.address"
                                        @click="locate(entry, $event)">{{ entry.address }}</button>
                                    <span v-else class="formula-address-muted">{{ entry.address }} · {{ visibilityLabel[report.sheets[entry.sheet].visibility] }}</span>
                                </td>
                                <td>
                                    <div :class="{ 'formula-issue': entry.reference || entry.error }">{{ formulaFindingLabels(entry).join('、') }}</div>
                                    <code v-if="entry.error">{{ entry.error }}</code>
                                </td>
                                <td>
                                    <p v-if="entry.formulaAnchor" class="form-help">共享公式源格 {{ entry.formulaAnchor }}</p>
                                    <code v-if="entry.formula">{{ entry.formula }}</code>
                                    <p v-if="entry.external" class="formula-external">{{ entry.external }}</p>
                                    <span v-if="!entry.formula && !entry.external" class="form-help">—</span>
                                </td>
                            </tr>
                        </tbody>
                    </table>
                </div>
                <div class="formula-actions">
                    <ElPagination v-if="filtered.length > pageSize" v-model:current-page="page" :page-size="pageSize"
                        :total="filtered.length" :pager-count="5" layout="prev, pager, next" />
                    <div class="formula-export">
                        <label><input v-model="exportFormulas" type="checkbox"> CSV 包含公式和外部依赖</label>
                        <ElButton :disabled="!filtered.length" @click="exportCsv">导出当前清单</ElButton>
                    </div>
                </div>
            </div>
            <section v-if="nativeShown" class="formula-native" aria-label="原始工作簿">
                <div class="formula-native-bar">
                    <ElButton @click="returnToList">返回检查清单</ElButton>
                    <strong v-if="target">{{ target.sheet }} · {{ target.address }}</strong>
                    <span v-if="preview && !previewError" class="form-help" role="status">{{ locationLabel }}</span>
                </div>
                <p v-if="previewLoading" class="form-help" role="status">正在打开只读工作簿…</p>
                <div v-if="previewError" class="formula-retry" role="alert">
                    <p class="document-dialog__error">{{ previewError }}</p>
                    <ElButton v-if="stale" @click="load">重新检查</ElButton>
                    <ElButton v-else @click="loadPreview">重试定位</ElButton>
                </div>
                <div v-if="preview" class="formula-workbook">
                    <ComparisonDocumentViewer :key="preview.config.document.key" :server="preview.documentServerUrl" :config="preview.config"
                        label="公式检查只读工作簿" :workbook-target="target" @cell-status="updateLocation" @close="returnToList" />
                </div>
            </section>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElPagination } from 'element-plus';
import ComparisonDocumentViewer from '@/components/editor/ComparisonDocumentViewer.vue';
import { message } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { formulaFilters, formulaFindingLabels, matchesFormulaFinding, visibilityLabel, workbookFormulaCsv,
    workbookFormulaPreview, workbookFormulaReport } from '@/utils/workbookFormulaInspection.js';

/** 检查使用已保存的快照，定位经版本核验后沿用原生表格查看器。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const preview = shallowRef(null);
const target = shallowRef(null);
const loading = ref(false);
const error = ref('');
const previewLoading = ref(false);
const previewError = ref('');
const nativeShown = ref(false);
const stale = ref(false);
const location = ref('');
const sheetIndex = ref(-1);
const kind = ref('problems');
const query = ref('');
const exportFormulas = ref(false);
const page = ref(1);
const pageSize = 30;
let inspectionRequest;
let previewRequest;
let locateTimeout;
let locateButton;

const emptyCounts = Object.fromEntries(formulaFilters.map(item => [item.code, 0]));
const scopeCounts = computed(() => (report.value?.sheets[sheetIndex.value] || report.value)?.counts || emptyCounts);
const formulaCount = computed(() => report.value?.sheets.reduce((sum, sheet) => sum + sheet.inspectedFormulas, 0) || 0);
const rows = computed(() => !report.value ? [] : [...report.value.problems, ...report.value.notices]
    .filter(row => sheetIndex.value < 0 || row.sheet === sheetIndex.value));
const matchingKind = computed(() => rows.value.filter(row => matchesFormulaFinding(row, report.value.sheets[row.sheet], kind.value, '')));
const foundCount = computed(() => matchingKind.value.length);
const partial = computed(() => Number(scopeCounts.value[kind.value]) > foundCount.value);
const filtered = computed(() => {
    const term = query.value.trim().toLocaleLowerCase();
    if (!term) return matchingKind.value;
    return matchingKind.value.filter(row => matchesFormulaFinding(row, report.value.sheets[row.sheet], kind.value, term));
});
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const locationLabel = computed(() => {
    if (location.value === 'moved') return '已选中对应单元格';
    if (location.value === 'unavailable' || location.value === 'hidden') return '可按上方表名和地址在工作簿中查找';
    return '正在定位…';
});

watch([sheetIndex, kind, query], () => { page.value = 1; });

function show(document) {
    file.value = document;
    sheetIndex.value = -1;
    kind.value = 'problems';
    query.value = '';
    exportFormulas.value = false;
    visible.value = true;
    void load();
}

async function load() {
    close();
    nativeShown.value = false;
    report.value = null;
    error.value = '';
    loading.value = true;
    page.value = 1;
    const controller = new AbortController();
    inspectionRequest = controller;
    try {
        const current = await workbookFormulaReport(file.value, controller.signal);
        controller.signal.throwIfAborted();
        if (sheetIndex.value >= current.sheets.length) sheetIndex.value = -1;
        report.value = current;
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法检查该工作簿。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

function locate(row, event) {
    locateButton = event.currentTarget;
    target.value = { sheet: report.value.sheets[row.sheet].name, address: row.address };
    nativeShown.value = true;
    updateLocation('opening');
    if (!preview.value && !previewLoading.value) void loadPreview();
}

/** 返回清单时把键盘焦点放回刚刚定位的单元格。@author WangYunL */
async function returnToList() {
    nativeShown.value = false;
    await nextTick();
    locateButton?.focus();
}

async function loadPreview() {
    previewRequest?.abort();
    const controller = new AbortController();
    previewRequest = controller;
    previewLoading.value = true;
    previewError.value = '';
    stale.value = false;
    try {
        const config = await workbookFormulaPreview(file.value, report.value.revision, controller.signal);
        controller.signal.throwIfAborted();
        if (!config?.config?.document || !config.documentServerUrl) throw new Error('未取得只读工作簿配置。');
        preview.value = config;
    } catch (failure) {
        if (!controller.signal.aborted) {
            stale.value = failure?.status === 409;
            previewError.value = message(failure, '暂时无法打开只读工作簿。');
        }
    } finally {
        if (!controller.signal.aborted) previewLoading.value = false;
    }
}

function updateLocation(status) {
    clearTimeout(locateTimeout);
    location.value = status;
    if (status === 'opening' || status === 'moving') {
        locateTimeout = setTimeout(() => { location.value = 'unavailable'; }, 12000);
    }
}

function exportCsv() {
    const csv = workbookFormulaCsv(filtered.value, report.value.sheets, exportFormulas.value, partial.value);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(file.value.name, '-公式检查.csv'));
}

function close() {
    inspectionRequest?.abort();
    previewRequest?.abort();
    clearTimeout(locateTimeout);
    locateButton = null;
    preview.value = null;
    target.value = null;
    previewLoading.value = false;
    previewError.value = '';
}

onBeforeUnmount(close);
defineExpose({ show });
</script>

<style scoped>
.formula-file { margin: 0 0 10px; font-weight: 600; overflow-wrap: anywhere; }
.formula-summary, .formula-empty { color: var(--office-muted); }
.formula-toolbar, .formula-toolbar label, .formula-retry, .formula-native-bar, .formula-actions, .formula-export { display: flex; gap: 8px 12px; align-items: center; }
.formula-toolbar, .formula-retry, .formula-native-bar, .formula-actions, .formula-export { flex-wrap: wrap; }
.formula-toolbar { margin: 0 0 12px; }
.formula-toolbar label { min-width: 0; }
.formula-toolbar select, .formula-toolbar input { min-width: 0; max-width: min(240px, 55vw); padding: 6px 7px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: inherit; }
.formula-table-wrap { overflow: auto; max-height: 50vh; border: 1px solid var(--office-line); border-radius: 8px; }
.formula-table { width: 100%; min-width: 460px; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.formula-table th, .formula-table td { padding: 9px 12px; text-align: left; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.formula-table th:first-child { width: 21%; }
.formula-table th:nth-child(2) { width: 25%; }
.formula-table th { position: sticky; top: 0; background: var(--office-surface); z-index: 1; }
.formula-table tr:last-child td { border-bottom: 0; }
.formula-table p { margin: 0; }
.formula-table code, .formula-external { white-space: pre-wrap; }
.formula-external { color: var(--office-muted); }
.formula-address { margin: 4px 0 0; border: 0; padding: 0; display: block; background: transparent; color: var(--el-color-primary); text-decoration: underline; cursor: pointer; }
.formula-address-muted { display: block; color: var(--office-muted); margin-top: 4px; }
.formula-issue { font-weight: 600; }
.formula-actions { margin-top: 12px; justify-content: space-between; }
.formula-export { margin-inline-start: auto; }
.formula-native-bar { margin-bottom: 10px; }
.formula-workbook { height: min(70vh, 680px); border: 1px solid var(--office-line); overflow: hidden; border-radius: 6px; }
@media (max-width: 580px) {
    .formula-table { min-width: 0; }
    .formula-table th, .formula-table td { padding: 7px; }
    .formula-table th:first-child { width: 25%; }
    .formula-table th:nth-child(2) { width: 30%; }
    .formula-export { margin-inline-start: 0; }
}
</style>
