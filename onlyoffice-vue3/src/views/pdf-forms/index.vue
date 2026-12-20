<template>
    <section class="workspace-content document-workspace pdf-forms" aria-labelledby="pdf-forms-title">
        <WorkspacePageHeader heading-id="pdf-forms-title" title="PDF 表单" icon="form">
            <ElButton v-if="!currentFile" class="document-command" :loading="loading" @click="load"><WorkspaceIcon name="refresh" />刷新</ElButton>
        </WorkspacePageHeader>

        <PdfFillingPane v-if="currentFile" :key="currentFile.id" :file="currentFile" :submissions="records"
            :resume-draft="resumeDraft" @close="closeEditor" />
        <template v-else>
            <form class="workspace-panel pdf-forms__picker" @submit.prevent="openEditor">
                <label for="pdf-form-source">待填写 PDF</label>
                <ElSelect id="pdf-form-source" v-model="sourceId" aria-label="待填写 PDF" placeholder="选择含表单字段的 PDF" filterable>
                    <ElOption v-for="item in sources" :key="item.id" :value="item.id" :label="item.name" />
                </ElSelect>
                <ElButton type="primary" class="workspace-action" native-type="submit" :disabled="!sourceId"><WorkspaceIcon name="edit" />打开填写</ElButton>
            </form>
            <section v-if="drafts.length || draftError" class="workspace-panel pdf-forms__records" aria-labelledby="pdf-form-drafts-title">
                <div class="workspace-list-heading pdf-forms__record-heading">
                    <h2 id="pdf-form-drafts-title">我的草稿</h2>
                    <span v-if="drafts.length" class="workspace-list-count">{{ drafts.length }} 份</span>
                </div>
                <p v-if="draftError" role="alert" class="document-dialog__error">
                    {{ draftError }} <ElButton link :disabled="loading" @click="load">重试</ElButton>
                </p>
                <ul v-else>
                    <li v-for="draft in visibleDrafts" :key="draft.sourceId">
                        <div class="pdf-forms__record">
                            <strong>{{ draft.file.name }}</strong>
                            <small>保存于 {{ formatDate(draft.updatedAt) }}</small>
                        </div>
                        <ElButton type="primary" plain :disabled="loading" :aria-label="'继续填写 ' + draft.file.name"
                            @click="continueDraft(draft.file)">继续填写</ElButton>
                    </li>
                </ul>
                <ElPagination v-if="drafts.length > draftPageSize" v-model:current-page="draftPage" class="pdf-forms__pagination"
                    :page-size="draftPageSize" :total="drafts.length" layout="prev, pager, next" :pager-count="5" />
            </section>
            <section class="workspace-panel pdf-forms__records" aria-labelledby="pdf-forms-records-title">
                <div class="workspace-list-heading pdf-forms__record-heading">
                    <h2 id="pdf-forms-records-title">我的提交</h2>
                    <ElInput v-if="records.length" v-model="keyword" clearable aria-label="搜索提交文件名" placeholder="搜索提交文件名" />
                </div>
                <div v-if="records.length" class="workspace-actions pdf-forms__batch">
                    <span role="status">已选 {{ selectedIds.size }} / {{ exportLimit }} 条</span>
                    <ElButton link :disabled="exporting || loading || selectedIds.size >= exportLimit || !canSelectPage"
                        @click="selectPage">勾选本页</ElButton>
                    <ElButton link :disabled="exporting || !selectedIds.size" @click="selectedIds = new Set()">清空勾选</ElButton>
                    <ElButton :loading="exportKind === 'json'" :disabled="loading || !selectedIds.size || exporting"
                        @click="exportSelected('json')"><WorkspaceIcon name="download" />批量下载字段 JSON</ElButton>
                    <ElButton :loading="exportKind === 'xlsx'" :disabled="loading || !selectedIds.size || exporting"
                        @click="exportSelected('xlsx')"><WorkspaceIcon name="sheet" />导出 Excel 汇总</ElButton>
                </div>
                <p v-if="exportError" class="document-dialog__error" role="alert">{{ exportError }}</p>
                <p v-if="exportNotice" role="status">{{ exportNotice }}</p>
                <p v-if="fixedError" class="document-dialog__error" role="alert">{{ fixedError }}</p>
                <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
                <p v-else-if="loading" role="status">正在读取表单…</p>
                <p v-else-if="!records.length">还没有已提交的表单。</p>
                <p v-else-if="!matchingRecords.length" role="status">没有匹配的提交记录。</p>
                <ul v-else>
                    <li v-for="record in visibleRecords" :key="record.id">
                        <div class="pdf-forms__record">
                            <label class="pdf-forms__pick">
                                <input v-model="selectedIds" type="checkbox" :value="record.id"
                                    :disabled="exporting || (!selectedIds.has(record.id) && selectedIds.size >= exportLimit)"
                                    :aria-label="`勾选提交 ${record.name}`">
                                <strong>{{ record.name }}</strong>
                            </label>
                            <small>提交于 {{ formatDate(record.submittedAt) }}</small>
                        </div>
                        <div class="workspace-actions">
                            <ElButton link type="primary" class="workspace-action" @click="openPreview(record)"><WorkspaceIcon name="file" />预览 PDF</ElButton>
                            <ElButton link type="primary" class="workspace-action" @click="showFields(record)"><WorkspaceIcon name="list" />查看字段</ElButton>
                            <a class="document-dialog__link workspace-action" :href="apiUrl(`pdf-forms/${encode(record.id)}/download`)">
                                <WorkspaceIcon name="download" />下载 PDF
                            </a>
                            <ElButton link class="workspace-action" :disabled="Boolean(fixedDownloading)"
                                :loading="fixedDownloading === record.id" :aria-label="`下载固定版 PDF ${record.name}`"
                                @click="downloadFixed(record.id)">下载固定版 PDF</ElButton>
                        </div>
                    </li>
                </ul>
                <ElPagination
                    v-if="!loading && !error && matchingRecords.length > pageSize"
                    v-model:current-page="page"
                    class="pdf-forms__pagination"
                    :page-size="pageSize"
                    :total="matchingRecords.length"
                    layout="prev, pager, next"
                    :pager-count="5"
                />
            </section>
        </template>

        <ElDialog v-model="previewVisible" title="预览已填写 PDF" class="document-dialog" width="min(960px, calc(100% - 28px))" append-to-body destroy-on-close @closed="previewRecord = null">
            <p v-if="previewRecord" class="pdf-forms__preview-name">{{ previewRecord.name }}</p>
            <PortablePdfPreview v-if="previewVisible && previewRecord" :url="apiUrl(`pdf-forms/${encode(previewRecord.id)}/preview`)" />
        </ElDialog>

        <ElDialog v-model="detailsVisible" title="提交字段" class="document-dialog" width="min(620px, calc(100% - 28px))" append-to-body @close="closeFields">
            <p v-if="detailRecord" class="pdf-forms__preview-name">{{ detailRecord.name }}</p>
            <p v-if="detailsError" class="document-dialog__error" role="alert">{{ detailsError }}</p>
            <p v-else-if="detailsLoading" role="status">正在读取提交字段…</p>
            <p v-else-if="!fields.length">没有可展示的字段数据。已填写的 PDF 可在记录列表下载。</p>
            <dl v-else class="pdf-forms__fields">
                <template v-for="(field, index) in fields" :key="index">
                    <dt>{{ fieldName(field) }}</dt>
                    <dd>{{ displayValue(field.value) }}</dd>
                </template>
            </dl>
            <template v-if="fields.length" #footer>
                <ElButton @click="downloadFields('csv')">下载字段 CSV</ElButton>
                <ElButton @click="downloadFields('json')">下载字段 JSON</ElButton>
            </template>
        </ElDialog>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ElButton, ElDialog, ElInput, ElOption, ElPagination, ElSelect } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { comparisonExportName, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { downloadAttachment, saveDownload } from '@/utils/attachmentDownload.js';
import { usePdfFormFixedDownload } from '@/hooks/usePdfFormFixedDownload.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import PdfFillingPane from '@/components/editor/PdfFillingPane.vue';
import PortablePdfPreview from '@/components/document/PortablePdfPreview.vue';
import '@/assets/styles/documents.css';

/** 草稿仅展示本人有权继续填写的来源，进入填写会话后再读取字段。@author WangYunL 2026-12-19 */
defineOptions({ name: 'WorkspacePdfForms' });
const currentFile = ref(null);
const sourceId = ref('');
const resumeDraft = ref(false);
const draftEntries = ref([]);
const draftError = ref('');
const draftPage = ref(1);
const draftPageSize = 5;
const records = ref([]);
const { fixedDownloading, fixedError, downloadFixed } = usePdfFormFixedDownload();
const keyword = ref('');
const page = ref(1);
const pageSize = 10;
const exportLimit = 20;
const selectedIds = ref(new Set());
const exportKind = ref('');
const exporting = computed(() => Boolean(exportKind.value));
const exportError = ref('');
const exportNotice = ref('');
const previewVisible = ref(false);
const previewRecord = ref(null);
const sources = ref([]);
const drafts = computed(() => {
    const files = new Map(sources.value.map(file => [file.id, file]));
    return draftEntries.value.filter(entry => files.has(entry.sourceId)).map(entry => ({ ...entry, file: files.get(entry.sourceId) }));
});
const visibleDrafts = computed(() => drafts.value.slice((draftPage.value - 1) * draftPageSize, draftPage.value * draftPageSize));
const loading = ref(false);
const error = ref('');
const detailsVisible = ref(false);
const detailsLoading = ref(false);
const detailsError = ref('');
const detailRecord = ref(null);
const fields = computed(() => detailRecord.value?.fields ?? []);
let listing;
let detailRequest;
let exportRequest;

/** 在本人已提交记录中按原文件名查找，分页沿用服务端返回顺序。@author WangYunL */
const matchingRecords = computed(() => {
    const query = keyword.value.trim().toLowerCase();
    return records.value.filter(record => record.name.toLowerCase().includes(query));
});
const visibleRecords = computed(() => matchingRecords.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const canSelectPage = computed(() => visibleRecords.value.some(record => !selectedIds.value.has(record.id)));
watch(keyword, () => { page.value = 1; });
watch(() => matchingRecords.value.length, total => {
    page.value = Math.min(page.value, Math.max(1, Math.ceil(total / pageSize)));
});

/**
 * 打开本人已提交 PDF 的只读预览。
 * @param {object} record 已提交记录摘要。
 * @returns {void} 显示对应记录的预览窗口。
 * @author WangYunL 2026-12-19
 */
function openPreview(record) {
    previewRecord.value = record;
    previewVisible.value = true;
}

/**
 * 独立读取草稿摘要，便于旧部署升级期间继续使用原表单和提交列表。
 * @param {AbortSignal} signal 本轮列表加载的取消信号。
 * @returns {Promise<void>} 更新草稿摘要或展示读取异常。
 * @author WangYunL 2026-12-19
 */
async function loadDrafts(signal) {
    draftError.value = '';
    draftEntries.value = [];
    try {
        const entries = await request('pdf-forms/drafts', { signal });
        if (signal.aborted) return;
        draftEntries.value = entries;
        draftPage.value = 1;
    } catch (failure) {
        if (signal.aborted) return;
        draftEntries.value = [];
        draftError.value = message(failure, '暂时无法读取我的草稿。');
    }
}

/**
 * 刷新模板、个人草稿和提交记录，保留仍存在的提交勾选。
 * @returns {Promise<void>} 完成本轮模板与提交记录加载。
 * @author WangYunL 2026-12-19
 */
async function load() {
    listing?.abort();
    listing = new AbortController();
    const { signal } = listing;
    loading.value = true;
    error.value = '';
    void loadDrafts(signal);
    try {
        const [finished, available] = await Promise.all([request('pdf-forms', { signal }), request('pdf-forms/sources', { signal })]);
        if (signal.aborted) return;
        records.value = finished;
        sources.value = available;
        const present = new Set(finished.map(record => record.id));
        selectedIds.value = new Set([...selectedIds.value].filter(id => present.has(id)));
    } catch (failure) {
        if (!signal.aborted) error.value = message(failure, '暂时无法读取 PDF 表单。');
    } finally {
        if (!signal.aborted) loading.value = false;
    }
}

/**
 * 在导出上限内按当前页顺序追加勾选记录。
 * @returns {void} 保留已有的跨页勾选。
 * @author WangYunL 2026-12-19
 */
function selectPage() {
    for (const record of visibleRecords.value) {
        if (selectedIds.value.size >= exportLimit) break;
        selectedIds.value.add(record.id);
    }
}

/**
 * 下载服务端核对过的本人提交字段。
 * @param {'json'|'xlsx'} format 批量导出格式。
 * @returns {Promise<void>} 发起下载，失败时保留选择并提示。
 * @author WangYunL 2026-12-19
 */
async function exportSelected(format) {
    if (exporting.value || !selectedIds.value.size) return;
    const ids = [...selectedIds.value];
    exportRequest = new AbortController();
    const { signal } = exportRequest;
    exportKind.value = format;
    exportError.value = '';
    exportNotice.value = '';
    try {
        const workbook = format === 'xlsx';
        const endpoint = workbook ? 'pdf-forms/export-fields-xlsx' : 'pdf-forms/export-fields';
        const name = workbook ? 'PDF表单-提交字段汇总.xlsx' : 'PDF表单-批量提交字段.json';
        await downloadAttachment(endpoint, name, signal,
            { method: 'POST', json: { ids } });
        if (!signal.aborted) exportNotice.value = `已发起下载 · ${ids.length} 条提交记录`;
    } catch (failure) {
        if (!signal.aborted) exportError.value = message(failure, '暂时无法批量导出字段。');
    } finally {
        if (!signal.aborted) exportKind.value = '';
    }
}

/**
 * 从来源选择器进入新的填写会话，已保存的草稿允许自行选择恢复。
 * @returns {void} 打开选中的模板。
 * @author WangYunL 2026-12-19
 */
function openEditor() {
    resumeDraft.value = false;
    currentFile.value = sources.value.find(file => file.id === sourceId.value);
}

/**
 * 通过草稿入口建立新会话，请求恢复本人在该模板保存的字段。
 * @param {object} file 当前可用的表单来源。
 * @returns {void} 进入草稿续填状态。
 * @author WangYunL 2026-12-19
 */
function continueDraft(file) {
    if (loading.value || !file) return;
    resumeDraft.value = true;
    sourceId.value = file.id;
    currentFile.value = file;
}

/**
 * 退出表单，重新取得最近的草稿和提交状态。
 * @returns {void} 关闭当前填写会话。
 * @author WangYunL 2026-12-19
 */
function closeEditor() {
    currentFile.value = null;
    resumeDraft.value = false;
    void load();
}

/**
 * 按提交记录标识读取本人保存的字段。
 * @param {object} record 用户打开的提交摘要。
 * @returns {Promise<void>} 展示明细或提示读取失败。
 * @author WangYunL 2026-12-19
 */
async function showFields(record) {
    detailRequest?.abort();
    detailRequest = new AbortController();
    const { signal } = detailRequest;
    detailRecord.value = null;
    detailsVisible.value = true;
    detailsLoading.value = true;
    detailsError.value = '';
    try {
        const result = await request(`pdf-forms/${encode(record.id)}`, { signal });
        if (!signal.aborted) {
            const { id, sourceId, name, submittedAt } = record;
            detailRecord.value = { id, sourceId, name, submittedAt, fields: result.fields ?? [] };
        }
    } catch (failure) {
        if (!signal.aborted) detailsError.value = message(failure, '暂时无法读取提交字段。');
    } finally {
        if (!signal.aborted) detailsLoading.value = false;
    }
}

/**
 * 关闭字段窗口并取消尚未完成的读取。
 * @returns {void} 清理当前详情。
 * @author WangYunL 2026-12-19
 */
function closeFields() {
    detailRequest?.abort();
    detailRecord.value = null;
}

/**
 * 取得提交字段的显示名称。
 * @param {object} field 提交字段。
 * @returns {string} 字段键、名称或默认标题。
 * @author WangYunL 2026-12-19
 */
function fieldName(field) {
    return field.key || field.name || '表单字段';
}

/**
 * 导出当前提交的字段，JSON 保留原结构，CSV 输出字段清单。
 * @param {'json'|'csv'} format 单份导出的文件格式。
 * @returns {void} 发起下载。
 * @author WangYunL 2026-12-19
 */
function downloadFields(format) {
    const record = detailRecord.value;
    if (!record?.fields.length) return;
    const isCsv = format === 'csv';
    const content = isCsv ? encodeComparisonCsv([
        ['字段', '值'],
        ...record.fields.map(field => [fieldName(field), fieldValueText(field.value)])
    ]) : JSON.stringify(record, null, 2) + '\n';
    const type = isCsv ? 'text/csv;charset=utf-8' : 'application/json;charset=utf-8';
    const filename = comparisonExportName(record.name, `-提交字段.${format}`);
    saveDownload(new Blob([content], { type }), filename);
}

/**
 * 格式化详情中的值并为缺失内容提供提示。
 * @param {unknown} value 已保存的字段值。
 * @returns {string} 字段显示文本。
 * @author WangYunL 2026-12-19
 */
function displayValue(value) {
    return fieldValueText(value) || '空';
}

/**
 * 将字段值转换为展示和 CSV 共用的文本。
 * @param {unknown} value 接口返回的原始值。
 * @returns {string} 复合值使用 JSON 字符串，缺失时为空串。
 * @author WangYunL 2026-12-19
 */
function fieldValueText(value) {
    if (value == null) return '';
    if (typeof value === 'object') return JSON.stringify(value);
    return String(value);
}

onMounted(load);
onBeforeUnmount(() => { listing?.abort(); detailRequest?.abort(); exportRequest?.abort(); });
</script>

<style scoped>
/* 表单入口与提交列表分区，长名称可以在操作换行后完整显示。@author WangYunL */
.pdf-forms__picker { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: 9px; }
.pdf-forms__records { margin-top: 14px; }
.pdf-forms__record-heading { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; }
.pdf-forms__record-heading .el-input { width: min(100%, 240px); }
.pdf-forms__batch { margin-block: 8px; }
.pdf-forms__pick { display: flex; align-items: baseline; gap: 6px; }
.pdf-forms__pagination { justify-content: flex-end; margin-top: 12px; }
.pdf-forms__records > ul { list-style: none; padding: 0; margin: 8px 0 0; }
.pdf-forms__records > ul > li { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; padding: 9px 0; }
.pdf-forms__records > ul > li + li { border-top: 1px solid var(--office-line); }
.pdf-forms__record { display: grid; flex: 1; min-width: min(100%, 160px); overflow-wrap: anywhere; }
.pdf-forms__records li small { color: var(--office-muted); }
.pdf-forms__preview-name { margin: 0 0 8px; overflow-wrap: anywhere; }
.pdf-forms__fields { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 2fr); gap: 7px 12px; overflow-wrap: anywhere; }
.pdf-forms__fields dd { margin: 0; white-space: pre-wrap; }
@container workspace-page (max-width: 500px) { .pdf-forms__picker { grid-template-columns: minmax(0, 1fr); } }
</style>
