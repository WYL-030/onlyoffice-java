<template>
    <details v-if="width" class="csv-duplicates" @toggle="toggle">
        <summary>按列查重</summary>
        <div class="csv-duplicates__controls">
            <span>已选 {{ selected.length }} / {{ width }} 列</span>
            <button type="button" :disabled="loading || selected.length === width" @click="selectAll">全选列</button>
            <button type="button" :disabled="loading || !selected.length" @click="selected = []">清空选择</button>
            <button type="button" :disabled="busy || !selected.length" @click="check">{{ action === 'check' ? '正在查重…' : '开始查重' }}</button>
        </div>
        <div class="csv-duplicates__columns" role="group" aria-label="CSV 查重列">
            <label v-for="column in width" :key="column">
                <input v-model="selected" type="checkbox" :value="column" :disabled="loading">
                <span>第 {{ column }} 列<template v-if="headings && labels[column - 1]"> · {{ labels[column - 1] }}</template></span>
            </label>
        </div>
        <p class="form-help">按所选列的原文精确匹配，任一所选列为空白时跳过该条记录。</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <p role="status">检查 {{ report.checked }} 条 · 跳过 {{ report.skipped }} 条 ·
                {{ report.groups }} 组重复 · {{ report.duplicates.length }} 条重复记录（不含组首）</p>
            <p v-if="!report.duplicates.length" class="form-help">{{ report.checked ? '没有重复记录。' : '没有符合查重条件的记录。' }}</p>
            <template v-else>
                <div class="csv-duplicates__controls">
                    <button type="button" :disabled="busy" @click="download('duplicates')">
                        {{ action === 'duplicates' ? '正在生成 Excel…' : '下载重复记录 Excel' }}
                    </button>
                    <button type="button" :disabled="busy" @click="download('unique')">
                        {{ action === 'unique' ? '正在生成 Excel…' : '下载去重结果 Excel' }}
                    </button>
                </div>
                <p class="form-help">重复记录包含每组首条。去重结果保留每组首条和跳过的记录。</p>
                <div class="csv-duplicates__table" role="region" aria-label="CSV 查重结果" tabindex="0">
                    <table>
                        <thead><tr><th scope="col">查重列内容</th><th scope="col">首次记录</th><th scope="col">重复记录</th></tr></thead>
                        <tbody>
                            <tr v-for="item in rows" :key="item.row">
                                <td class="csv-duplicates__key">
                                    <span v-for="(value, index) in item.keyPreview" :key="index">{{ value }}</span>
                                    <small v-if="report.parameters.columns.length > item.keyPreview.length">
                                        另有 {{ report.parameters.columns.length - item.keyPreview.length }} 列
                                    </small>
                                </td>
                                <td><button type="button" :aria-label="'定位首次记录 ' + item.first" :disabled="loading"
                                    @click="emit('locate', item.first)">{{ item.first }}</button></td>
                                <td><button type="button" :aria-label="'定位重复记录 ' + item.row" :disabled="loading"
                                    @click="emit('locate', item.row)">{{ item.row }}</button></td>
                            </tr>
                        </tbody>
                    </table>
                </div>
                <div v-if="pageCount > 1" class="csv-duplicates__controls" role="group" aria-label="CSV 查重结果分页">
                    <button type="button" :disabled="loading || page === 1" @click="page--">上一页</button>
                    <span role="status">第 {{ page }} / {{ pageCount }} 页</span>
                    <button type="button" :disabled="loading || page === pageCount" @click="page++">下一页</button>
                </div>
            </template>
        </template>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 查重清单使用源记录序号，翻组定位与查重结果分页相互独立。@author WangYunL @date 2026-12-19 */
const props = defineProps({
    fileId: { type: String, required: true },
    encoding: { type: String, required: true },
    separator: { type: String, required: true },
    headings: Boolean,
    columns: { type: Number, required: true },
    headingLabels: { type: Array, default: () => [] },
    loading: Boolean,
    revision: { type: String, default: '' }
});
const emit = defineEmits(['locate']);
const pageSize = 12;
const width = ref(0);
const labels = shallowRef([]);
const selected = ref([]);
const action = ref('');
const error = ref('');
const report = shallowRef(null);
const page = ref(1);
const pageCount = computed(() => Math.ceil((report.value?.duplicates.length ?? 0) / pageSize));
const rows = computed(() => report.value?.duplicates.slice((page.value - 1) * pageSize, page.value * pageSize) ?? []);
const busy = computed(() => props.loading || Boolean(action.value));
const endpoint = computed(() => `documents/${encode(props.fileId)}/quick-preview/csv/duplicates`);
const staleMessage = 'CSV 保存版本已变化，请刷新表格后重新查重。';
let operation;

/**
 * 取消面板正在进行的查重或下载。
 * @returns {void} 中止请求并解除操作状态。
 * @author WangYunL
 * @date 2026-12-19
 */
function cancel() {
    operation?.abort();
    operation = undefined;
    action.value = '';
}

/**
 * 收起面板时取消未完成的请求，保留已完成的核对结果。
 * @param {Event} event 详情面板展开状态事件。
 * @returns {void} 依据展开状态控制请求。
 * @author WangYunL
 * @date 2026-12-19
 */
function toggle(event) {
    if (!event.currentTarget.open) cancel();
}

/**
 * 使旧条件下的定位、分页与导出结果失效。
 * @returns {void} 清除已保存的查重结果和提示。
 * @author WangYunL
 * @date 2026-12-19
 */
function reset() {
    cancel();
    report.value = null;
    error.value = '';
    page.value = 1;
}

/**
 * 按原始列序号选取全部查重列。
 * @returns {void} 替换已选列。
 * @author WangYunL
 * @date 2026-12-19
 */
function selectAll() {
    selected.value = Array.from({ length: width.value }, (_, index) => index + 1);
}

/**
 * 核对当前版本的全部记录，按源列次序固定本次查重和导出条件。
 * @returns {Promise<void>} 返回后显示重复组、跳过数量和可定位的记录号。
 * @author WangYunL
 * @date 2026-12-19
 */
async function check() {
    if (busy.value || !selected.value.length) return;
    reset();
    const current = new AbortController();
    operation = current;
    action.value = 'check';
    const parameters = {
        encoding: props.encoding, separator: props.separator, headings: props.headings,
        columns: [...selected.value].sort((left, right) => left - right)
    };
    try {
        const { result, headers } = await request(endpoint.value, {
            method: 'POST', json: parameters, includeHeaders: true, signal: current.signal
        });
        if (current.signal.aborted) return;
        const expectedRevision = headers.get('X-Office-CSV-Revision');
        if (!expectedRevision || (props.revision && expectedRevision !== props.revision)) {
            error.value = staleMessage;
            return;
        }
        report.value = { ...result, parameters, expectedRevision };
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法核对重复记录。');
    } finally {
        if (operation === current) cancel();
    }
}

/**
 * 导出与查重结果一致的全量记录，保存版本冲突时移除旧定位入口。
 * @param {'duplicates'|'unique'} mode 导出重复组或去重后的记录。
 * @returns {Promise<void>} 下载 Excel，失败时在面板内显示提示。
 * @author WangYunL
 * @date 2026-12-19
 */
async function download(mode) {
    if (busy.value || !report.value?.duplicates.length) return;
    const current = new AbortController();
    operation = current;
    action.value = mode;
    error.value = '';
    const { parameters, expectedRevision } = report.value;
    const filename = mode === 'duplicates' ? 'CSV-重复记录.xlsx' : 'CSV-去重结果.xlsx';
    try {
        await downloadAttachment(endpoint.value + '/xlsx', filename, current.signal, {
            method: 'POST', json: { ...parameters, expectedRevision, mode }
        });
    } catch (failure) {
        if (current.signal.aborted) return;
        if (failure?.status === 409) {
            report.value = null;
            error.value = staleMessage;
        } else {
            error.value = message(failure, '暂时无法下载 Excel。');
        }
    } finally {
        if (operation === current) cancel();
    }
}

// 父表读取下一组时可能暂时清空列信息，等当页加载结束再核对宽度。@author WangYunL @date 2026-12-19
watch([() => props.loading, () => props.columns, () => props.headingLabels], ([loading, columns, headings]) => {
    if (loading) return;
    if (columns !== width.value) {
        width.value = columns;
        selected.value = columns ? [1] : [];
    }
    labels.value = headings;
}, { immediate: true });
watch([() => props.fileId, () => props.encoding, () => props.separator, () => props.revision], () => {
    selected.value = width.value ? [1] : [];
}, { flush: 'sync' });
watch([selected, () => props.headings], reset, { flush: 'sync' });
onBeforeUnmount(cancel);
</script>

<style scoped>
.csv-duplicates { min-width: 0; padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.csv-duplicates summary { cursor: pointer; width: fit-content; }
.csv-duplicates p, .csv-duplicates__controls, .csv-duplicates__columns, .csv-duplicates__table { margin: 8px 0 0; }
.csv-duplicates__controls { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.csv-duplicates__controls button { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 5px;
    color: var(--office-ink); background: var(--office-surface); }
.csv-duplicates button:disabled { opacity: .55; }
.csv-duplicates__columns { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr));
    gap: 6px 10px; max-height: 18dvh; overflow: auto; }
.csv-duplicates__columns label { display: flex; gap: 5px; align-items: baseline; overflow-wrap: anywhere; }
.csv-duplicates__table { max-height: 25dvh; overflow: auto; }
.csv-duplicates__table table { width: 100%; border-collapse: separate; border-spacing: 0; }
.csv-duplicates__table :is(th, td):not(:first-child) { width: 7em; white-space: nowrap; }
/* 仅限制列表里的字段节选，原始记录与 Excel 仍使用完整内容。@author WangYunL 2026-12-19 */
.csv-duplicates__key { overflow-wrap: anywhere; }
.csv-duplicates__key span { white-space: pre-wrap; }
.csv-duplicates__key span + span::before { content: ' · '; color: var(--office-muted); }
.csv-duplicates__key small { margin-inline-start: 6px; color: var(--office-muted); }
@media (max-width: 540px) {
    .csv-duplicates__table :is(th, td):not(:first-child) { width: 5em; }
}
.csv-duplicates__table :is(th, td) { padding: 5px 8px; text-align: start; border-bottom: 1px solid var(--office-line); }
.csv-duplicates__table th { position: sticky; top: 0; background: var(--office-table-head); }
.csv-duplicates__table button { padding: 2px 6px; border: 0; color: var(--el-color-primary);
    background: transparent; text-decoration: underline; }
</style>
