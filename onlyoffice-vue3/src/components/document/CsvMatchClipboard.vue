<template>
    <section class="csv-copy" aria-label="复制设置">
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-else-if="!rows" role="status">正在读取完整命中记录…</p>
        <template v-else>
            <div class="csv-copy__bar">
                <label>选择列
                    <select v-model.number="next" aria-label="添加复制列">
                        <option :value="0">请选择</option>
                        <option v-for="n in columns" :key="n" :value="n" :disabled="order.includes(n)">{{ label(n) }}</option>
                    </select>
                </label>
                <ElButton link type="primary" :disabled="!next" @click="append">添加列</ElButton>
                <ElButton link @click="reset(true)">全部列</ElButton>
                <ElButton link @click="reset(false)">清空列</ElButton>
                <label v-if="options.headings"><input v-model="includeHeader" type="checkbox"> 包含表头</label>
            </div>
            <ol v-if="order.length" aria-label="复制列顺序">
                <li v-for="(n, i) in order" :key="n">
                    <span>{{ label(n) }}</span>
                    <button type="button" :disabled="!i" :aria-label="'前移第 ' + n + ' 列'" @click="move(i, -1)">←</button>
                    <button type="button" :disabled="i === order.length - 1" :aria-label="'后移第 ' + n + ' 列'" @click="move(i, 1)">→</button>
                    <button type="button" :aria-label="'移除第 ' + n + ' 列'" @click="order.splice(i, 1)">×</button>
                </li>
            </ol>
            <p v-else class="form-help">请按需要的顺序添加列。</p>
            <p class="form-help">复制和 TSV 会转义换行、制表符和反斜线，疑似公式添加单引号。按所选列下载 Excel 可保留原始文本与前导零。</p>
            <div class="csv-copy__bar">
                <ElButton type="primary" :disabled="!order.length || pending" @click="copy">复制 {{ count }} 条 × {{ order.length }} 列</ElButton>
                <ElButton :disabled="!order.length" @click="download">下载 TSV</ElButton>
                <ElButton :loading="exporting" :disabled="!order.length || stale || !supported" @click="downloadWorkbook">按所选列下载 Excel</ElButton>
                <span role="status">{{ notice }}</span>
            </div>
            <p v-if="!supported" role="status" class="form-help">当前服务未确认支持按列导出 Excel。可继续复制或下载 TSV，查找栏的 Excel 下载包含全部列。</p>
            <p v-if="exportError" role="alert" class="document-dialog__error">{{ exportError }}</p>
            <textarea v-if="manual" ref="field" readonly aria-label="手动复制内容" :value="manual" @focus="$event.target.select()"></textarea>
        </template>
    </section>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { encodeComparisonTsv } from '@/utils/comparisonExportFiles.js';
import { attachmentName, saveDownload } from '@/utils/attachmentDownload.js';

/** 按查找快照一次读取全部命中字段，复制时才写入剪贴板。@author WangYunL 2026-12-20 */
const props = defineProps({
    fileId: { type: String, required: true },
    options: { type: Object, required: true },
    revision: { type: String, required: true },
    columns: { type: Number, required: true },
    count: { type: Number, required: true }
});
const rows = shallowRef(null);
const includeHeader = ref(props.options.headings);
const order = ref([]);
const next = ref(0);
const error = ref('');
const notice = ref('');
const pending = ref(false);
const exporting = ref(false);
const exportError = ref('');
const stale = ref(false);
const supported = ref(false);
const projectionHeader = 'X-Office-CSV-Projection';
let workbookRequest;
const manual = ref('');
const field = ref(null);
const abort = new AbortController();
let generation = 0;

/**
 * 选择原始列顺序或清空，列号从一开始。
 * @param {boolean} all 是否选取所有列。
 * @returns {void} 重置列清单。
 * @author WangYunL 2026-12-20
 */
function reset(all) {
    next.value = 0;
    order.value = all ? Array.from({ length: props.columns }, (_, i) => i + 1) : [];
}

/**
 * 读取完整字段，分别确认源版本、记录数及后端的选列支持。
 * @returns {Promise<void>} 加载本次匹配表格。
 * @author WangYunL 2026-12-20
 */
async function load() {
    try {
        const { result, headers } = await request('documents/' + encode(props.fileId) + '/quick-preview/csv/search/records', {
            method: 'POST', signal: abort.signal, includeHeaders: true,
            json: { ...props.options, expectedRevision: props.revision }
        });
        abort.signal.throwIfAborted();
        if (headers.get('X-Office-CSV-Revision') !== props.revision || result.length !== props.count + Number(props.options.headings)) {
            throw new Error('数据已变化，请重新查找。');
        }
        supported.value = headers.get(projectionHeader) === 'v1';
        rows.value = result;
        reset(true);
    } catch (failure) {
        if (!abort.signal.aborted) error.value = message(failure, '无法读取完整记录，请重新查找。');
    }
}

/**
 * 保留列号以区分重名、缺失表头。
 * @param {number} n 原始列号。
 * @returns {string} 清单显示名称。
 * @author WangYunL 2026-12-20
 */
function label(n) {
    const name = props.options.headings && rows.value[0][n - 1];
    return '第 ' + n + ' 列' + (name ? ' · ' + name : '');
}

/**
 * 把候选列追加到最后。
 * @returns {void} 更新已选顺序。
 * @author WangYunL 2026-12-20
 */
function append() {
    if (next.value && !order.value.includes(next.value)) order.value.push(next.value);
    next.value = 0;
}

/**
 * 将一列移动到相邻位置。
 * @param {number} index 清单下标。
 * @param {number} step 移动方向。
 * @returns {void} 更新输出顺序。
 * @author WangYunL 2026-12-20
 */
function move(index, step) {
    order.value.splice(index + step, 0, ...order.value.splice(index, 1));
}

/**
 * 缺列补空，逐行生成制表符文本，避免稀疏宽表构造大型二维数组。
 * @returns {string} 复制和下载共用的完整 TSV。
 * @author WangYunL 2026-12-20
 */
function content() {
    const start = props.options.headings && !includeHeader.value ? 1 : 0;
    const columns = [...order.value];
    return rows.value.slice(start).map(row => encodeComparisonTsv([columns.map(n => row[n - 1] ?? '')])).join('\r\n');
}

/**
 * 只响应用户点击，权限不可用时提供可手动复制的文本。
 * @returns {Promise<void>} 展示本次操作的结果。
 * @author WangYunL 2026-12-20
 */
async function copy() {
    const version = generation;
    const text = content();
    pending.value = true;
    manual.value = notice.value = '';
    try {
        await navigator.clipboard.writeText(text);
        if (version === generation) notice.value = '已复制到剪贴板。';
    } catch {
        if (version !== generation || abort.signal.aborted) return;
        manual.value = text;
        notice.value = '请手动复制下方内容。';
        await nextTick();
        field.value?.focus();
    } finally {
        pending.value = false;
    }
}

/**
 * 输出与剪贴板同列序的 UTF-8 文本附件。
 * @returns {void} 发起本机下载。
 * @author WangYunL 2026-12-20
 */
function download() {
    saveDownload(new Blob(['\uFEFF', content()], { type: 'text/tab-separated-values;charset=utf-8' }), 'CSV-命中记录.tsv');
}

/**
 * 中断与当前列序不再匹配的下载，版本冲突时保留重新查找提示。
 * @returns {void} 作废旧的下载任务。
 * @author WangYunL 2026-12-20
 */
function cancelWorkbook() {
    workbookRequest?.abort();
    workbookRequest = undefined;
    exporting.value = false;
    if (!stale.value) exportError.value = '';
}

/**
 * 在发起保存前核对实际响应的列顺序、表头与原稿版本，拒绝旧服务或错误路由返回的附件。
 * @returns {Promise<void>} 下载保留原始字段值的工作簿。
 * @author WangYunL 2026-12-20
 */
async function downloadWorkbook() {
    if (!order.value.length || exporting.value || stale.value || !supported.value) return;
    const task = new AbortController();
    workbookRequest = task;
    exporting.value = true;
    exportError.value = notice.value = '';
    try {
        const json = { ...props.options, expectedRevision: props.revision, columnOrder: [...order.value], includeHeader: includeHeader.value };
        const { blob, headers } = await request('documents/' + encode(props.fileId) + '/quick-preview/csv/search/xlsx',
            { method: 'POST', json, signal: task.signal, binary: true, includeHeaders: true });
        task.signal.throwIfAborted();
        const expected = 'v1:' + json.includeHeader + ':' + JSON.stringify(json.columnOrder);
        if (headers.get('X-Office-CSV-Revision') !== json.expectedRevision || headers.get(projectionHeader) !== expected) {
            stale.value = true;
            throw new Error('无法确认返回的列序、表头或文件版本，已取消下载。请重新查找，若仍失败请核对服务版本。');
        }
        if (!blob.size || !blob.type.startsWith('application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')) {
            throw new Error('未收到有效的 Excel 附件，请重试。');
        }
        saveDownload(blob, attachmentName(headers, 'CSV-命中记录选列.xlsx'));
        notice.value = '已发起所选列 Excel 下载。';
    } catch (failure) {
        if (task.signal.aborted) return;
        stale.value = stale.value || failure?.status === 409;
        exportError.value = message(failure, '无法导出所选列，请重试。');
    } finally {
        if (workbookRequest === task) exporting.value = false;
    }
}

watch([order, includeHeader], () => {
    cancelWorkbook();
    generation++;
    manual.value = notice.value = '';
}, { deep: true });
onMounted(load);
onBeforeUnmount(() => abort.abort());
onBeforeUnmount(cancelWorkbook);
</script>

<style scoped>
/* 列名称可以换行，宽表清单独立滚动。@author WangYunL 2026-12-20 */
.csv-copy { display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.csv-copy__bar, .csv-copy ol, .csv-copy li { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.csv-copy__bar :deep(.el-button) { margin: 0; }
.csv-copy__bar label { max-width: 100%; }
.csv-copy select { max-width: min(100%, 230px); padding: 5px; background: var(--office-surface); color: inherit; border: 1px solid var(--office-line); }
.csv-copy ol { margin: 0; padding: 0; max-height: 150px; overflow: auto; }
.csv-copy li { max-width: 100%; padding: 6px 9px; border-radius: 6px; background: var(--office-table-head); }
.csv-copy li span { overflow-wrap: anywhere; }
.csv-copy li button { min-width: 26px; min-height: 26px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.csv-copy li button:not(:disabled):hover { color: var(--office-accent); border-color: var(--office-accent); }
.csv-copy button:disabled { opacity: .45; }
.csv-copy textarea { width: 100%; min-height: 85px; }
</style>
