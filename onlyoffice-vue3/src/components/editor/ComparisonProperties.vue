<template>
    <section class="property-view" aria-label="Word 文档属性对照">
        <h2>文档属性对照</h2>
        <div class="property-filters">
            <label>搜索属性 <input v-model.trim="query" type="search" maxlength="200" placeholder="属性名称或两侧完整值"></label>
            <label>范围 <select v-model="group">
                <option value="">全部</option><option>常规</option><option>自定义</option>
            </select></label>
            <label>变更 <select v-model="operation">
                <option v-for="[value, label] in filters" :key="value" :value="value">{{ label }}</option>
            </select></label>
            <ElButton :disabled="!matched.length || exporting" @click="download(matched)">导出属性对照 CSV</ElButton>
            <ElButton v-if="canExportFull" :loading="exporting" @click="downloadFull">导出完整值 CSV</ElButton>
        </div>
        <p v-if="searchPending" role="status" class="property-status">正在搜索完整属性…</p>
        <div v-else-if="searchError" class="property-filters" role="alert">
            <span>{{ searchError }}</span><ElButton @click="retry++">重试搜索</ElButton>
        </div>
        <p v-else role="status" class="property-status">共 {{ changes }} 处属性变化，当前显示 {{ matched.length }} 项。</p>
        <p v-if="exportError" class="document-dialog__error" role="alert">{{ exportError }}</p>
        <p v-if="data.unsupportedOriginal || data.unsupportedRevised" class="property-status">
            暂无法核对的自定义属性，原稿 {{ data.unsupportedOriginal }} 项，新版 {{ data.unsupportedRevised }} 项。
        </p>
        <p v-if="!searchPending && !searchError && !matched.length">没有符合当前筛选的属性。</p>
        <div v-if="matched.length" class="property-table">
            <table>
                <thead><tr>
                    <th scope="col">属性</th>
                    <th scope="col">原稿 <small>{{ comparison.originalName }}</small></th>
                    <th scope="col">新版 <small>{{ comparison.revisedName }}</small></th>
                    <th scope="col">变更</th>
                </tr></thead>
                <tbody><tr v-for="row in matched" :key="row.number" :data-operation="row.operation">
                    <th scope="row">{{ row.label }} <small>{{ row.group }}</small>
                        <ElButton v-if="row.clipped" link @click="detail.show(row.number)">查看完整值</ElButton>
                    </th>
                    <td><small v-if="row.originalType">{{ row.originalType }}</small>{{ side(row.original) }}</td>
                    <td><small v-if="row.revisedType">{{ row.revisedType }}</small>{{ side(row.revised) }}</td>
                    <td>{{ labels[row.operation] }}<small v-if="row.operation === 'modified' && row.original === row.revised
                        && row.originalType === row.revisedType">变化位于省略部分</small></td>
                </tr></tbody>
            </table>
        </div>
        <ComparisonPropertyDetail ref="detail" :snapshot-request="snapshotRequest" />
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { message, request } from '@/api/http.js';
import ComparisonPropertyDetail from './ComparisonPropertyDetail.vue';

/** 只展示本次比较快照的属性，空值、有值与不存在需分别显示。@author WangYunL */
const props = defineProps({
    data: { type: Object, required: true }, comparison: { type: Object, required: true }, snapshotRequest: { type: Object, required: true }
});
const detail = ref(null);
const query = ref('');
const group = ref('');
const operation = ref('changed');
const searchPending = ref(false);
const searchError = ref('');
const matchesFromServer = shallowRef(null);
const retry = ref(0);
const exporting = ref(false);
const exportError = ref('');
let exportRequest;
const labels = { added: '新增', removed: '删除', modified: '修改', unchanged: '未变化' };
const filters = [['changed', '仅有变化'], ['', '全部'], ...Object.entries(labels)];
const changes = computed(() => props.data.rows.filter(row => row.operation !== 'unchanged').length);
const fullSearch = computed(() => Boolean(query.value) && props.data.rows.some(row => row.clipped));
const matched = computed(() => {
    if (fullSearch.value && !matchesFromServer.value) return [];
    const term = query.value.toLowerCase();
    return props.data.rows.filter(row => (!group.value || row.group === group.value) &&
        (!operation.value || (operation.value === 'changed' ? row.operation !== 'unchanged' : row.operation === operation.value)) &&
        (fullSearch.value ? matchesFromServer.value.has(row.number)
            : [row.label, row.original, row.revised].some(value => value?.toLowerCase().includes(term))));
});
const canExportFull = computed(() => matched.value.some(row => row.clipped));

/** 有值被截断才查询冻结快照，较新的关键词会取消旧查询。@author WangYunL */
watch([fullSearch, query, () => props.snapshotRequest.previewKey, retry], ([needed, term], _previous, onCleanup) => {
    searchPending.value = needed;
    searchError.value = '';
    matchesFromServer.value = null;
    if (!needed) return;
    const current = new AbortController();
    const snapshot = props.snapshotRequest;
    const timer = window.setTimeout(async () => {
        try {
            const result = await request('onlyoffice/compare/properties/search', {
                method: 'POST', json: { ...snapshot, query: term }, signal: current.signal
            });
            if (current.signal.aborted) return;
            if (!Array.isArray(result)) throw new Error('属性搜索响应无效。');
            matchesFromServer.value = new Set(result);
        } catch (failure) {
            if (!current.signal.aborted) searchError.value = message(failure, '暂时无法搜索完整属性。');
        } finally {
            if (!current.signal.aborted) searchPending.value = false;
        }
    }, 250);
    onCleanup(() => {
        window.clearTimeout(timer);
        current.abort();
    });
});

function side(value) {
    return value == null ? '不存在' : (value === '' ? '空值' : value);
}

function download(rows, full = false) {
    const table = [['范围', '属性', '变更', '原稿类型', '原稿值', '新版类型', '新版值'],
        ...rows.map(row => [row.group, row.label, labels[row.operation], row.originalType, side(row.original),
            row.revisedType, side(row.revised)])];
    const csv = new Blob([encodeComparisonCsv(table)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(props.comparison.revisedName, full ? '-完整属性对照.csv' : '-属性对照.csv'));
}

/** 以发起时的筛选范围为准，只取需要展开的行，沿用既有 CSV 公式保护。@author WangYunL */
async function downloadFull() {
    if (exporting.value || !canExportFull.value) return;
    const current = new AbortController();
    exportRequest = current;
    const snapshot = props.snapshotRequest;
    const rows = matched.value;
    const numbers = rows.filter(row => row.clipped).map(row => row.number);
    exporting.value = true;
    exportError.value = '';
    try {
        const result = await request('onlyoffice/compare/properties/details', {
            method: 'POST', json: { ...snapshot, numbers }, signal: current.signal
        });
        if (current.signal.aborted || props.snapshotRequest.previewKey !== snapshot.previewKey) return;
        const full = new Map((Array.isArray(result) ? result : []).map(row => [row.number, row]));
        if (numbers.some(number => !full.has(number) || full.get(number).clipped)) {
            throw new Error('未取得完整的属性值，请重试。');
        }
        download(rows.map(row => full.get(row.number) || row), true);
    } catch (failure) {
        if (!current.signal.aborted) exportError.value = message(failure, '无法导出完整属性值。');
    } finally {
        if (exportRequest === current) {
            exporting.value = false;
            exportRequest = undefined;
        }
    }
}

onBeforeUnmount(() => exportRequest?.abort());
</script>

<style scoped>
.property-view { min-width: 0; min-height: 0; flex: 1; overflow: auto; padding: 16px; }
.property-view h2 { margin: 0 0 12px; font-size: 17px; }
.property-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.property-filters label { display: flex; align-items: center; gap: 5px; }
.property-filters input, .property-filters select {
    max-width: 175px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px;
    background: var(--office-surface); color: inherit;
}
.property-status { color: var(--office-muted); }
.property-table table { width: 100%; table-layout: fixed; border-collapse: collapse; text-align: left; }
.property-table thead th { background: var(--office-surface-muted, var(--office-surface)); }
.property-table th:first-child { width: 22%; }
.property-table th:last-child { width: 15%; }
.property-table td, .property-table th { padding: 8px; vertical-align: top; border: 1px solid var(--office-line); overflow-wrap: anywhere; }
.property-table td { white-space: pre-wrap; }
.property-table small { display: block; color: var(--office-muted); font-weight: normal; }
.property-table tr[data-operation="added"] td:nth-child(3) { color: var(--office-success, #19744a); }
.property-table tr[data-operation="removed"] td:nth-child(2) { color: var(--office-danger, #b73d3d); }
@media (max-width: 540px) {
    .property-view { padding: 10px; }
    .property-table td, .property-table th { padding: 5px; }
}
</style>
