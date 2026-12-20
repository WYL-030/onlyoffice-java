<template>
    <section class="quick-csv" aria-label="CSV 表格预览" :aria-busy="loading">
        <div class="quick-csv__controls">
            <label>编码
                <select v-model="encoding" aria-label="编码">
                    <option value="UTF-8">UTF-8</option>
                    <option value="GB18030">GB18030（兼容 GBK）</option>
                    <option value="UTF-16LE">UTF-16 LE</option>
                    <option value="UTF-16BE">UTF-16 BE</option>
                </select>
            </label>
            <label>分隔符
                <select v-model="separator" aria-label="分隔符">
                    <option value="comma">逗号</option>
                    <option value="tab">制表符</option>
                    <option value="semicolon">分号</option>
                    <option value="pipe">竖线</option>
                </select>
            </label>
        </div>
        <p v-if="loading" role="status">正在读取 CSV 表格…</p>
        <div v-else-if="error" class="quick-csv__controls">
            <p class="document-dialog__error" role="alert">{{ error }}</p>
            <button type="button" @click="load">重试</button>
        </div>
        <template v-if="preview">
            <div class="quick-csv__controls">
                <label><input v-model="useHeadings" type="checkbox"> 第一条记录作为表头</label>
                <form class="quick-csv__controls" @submit.prevent="jump">
                    <label>跳到记录
                        <input v-model.number="jumpRecord" type="number" :min="firstDataRecord" :max="preview.rows" step="1"
                            aria-label="跳到记录" :disabled="preview.rows < firstDataRecord" required>
                    </label>
                    <button type="submit" :disabled="!validJump">定位</button>
                </form>
            </div>
            <form class="quick-csv__controls" role="search" aria-label="跨页查找 CSV" @submit.prevent="search">
                <input v-model="keyword" type="search" maxlength="160" aria-label="查找 CSV 内容" placeholder="查找 CSV 内容">
                <select v-model.number="searchColumn" aria-label="查找列">
                    <option :value="0">全部列</option>
                    <option v-for="column in preview.columns" :key="column" :value="column">{{ columnLabel(column) }}</option>
                </select>
                <button type="submit" :disabled="!keyword.trim() || searching">查找</button>
                <button v-if="matches?.length" type="button" :disabled="matchIndex === 0" @click="moveMatch(-1)">上一匹配</button>
                <button v-if="matches?.length" type="button" :disabled="matchIndex === matches.length - 1" @click="moveMatch(1)">下一匹配</button>
                <button v-if="matches?.length" type="button" :disabled="exporting || !searchRevision" @click="exportMatches">
                    {{ exporting ? '正在生成 Excel…' : '下载命中记录 Excel' }}
                </button>
                <button v-if="matches?.length && searchRevision" type="button" :aria-expanded="copying" @click="copying = !copying">
                    {{ copying ? '收起复制设置' : '复制命中记录' }}
                </button>
            </form>
            <CsvMatchClipboard v-if="copying && matches?.length && searchRevision" :file-id="fileId"
                :options="searchParameters()" :revision="searchRevision" :count="matches.length" :columns="preview.columns" />
            <p v-if="searchError" class="document-dialog__error" role="alert">{{ searchError }}</p>
            <p v-else-if="matches" role="status">{{ matches.length ? `第 ${matchIndex + 1} / ${matches.length} 个匹配 · 第 ${matches[matchIndex]} 条记录` : '没有匹配的记录。' }}</p>
        </template>
        <CsvDuplicateCheck v-if="layout" :key="layout.revision" :file-id="fileId" :revision="layout.revision"
            :encoding="encoding" :separator="separator" :headings="useHeadings" :columns="layout.columns"
            :heading-labels="layout.headings" :loading="loading" @locate="locateDuplicate" />
        <template v-if="preview">
            <p v-if="shownRows.length" role="status">第 {{ firstRow + rowOffset }}–{{ lastRow }} 条 · 共 {{ preview.rows }} 条 · {{ preview.columns }} 列</p>
            <p v-else role="status">这份 CSV 只有表头。</p>
            <div ref="dataTable" class="quick-csv__table" tabindex="0" role="region" aria-label="CSV 数据表">
                <table>
                    <thead>
                        <tr>
                            <th scope="col">记录</th>
                            <th v-for="column in preview.columns" :key="column" scope="col">
                                {{ columnLabel(column) }}
                            </th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="(row, offset) in shownRows" :key="offset" :data-record="firstRow + rowOffset + offset"
                            :aria-current="firstRow + rowOffset + offset === locatedRecord ? 'true' : undefined"
                            :tabindex="firstRow + rowOffset + offset === locatedRecord ? -1 : undefined">
                            <th scope="row">{{ firstRow + rowOffset + offset }}</th>
                            <td v-for="column in preview.columns" :key="column">{{ row[column - 1] }}</td>
                        </tr>
                    </tbody>
                </table>
            </div>
        </template>
        <div v-if="firstRow > 1 || preview?.rows > pageSize" class="quick-csv__controls" role="group" aria-label="CSV 表格分页">
            <button type="button" :disabled="loading || firstRow === 1" @click="selectPage(Math.max(1, firstRow - pageSize))">上一组</button>
            <button type="button" :disabled="loading || !preview || lastRow >= preview.rows" @click="selectPage(lastRow + 1)">下一组</button>
        </div>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import CsvDuplicateCheck from './CsvDuplicateCheck.vue';
import CsvMatchClipboard from './CsvMatchClipboard.vue';

/** 预览、复制、查重和记录定位使用同一份 CSV 分列设置。@author WangYunL 2026-12-20 */
const props = defineProps({ fileId: { type: String, required: true } });
const encoding = ref('UTF-8');
const separator = ref('comma');
const firstRow = ref(1);
const preview = shallowRef(null);
const layout = shallowRef(null);
const pageSize = computed(() => preview.value?.pageSize ?? 30);
const useHeadings = ref(false);
const firstDataRecord = computed(() => useHeadings.value ? 2 : 1);
const rowOffset = computed(() => useHeadings.value && firstRow.value === 1 ? 1 : 0);
const shownRows = computed(() => preview.value?.sample.slice(rowOffset.value) || []);
const jumpRecord = ref(1);
const locatedRecord = ref(0);
const dataTable = ref(null);
const keyword = ref('');
const searchColumn = ref(0);
const searching = ref(false);
const searchError = ref('');
const matches = shallowRef(null);
const searchRevision = ref('');
const exporting = ref(false);
const copying = ref(false);
const matchIndex = ref(0);
const lastRow = computed(() => firstRow.value + (preview.value?.sample.length || 0) - 1);
const validJump = computed(() => Number.isInteger(jumpRecord.value) && jumpRecord.value >= firstDataRecord.value
    && jumpRecord.value <= (preview.value?.rows || 0));
const loading = ref(false);
const error = ref('');
let transfer;
let searchTransfer;
let exportTransfer;

/**
 * 根据表头选项显示列名，缺少标题时使用列号。
 * @param {number} column 从 1 起算的列号。
 * @returns {string} 可显示的列名称。
 * @author WangYunL 2026-12-19
 */
function columnLabel(column) {
    return (useHeadings.value && preview.value?.headings?.[column - 1]) || `第 ${column} 列`;
}

/**
 * 按当前编码和分隔符读取记录页。翻组期间保留查重面板，版本变化时撤销旧定位。
 * @returns {Promise<void>} 更新记录页、列信息和来源版本，或显示错误。
 * @author WangYunL 2026-12-19
 */
async function load() {
    transfer?.abort();
    const current = new AbortController();
    transfer = current;
    loading.value = true;
    error.value = '';
    preview.value = null;
    const query = new URLSearchParams({ encoding: encoding.value, separator: separator.value, firstRow: String(firstRow.value) });
    try {
        const { result, headers } = await request(`documents/${encode(props.fileId)}/quick-preview/csv?${query}`,
            { signal: current.signal, includeHeaders: true });
        if (current.signal.aborted) return;
        const revision = headers.get('X-Office-CSV-Revision') || '';
        if (layout.value && layout.value.revision !== revision) {
            resetSearch();
            locatedRecord.value = 0;
            searchColumn.value = 0;
            searchError.value = 'CSV 已更新，请按新内容重新查找或查重。';
        }
        layout.value = { revision, columns: result.columns, headings: result.headings };
        preview.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            layout.value = null;
            error.value = message(failure, '暂时无法预览 CSV，请核对编码和分隔符。');
        }
    } finally {
        if (transfer === current) loading.value = false;
    }
}

/**
 * 切换到一组记录并清除单行定位。
 * @param {number} start 目标组首条记录号。
 * @returns {void} 更新分页起点与跳转输入。
 * @author WangYunL 2026-12-19
 */
function selectPage(start) {
    locatedRecord.value = 0;
    jumpRecord.value = start;
    firstRow.value = start;
}

/**
 * 校验手工输入并定位到记录所在的固定分组。
 * @returns {void} 有效时跳转。
 * @author WangYunL 2026-12-19
 */
function jump() {
    if (!validJump.value) return;
    jumpTo(jumpRecord.value);
}

/**
 * 将源逻辑记录号换算成表格页码。
 * @param {number} record 从 1 起算的逻辑记录号。
 * @returns {void} 更新选中行和分组起点。
 * @author WangYunL 2026-12-19
 */
function jumpTo(record) {
    jumpRecord.value = record;
    locatedRecord.value = record;
    firstRow.value = Math.floor((record - 1) / pageSize.value) * pageSize.value + 1;
}

/**
 * 从查重结果返回源表；中止尚在等待的文字查找，避免旧响应覆盖新定位。
 * @param {number} record 首次出现或后续重复的源记录号。
 * @returns {void} 导航到相应记录。
 * @author WangYunL 2026-12-19
 */
function locateDuplicate(record) {
    if (loading.value || !preview.value || record < firstDataRecord.value || record > preview.value.rows) return;
    if (searching.value) resetSearch();
    jumpTo(record);
    dataTable.value?.scrollIntoView({ block: 'nearest' });
}

/**
 * 取消上一轮文字查找及导出，同时关闭过期的复制面板。
 * @returns {void} 重置查找结果和请求状态。
 * @author WangYunL 2026-12-20
 */
function resetSearch() {
    copying.value = false;
    searchTransfer?.abort();
    searchTransfer = undefined;
    searching.value = false;
    exportTransfer?.abort();
    exportTransfer = undefined;
    exporting.value = false;
    searchRevision.value = '';
    matches.value = null;
    matchIndex.value = 0;
    searchError.value = '';
}

/**
 * 汇集查找与导出共用的条件。
 * @returns {object} 分列参数、表头设置、查找列和关键词。
 * @author WangYunL 2026-12-19
 */
function searchParameters() {
    return { query: keyword.value, column: searchColumn.value, headings: useHeadings.value,
        encoding: encoding.value, separator: separator.value };
}

/**
 * 在整份 CSV 中按指定列或所有列查找文字。
 * @returns {Promise<void>} 显示命中记录并跳转至首条。
 * @author WangYunL 2026-12-19
 */
async function search() {
    if (!keyword.value.trim() || searching.value || !preview.value) return;
    resetSearch();
    const current = new AbortController();
    searchTransfer = current;
    searching.value = true;
    try {
        const { result: records, headers } = await request(`documents/${encode(props.fileId)}/quick-preview/csv/search`, {
            method: 'POST', signal: current.signal, includeHeaders: true, json: searchParameters()
        });
        if (current.signal.aborted) return;
        searchRevision.value = headers.get('X-Office-CSV-Revision') || '';
        matches.value = records;
        if (records.length) jumpTo(records[0]);
    } catch (failure) {
        if (!current.signal.aborted) searchError.value = message(failure, '暂时无法查找 CSV 内容。');
    } finally {
        if (searchTransfer === current) searching.value = false;
    }
}

/**
 * 使用最近一次查找对应的版本及分列条件导出所有命中记录。
 * @returns {Promise<void>} 启动下载或显示错误。
 * @author WangYunL 2026-12-19
 */
async function exportMatches() {
    if (exporting.value || !searchRevision.value || !matches.value?.length) return;
    const current = new AbortController();
    exportTransfer = current;
    exporting.value = true;
    searchError.value = '';
    try {
        await downloadAttachment(`documents/${encode(props.fileId)}/quick-preview/csv/search/xlsx`,
            'CSV-命中记录.xlsx', current.signal, {
                method: 'POST', json: { ...searchParameters(), expectedRevision: searchRevision.value }
            });
    } catch (failure) {
        if (!current.signal.aborted) searchError.value = message(failure, '暂时无法导出命中记录。');
    } finally {
        if (exportTransfer === current) {
            exportTransfer = undefined;
            exporting.value = false;
        }
    }
}

/**
 * 在查找结果间移动并定位到源记录。
 * @param {number} direction 上一项为 -1，下一项为 1。
 * @returns {void} 更新匹配位置。
 * @author WangYunL 2026-12-19
 */
function moveMatch(direction) {
    matchIndex.value += direction;
    jumpTo(matches.value[matchIndex.value]);
}

watch([preview, locatedRecord], () => {
    if (!preview.value || !locatedRecord.value) return;
    const table = dataTable.value;
    const row = table?.querySelector(`[data-record="${locatedRecord.value}"]`);
    if (!row) return;
    table.scrollTop += row.getBoundingClientRect().top - table.getBoundingClientRect().top - table.clientHeight / 2;
    row.focus({ preventScroll: true });
}, { flush: 'post' });

watch([encoding, separator], () => {
    layout.value = null;
    searchColumn.value = 0;
    if (firstRow.value === 1) void load();
    selectPage(1);
});
watch(firstRow, load);
watch(useHeadings, enabled => { if (enabled && locatedRecord.value === 1) locatedRecord.value = 0; });
watch([keyword, searchColumn, useHeadings, encoding, separator], resetSearch, { flush: 'sync' });
onMounted(load);
onBeforeUnmount(() => {
    transfer?.abort();
    resetSearch();
});
</script>

<style scoped>
/* 固定表头和记录号，宽表仅在数据窗格内滚动。@author WangYunL */
.quick-csv { display: grid; gap: 8px; min-width: 0; }
.quick-csv p { margin: 0; }
.quick-csv__controls { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.quick-csv__controls :is(select, button, input[type='number'], input[type='search']) { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.quick-csv__controls input[type='number'] { width: 6em; }
.quick-csv__controls button:disabled { opacity: .55; }
.quick-csv__table { max-height: 55dvh; overflow: auto; border: 1px solid var(--office-line); }
.quick-csv table { border-collapse: separate; border-spacing: 0; min-width: 100%; }
.quick-csv :is(td, th) { padding: 7px; border-inline-end: 1px solid var(--office-line); border-bottom: 1px solid var(--office-line); text-align: start; }
.quick-csv td { min-width: 95px; max-width: 240px; white-space: pre-wrap; overflow-wrap: anywhere; }
.quick-csv th { background: var(--office-table-head); white-space: nowrap; }
.quick-csv thead th { position: sticky; top: 0; z-index: 1; }
.quick-csv tbody th, .quick-csv thead th:first-child { position: sticky; inset-inline-start: 0; }
.quick-csv thead th:first-child { z-index: 2; }
.quick-csv tr[aria-current='true'] :is(th, td) { background: var(--office-accent-soft); }
</style>
