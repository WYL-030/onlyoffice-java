<template>
    <ElDialog v-model="visible" title="工作表数据查重" width="min(720px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="source" class="duplicate-source">{{ source.file.name }} · {{ source.sheet.name }}</p>
        <form @submit.prevent="check" @input="reset">
            <div class="duplicate-controls">
                <label>数据范围 <input v-model.trim="range" :disabled="stale" maxlength="24" placeholder="例如 A1:D200"></label>
                <label>查重列 <input v-model.trim="columns" :disabled="stale" maxlength="128" placeholder="例如 A,C"></label>
                <label><input v-model="header" :disabled="stale" type="checkbox">首行为表头</label>
                <ElButton native-type="submit" type="primary" :loading="loading" :disabled="!range || !columns || stale">开始查重</ElButton>
            </div>
            <p class="form-help">按列字母查重，最多 10,000 行、16 个查重列。文本区分大小写，公式使用已保存值。查重列缺值或有错误的行会跳过。</p>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <p role="status">检查 {{ report.checked }} 行 · 跳过 {{ report.skipped }} 行 ·
                {{ report.groups }} 组重复 · {{ report.duplicates.length }} 行重复</p>
            <p v-if="!report.duplicates.length" class="form-help">
                {{ report.checked ? '参加检查的行中没有重复。' : '此范围没有符合条件的数据行。' }}
            </p>
            <template v-else>
                <table class="duplicate-table">
                    <thead><tr><th scope="col">首次出现的行</th><th scope="col">重复行</th></tr></thead>
                    <tbody><tr v-for="item in rows" :key="item.row"><td>{{ item.first }}</td><td>{{ item.row }}</td></tr></tbody>
                </table>
                <div v-if="report.duplicates.length > pageSize" class="duplicate-controls">
                    <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                    <span>第 {{ page }} / {{ pageCount }} 页</span>
                    <ElButton :disabled="page === pageCount" @click="page++">下一页</ElButton>
                </div>
            </template>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="report?.duplicates.length" @click="download">导出重复行 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 在当前结构快照上查重，CSV 包含本次检查的全部重复行。@author WangYunL */
const emit = defineEmits(['stale']);
const visible = ref(false);
const source = shallowRef(null);
const report = shallowRef(null);
const range = ref('');
const columns = ref('');
const header = ref(true);
const error = ref('');
const loading = ref(false);
const stale = ref(false);
const page = ref(1);
const pageSize = 12;
const pageCount = computed(() => Math.ceil((report.value?.duplicates.length ?? 0) / pageSize));
const rows = computed(() => report.value?.duplicates.slice((page.value - 1) * pageSize, page.value * pageSize) ?? []);
let operation;

function show(file, sheet, revision) {
    reset();
    source.value = { file, sheet, revision };
    range.value = sheet.range || '';
    columns.value = /^\$?([A-Z]+)/iu.exec(range.value)?.[1] ?? '';
    header.value = true;
    stale.value = false;
    visible.value = true;
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
}

function reset() {
    cancel();
    report.value = null;
    error.value = '';
    page.value = 1;
}

async function check() {
    if (loading.value || stale.value || !range.value || !columns.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    const { file, sheet, revision } = source.value;
    const query = new URLSearchParams({ revision, sheet: sheet.name, range: range.value,
        columns: columns.value, header: String(header.value) });
    try {
        const data = await request(`documents/${encode(file.id)}/workbook-structure/duplicate-rows?` + query, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法检查重复行。');
            if (stale.value) emit('stale');
        }
    } finally {
        if (operation === current) cancel();
    }
}

function download() {
    const { sheet, range: checkedRange, duplicates } = report.value;
    const headerRow = ['工作表', '检查范围', '查重列', '首行为表头', '首次出现的行', '重复行'];
    const detail = duplicates.map(item => [sheet, checkedRange, columns.value, header.value ? '是' : '否', item.first, item.row]);
    const csv = encodeComparisonCsv([headerRow, ...detail]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(source.value.file.name, '-重复行检查.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.duplicate-source { overflow-wrap: anywhere; }
.duplicate-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.duplicate-controls input:not([type="checkbox"]) {
    width: min(130px, 44vw); padding: 5px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink);
}
.duplicate-table { width: 100%; margin-bottom: 10px; border-collapse: collapse; }
.duplicate-table :is(th, td) { padding: 5px 8px; text-align: start; border-bottom: 1px solid var(--office-line); }
</style>
