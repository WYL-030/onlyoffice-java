<template>
    <ElDialog v-model="visible" title="清理空格" class="document-dialog" width="min(830px, calc(100% - 24px))"
        top="clamp(10px, 5dvh, 44px)" append-to-body destroy-on-close @close="reset">
        <div v-if="source" class="trim-spaces">
            <strong>{{ source.file.name }}</strong>
            <form class="trim-spaces__options" @submit.prevent="execute(false)">
                <label>工作表
                    <select v-model.number="sheet" :disabled="stale || saving" @change="changeSheet">
                        <option v-for="(entry, index) in source.sheets" :key="index" :value="index" :disabled="!entry.worksheet">
                            {{ entry.name }}{{ entry.visibility === 'VISIBLE' ? '' : '（隐藏）' }}
                        </option>
                    </select>
                </label>
                <label>单元格范围
                    <input v-model.trim="range" maxlength="24" placeholder="例如 A1:D200" :disabled="stale || saving" @input="reset">
                </label>
                <label>清理方式
                    <select v-model="mode" :disabled="stale || saving" @change="reset">
                        <option value="edges">只清理首尾空格</option>
                        <option value="compact">同时合并连续空格</option>
                    </select>
                </label>
                <ElButton type="primary" native-type="submit" :loading="loading" :disabled="!range || stale || saving">预览变化</ElButton>
                <div class="trim-spaces__row">
                    <label><input v-model="header" type="checkbox" :disabled="stale || saving" @change="reset"> 首行为表头，跳过该行</label>
                    <label><input v-model="wideSpaces" type="checkbox" :disabled="stale || saving" @change="reset"> 同时清理全角和不换行空格</label>
                </div>
            </form>
            <p v-if="!report" class="form-help">只处理范围内的普通文本，包括隐藏行列。保留公式、数字、富文本和纯空白单元格。生成的副本不会覆盖原件。</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <p v-if="notice" role="status" class="form-help">{{ notice }}</p>
            <template v-if="report">
                <div class="trim-spaces__summary" role="status">
                    <strong>可清理 {{ changes.length }} 格</strong>
                    <span>已检查文本 {{ report.checked }} 格</span>
                    <span>保留公式及结果 {{ report.formulas }} 格、纯空白 {{ report.blank }} 格、其他特殊内容 {{ report.unsupported }} 格</span>
                </div>
                <template v-if="changes.length">
                    <div class="trim-spaces__row trim-spaces__selection">
                        <select v-model="column" aria-label="按列筛选">
                            <option value="">全部列</option>
                            <option v-for="key in columns" :key="key" :value="key">{{ key }} 列</option>
                        </select>
                        <ElInput v-model="query" clearable maxlength="120" placeholder="搜索位置或文本" aria-label="搜索位置或文本" />
                        <ElButton link type="primary" :disabled="saving || stale || !canAppend" @click="selectMatches">勾选全部匹配项</ElButton>
                        <ElButton link :disabled="saving || stale || !selected.size" @click="clearSelection">清空勾选</ElButton>
                        <label><input v-model="showSpaces" type="checkbox"> 显示空格标记</label>
                    </div>
                    <div v-if="outsideCount" class="trim-spaces__row trim-spaces__outside" role="status">
                        <span>已选的 {{ outsideCount }} 格不在当前筛选结果中，下载时仍会包含。</span>
                        <ElButton link type="primary" :disabled="!filtered.length || saving || stale" @click="onlyMatches">仅选匹配项</ElButton>
                    </div>
                    <p v-if="showSpaces" class="form-help">· 普通空格，□ 全角空格，◇ 不换行空格。标记只用于预览。</p>
                    <div v-if="filtered.length" ref="scroll" class="trim-spaces__table">
                        <table aria-label="单元格清理前后对照">
                            <thead><tr><th scope="col">位置</th><th scope="col">清理前</th><th scope="col">清理后</th></tr></thead>
                            <tbody>
                                <tr v-for="row in visibleRows" :key="row.address" :class="{ 'is-selected': selected.has(row.address) }">
                                    <th scope="row">
                                        <label><input v-model="selected" :value="row.address" :aria-label="'选择 ' + row.address"
                                            type="checkbox" :disabled="saving || stale" @change="notice = ''"> {{ row.address }}</label>
                                    </th>
                                    <td><div>{{ display(row.before) }}</div></td>
                                    <td><div>{{ display(row.after) }}</div></td>
                                </tr>
                            </tbody>
                        </table>
                    </div>
                    <p v-else class="form-help">没有匹配的变化，已勾选的其他位置仍会保留。</p>
                    <div class="trim-spaces__row trim-spaces__paging">
                        <span role="status">匹配 {{ filtered.length }} 格 · 已选 {{ selected.size }} / {{ changes.length }} 格</span>
                        <ElPagination v-if="filtered.length > pageSize" v-model:current-page="page" size="small"
                            layout="prev, pager, next" :pager-count="5" :page-size="pageSize" :total="filtered.length" />
                    </div>
                </template>
                <p v-else class="form-help">此范围内没有需要清理的普通文本。请检查范围、表头和清理方式。</p>
            </template>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ saving ? '取消下载' : '关闭' }}</ElButton>
                <ElButton v-if="changes.length" :disabled="!selected.size || saving || stale" @click="exportDetails">导出所选明细 CSV</ElButton>
                <ElButton v-if="changes.length" type="primary" :loading="saving" :disabled="!selected.size || stale"
                    @click="execute(true)">清理 {{ selected.size }} 格并下载副本</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElInput, ElPagination } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { downloadAttachment, saveDownload } from '@/utils/attachmentDownload.js';

/** 预览和下载使用同一工作簿版本与清理规则，下载仅提交已选坐标。@author WangYunL 2026-12-20 */
const emit = defineEmits(['stale']);
const visible = ref(false);
const source = shallowRef(null);
const sheet = ref(0);
const range = ref('');
const mode = ref('edges');
const header = ref(true);
const wideSpaces = ref(true);
const showSpaces = ref(true);
const report = shallowRef(null);
const selected = ref(new Set());
const query = ref('');
const column = ref('');
const page = ref(1);
const pageSize = 12;
const scroll = ref(null);
const stale = ref(false);
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const marks = { ' ': '·', '\u3000': '□', '\u00a0': '◇' };
const changes = computed(() => report.value?.changes || []);
const columns = computed(() => [...new Set(changes.value.map(row => row.address.replace(/\d+$/u, '')))]
    .sort((a, b) => a.length - b.length || a.localeCompare(b)));
const filtered = computed(() => {
    const term = query.value.trim().toLowerCase();
    const rows = column.value ? changes.value.filter(row => row.address.replace(/\d+$/u, '') === column.value) : changes.value;
    return term ? rows.filter(row => [row.address, row.before, row.after].some(value => value.toLowerCase().includes(term))) : rows;
});
const visibleRows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const canAppend = computed(() => filtered.value.some(row => !selected.value.has(row.address)));
const chosen = computed(() => changes.value.filter(row => selected.value.has(row.address)));
// 预览默认全选，缩小筛选时明确提示仍会随副本和明细一起导出的其他位置。@author WangYunL 2026-12-20
const outsideCount = computed(() => selected.value.size - filtered.value.filter(row => selected.value.has(row.address)).length);
watch([query, column], () => { page.value = 1; });
watch([page, query, column], () => { if (scroll.value) scroll.value.scrollTop = 0; });

/**
 * 用可见字符说明不同空格，保留换行和制表符，不修改服务器返回的内容。
 * @param {string} text 清理前或清理后的真实文本。
 * @returns {string} 本次预览显示值。
 * @author WangYunL 2026-12-20
 */
function display(text) {
    return showSpaces.value ? text.replace(/[ \u00a0\u3000]/gu, space => marks[space]) : text;
}

/**
 * 中止上次请求，条件变化后清除选中项和过期的预览数据。
 * @returns {void} 重置本次预览与下载状态。
 * @author WangYunL 2026-12-20
 */
function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = saving.value = false;
    error.value = notice.value = query.value = '';
    column.value = '';
    page.value = 1;
    report.value = null;
    selected.value = new Set();
}

/**
 * 切换到原工作簿中的另一张普通工作表，填入该表的已用范围。
 * @returns {void} 清空原选区并更新范围。
 * @author WangYunL 2026-12-20
 */
function changeSheet() {
    reset();
    range.value = source.value.sheets[sheet.value].range || '';
}

/**
 * 打开当前结构检查的空格清理弹窗。
 * @param {object} file 文件库来源。
 * @param {object[]} sheets 按原始顺序排列的工作表信息。
 * @param {number} index 当前工作表序号。
 * @param {string} revision 结构检查对应的文件版本。
 * @returns {void} 显示预览设置。
 * @author WangYunL 2026-12-20
 */
function show(file, sheets, index, revision) {
    source.value = { file, sheets, revision };
    sheet.value = index;
    mode.value = 'edges';
    header.value = wideSpaces.value = showSpaces.value = true;
    stale.value = false;
    changeSheet();
    visible.value = true;
}

/**
 * 将所有分页中匹配的变化加入勾选，保留其它搜索条件下的已选地址。
 * @returns {void} 更新勾选范围。
 * @author WangYunL 2026-12-20
 */
function selectMatches() {
    selected.value = new Set([...selected.value, ...filtered.value.map(row => row.address)]);
    notice.value = '';
}

/**
 * 将勾选范围替换为当前筛选结果，不保留其他列或搜索词下的选中项。
 * @returns {void} 更新全部分页的选择。
 * @author WangYunL 2026-12-20
 */
function onlyMatches() {
    selected.value = new Set(filtered.value.map(row => row.address));
    notice.value = '';
}

/**
 * 清空整份预览的勾选，保留搜索条件。
 * @returns {void} 更新勾选及下载提示。
 * @author WangYunL 2026-12-20
 */
function clearSelection() {
    selected.value = new Set();
    notice.value = '';
}

/**
 * 使用同一检查版本提交预览或下载，忽略已关闭弹窗的迟到响应。
 * @param {boolean} copy 是否下载已确认的工作簿副本。
 * @returns {Promise<void>} 更新对应的预览、下载提示或版本冲突状态。
 * @author WangYunL 2026-12-20
 */
async function execute(copy) {
    if (loading.value || saving.value || stale.value || !range.value || (copy && !chosen.value.length)) return;
    if (!copy) reset();
    const task = new AbortController();
    operation = task;
    error.value = notice.value = '';
    saving.value = copy;
    loading.value = !copy;
    const { file, revision } = source.value;
    const endpoint = 'documents/' + encode(file.id) + '/workbook-structure/trim-spaces-';
    const json = { sheet: sheet.value, range: range.value, mode: mode.value, header: header.value, wideSpaces: wideSpaces.value, revision };
    try {
        if (copy) {
            json.selected = chosen.value.map(row => row.address);
            await downloadAttachment(endpoint + 'copy', comparisonExportName(file.name, '-清理空格副本.xlsx'), task.signal, { method: 'POST', json });
            if (!task.signal.aborted) notice.value = '已发起清理副本下载，原工作簿保持不变。';
        } else {
            const result = await request(endpoint + 'preview', { method: 'POST', signal: task.signal, json });
            if (task.signal.aborted) return;
            report.value = result;
            onlyMatches();
        }
    } catch (failure) {
        if (task.signal.aborted) return;
        stale.value = failure?.status === 409;
        if (stale.value) emit('stale');
        error.value = stale.value ? '工作簿已变更，请关闭此窗口并重新读取工作簿结构。' : message(failure, '暂时无法清理空格，请重试。');
    } finally {
        if (operation === task) {
            loading.value = saving.value = false;
            operation = undefined;
        }
    }
}

/**
 * 按预览原顺序导出所选真实文本，复用 CSV 的引号、换行和公式文本保护。
 * @returns {void} 下载勾选明细，界面空格标记不会写入文件。
 * @author WangYunL 2026-12-20
 */
function exportDetails() {
    if (!chosen.value.length || saving.value || stale.value) return;
    const { sheet: sheetName, range: addressRange } = report.value;
    const rows = chosen.value.map(row => [sheetName, addressRange, row.address, row.before, row.after]);
    const csv = encodeComparisonCsv([['工作表', '范围', '位置', '清理前', '清理后'], ...rows]);
    saveDownload(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(source.value.file.name, '-空格清理明细.csv'));
}

defineExpose({ show });
onBeforeUnmount(reset);
</script>

<style scoped>
/* 长文本保留换行，首列与勾选框对齐，移动端操作栏允许换行。@author WangYunL 2026-12-20 */
.trim-spaces { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; overflow-wrap: anywhere; }
.trim-spaces p { margin: 0; }
.trim-spaces__options { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, .75fr) minmax(0, 1fr) auto; align-items: end; gap: 10px 12px; }
.trim-spaces__options > label { display: grid; grid-template-columns: minmax(0, 1fr); gap: 5px; }
.trim-spaces__options > label input, .trim-spaces select { min-width: 0; height: 36px; padding: 6px 8px; border-radius: 6px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); }
.trim-spaces__row, .trim-spaces__summary { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 18px; grid-column: 1 / -1; }
.trim-spaces input[type=checkbox] { accent-color: var(--office-accent); margin: 0; }
.trim-spaces__summary { background: var(--office-table-head); padding: 10px 12px; font-size: 13px; border-radius: 8px; }
.trim-spaces__summary strong { color: var(--office-accent); font-size: 15px; }
.trim-spaces__outside { padding: 8px 10px; background: var(--office-accent-soft); border-left: 3px solid var(--office-accent); }
.trim-spaces__selection .el-input { flex: 1 1 175px; max-width: 260px; }
.trim-spaces__selection :deep(.el-button) { margin: 0; }
.trim-spaces__paging { justify-content: space-between; font-size: 13px; }
.trim-spaces__paging :deep(.el-pagination) { flex-wrap: wrap; }
.trim-spaces__table { max-height: min(38dvh, 360px); overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.trim-spaces table { table-layout: fixed; width: 100%; border-collapse: separate; border-spacing: 0; text-align: left; }
.trim-spaces :is(th, td) { padding: 8px 10px; vertical-align: top; }
.trim-spaces thead th { position: sticky; top: 0; background: var(--office-table-head); }
.trim-spaces th:first-child { width: 110px; }
.trim-spaces tbody th { font-weight: 500; }
.trim-spaces tbody :is(th, td) { border-top: 1px solid var(--office-line); }
.trim-spaces tbody td > div { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 105px; overflow: auto; }
.trim-spaces .is-selected td:last-child { color: color-mix(in srgb, var(--office-success) 40%, var(--office-ink)); }
@media (max-width: 660px) {
    .trim-spaces__options { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
    .trim-spaces__options > label:nth-child(3) { grid-column: 1 / -1; }
    .trim-spaces__options > .el-button { grid-column: 1 / -1; order: 1; }
    .trim-spaces :is(th, td) { padding: 7px 5px; }
    .trim-spaces th:first-child { width: 75px; }
}
</style>
