<template>
    <ElDialog v-model="visible" title="工作表列值分布" width="min(800px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="reset">
        <p v-if="source" class="profile-source">{{ source.file.name }} · {{ source.sheet.name }}</p>
        <form @submit.prevent="check" @input="reset">
            <fieldset class="profile-controls" :disabled="stale">
                <legend>统计范围</legend>
                <label>单列范围 <input v-model.trim="range" maxlength="24" placeholder="例如 C1:C200"></label>
                <label><input v-model="header" type="checkbox">首行为表头</label>
                <label><input v-model="excludeHidden" type="checkbox">只统计可见行</label>
                <ElButton native-type="submit" type="primary" :loading="loading" :disabled="!range || stale">统计列值</ElButton>
            </fieldset>
            <p class="form-help">公式只使用已保存结果。数值按原始数值计数，文本区分大小写。</p>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <p role="status">统计 {{ report.checkedRows }} 行 · 跳过 {{ report.hiddenRows }} 个隐藏行 ·
                空值 {{ report.counts.BLANK ?? 0 }} 个 · 错误值 {{ report.counts.ERROR ?? 0 }} 个 ·
                无保存结果 {{ report.counts.UNCACHED ?? 0 }} 个</p>
            <div v-if="report.entries.length" class="profile-controls">
                <label>值类型 <select v-model="kind" @change="page = 1">
                    <option value="">全部</option>
                    <option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option>
                </select></label>
                <label>排序 <select v-model="sortOrder" @change="page = 1">
                    <option value="desc">次数从多到少</option>
                    <option value="asc">次数从少到多</option>
                </select></label>
                <label>查找值 <input v-model="query" @input="page = 1"></label>
            </div>
            <p v-if="!rows.length" class="form-help">{{ report.checkedRows ? '没有符合条件的值。' : '该范围没有参与统计的行。' }}</p>
            <div v-else class="profile-table" tabindex="0" role="region" aria-label="列值分布结果">
                <table>
                    <thead><tr><th scope="col">值</th><th scope="col">类型</th><th scope="col">次数</th>
                        <th scope="col">占统计行</th><th scope="col">首次位置</th></tr></thead>
                    <tbody><tr v-for="entry in rows" :key="entry.first">
                        <th scope="row">{{ displayValue(entry) }}</th><td>{{ labels[entry.kind] }}</td><td>{{ entry.count }}</td>
                        <td><span>{{ percent(entry.count) }}</span><progress :value="entry.count" :max="report.checkedRows"
                            :aria-label="displayValue(entry) + ' 的占比'"></progress></td>
                        <td>{{ entry.first }}</td>
                    </tr></tbody>
                </table>
            </div>
            <div v-if="pageCount > 1" class="profile-controls">
                <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                <span>第 {{ page }} / {{ pageCount }} 页</span>
                <ElButton :disabled="page === pageCount" @click="page++">下一页</ElButton>
            </div>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="filtered.length" @click="download">导出当前分布 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 从已保存的工作簿统计单列，并按显示的筛选范围提供下载。@author WangYunL */
const emit = defineEmits(['stale']);
const labels = { TEXT: '文本', NUMBER: '数值', BOOLEAN: '布尔', BLANK: '空值', ERROR: '错误值', UNCACHED: '无保存结果' };
const visible = ref(false);
const source = shallowRef(null);
const report = shallowRef(null);
const range = ref('');
const header = ref(true);
const excludeHidden = ref(false);
const loading = ref(false);
const stale = ref(false);
const error = ref('');
const page = ref(1);
const kind = ref('');
const query = ref('');
const sortOrder = ref('desc');
const pageSize = 12;
let operation;
const filtered = computed(() => {
    const entries = (report.value?.entries ?? []).filter(entry => (!kind.value || entry.kind === kind.value)
        && displayValue(entry).includes(query.value));
    return sortOrder.value === 'asc' ? entries.sort((first, second) => first.count - second.count) : entries;
});
const pageCount = computed(() => Math.ceil(filtered.value.length / pageSize));
const rows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));

function displayValue(entry) {
    return entry.value || '—';
}

function percent(count) {
    return (100 * count / report.value.checkedRows).toFixed(2) + '%';
}

function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    error.value = '';
    report.value = null;
    page.value = 1;
    query.value = '';
    kind.value = '';
    sortOrder.value = 'desc';
}

function show(file, sheet, revision) {
    reset();
    source.value = { file, sheet, revision };
    const bounds = /^([A-Z]+)(\d+)(?::[A-Z]+(\d+))?$/iu.exec(sheet.range || '');
    range.value = bounds?.[3] ? bounds[1] + bounds[2] + ':' + bounds[1] + bounds[3] : sheet.range || '';
    header.value = true;
    excludeHidden.value = false;
    stale.value = false;
    visible.value = true;
}

async function check() {
    if (!range.value || loading.value || stale.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    const { file, sheet, revision } = source.value;
    const params = new URLSearchParams({ revision, sheet: sheet.name, range: range.value,
        header: String(header.value), excludeHidden: String(excludeHidden.value) });
    try {
        const data = await request(`documents/${encode(file.id)}/workbook-structure/column-profile?` + params, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法统计列值。');
            if (stale.value) emit('stale');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

function download() {
    const { sheet, range: checkedRange } = report.value;
    const titles = ['工作表', '统计范围', '值', '类型', '次数', '占统计行', '首次位置'];
    const values = filtered.value.map(entry => [sheet, checkedRange, entry.value, labels[entry.kind],
        entry.count, percent(entry.count), entry.first]);
    const csv = encodeComparisonCsv([titles, ...values]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(source.value.file.name, '-列值分布.csv'));
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.profile-source { overflow-wrap: anywhere; }
.profile-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-bottom: 8px; }
fieldset.profile-controls { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px; }
.profile-controls :is(input:not([type="checkbox"]), select) {
    max-width: 150px; min-height: 30px; padding: 4px 6px; border: 1px solid var(--office-line);
    border-radius: 6px; background: var(--office-surface); color: var(--office-ink);
}
.profile-table { max-height: 45dvh; overflow: auto; margin-bottom: 8px; }
.profile-table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.profile-table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.profile-table :is(th, td) { padding: 5px; text-align: start; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.profile-table th:first-child { width: 29%; }
.profile-table tbody th { white-space: pre-wrap; }
.profile-table progress { display: block; width: min(100%, 100px); height: 6px; accent-color: var(--el-color-primary); }
</style>
