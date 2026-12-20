<template>
    <ElDialog v-model="visible" title="工作表表头检查" width="min(730px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="source" class="header-check__filename">{{ source.file.name }} · {{ source.sheet.name }}</p>
        <form class="header-check__filters" @submit.prevent="check">
            <label>表头范围 <input v-model.trim="range" maxlength="24" placeholder="例如 A4:G4" @input="resetResult"></label>
            <ElButton type="primary" native-type="submit" :loading="loading" :disabled="!range || stale">检查表头</ElButton>
        </form>
        <p class="form-help">选择同一行上的连续单元格，最多 512 列。公式仅查看已保存结果。</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <div class="header-check__filters">
                <span role="status">检查了 {{ report.entries.length }} 列 · {{ problemCount }} 列待核对</span>
                <label><input v-model="onlyProblems" type="checkbox">只看待核对</label>
                <ElButton :disabled="!rows.length" @click="download">导出表头检查 CSV</ElButton>
            </div>
            <p v-if="!rows.length" class="form-help">当前范围没有待核对的表头。</p>
            <div v-else class="header-check__table" role="region" aria-label="表头检查结果" tabindex="0">
                <table>
                    <thead><tr><th scope="col">单元格</th><th scope="col">保存的值</th><th scope="col">检查结果</th></tr></thead>
                    <tbody><tr v-for="item in rows" :key="item.address">
                        <th scope="row">{{ item.address }}</th>
                        <td>{{ item.label || '—' }}</td>
                        <td>{{ describeIssues(item) }}
                            <small v-if="item.merge">合并区域 {{ item.merge }}</small>
                            <small v-if="item.duplicates">重复位置 {{ duplicateLabel(item) }}</small>
                        </td>
                    </tr></tbody>
                </table>
            </div>
        </template>
        <template #footer><ElButton @click="visible = false">关闭</ElButton></template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 表头规则以用户确认的范围为准，检查和导出沿用同一份结果。@author WangYunL */
const emit = defineEmits(['stale']);
const visible = ref(false);
const source = shallowRef(null);
const report = shallowRef(null);
const range = ref('');
const error = ref('');
const loading = ref(false);
const stale = ref(false);
const onlyProblems = ref(true);
let operation;
const issues = { missing: '空表头', duplicate: '重复名称', merged: '合并单元格', formula: '公式表头',
    uncached: '无保存结果', error: '错误值' };
const problemCount = computed(() => report.value?.entries.filter(item => item.issues.length).length ?? 0);
const rows = computed(() => (report.value?.entries ?? []).filter(item => !onlyProblems.value || item.issues.length));

function suggest(dataRange) {
    const result = /^([A-Z]+)(\d+)(?::([A-Z]+)\d+)?$/iu.exec(dataRange || '');
    if (!result) return '';
    return result[3] ? result[1] + result[2] + ':' + result[3] + result[2] : dataRange;
}

function show(file, sheet, revision) {
    resetResult();
    stale.value = false;
    source.value = { file, sheet, revision };
    range.value = suggest(sheet.range);
    onlyProblems.value = true;
    visible.value = true;
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
}

function resetResult() {
    cancel();
    error.value = '';
    report.value = null;
}

async function check() {
    if (!range.value || loading.value || stale.value) return;
    resetResult();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    const { file, sheet, revision } = source.value;
    const query = new URLSearchParams({ revision, sheet: sheet.name, range: range.value });
    try {
        const data = await request(`documents/${encode(file.id)}/workbook-structure/header-check?` + query, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法检查表头。');
            if (stale.value) emit('stale');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

function describeIssues(item) {
    return item.issues.length ? item.issues.map(issue => issues[issue]).join('、') : '—';
}

function duplicateLabel(item) {
    const positions = item.duplicates.filter(address => address !== item.address);
    return positions.slice(0, 12).join('、') + (positions.length > 12 ? `（另有 ${positions.length - 12} 个）` : '');
}

function download() {
    const heading = ['工作表', '检查范围', '单元格', '保存的值', '检查结果', '合并区域', '重复位置'];
    const values = rows.value.map(item => [report.value.sheet, report.value.range, item.address, item.label,
        describeIssues(item), item.merge, item.duplicates?.filter(address => address !== item.address).join('、')]);
    const csv = encodeComparisonCsv([heading, ...values]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(source.value.file.name, '-表头检查.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.header-check__filename { overflow-wrap: anywhere; }
.header-check__filters { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.header-check__filters input:not([type="checkbox"]) {
    width: min(140px, 45vw); padding: 5px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink);
}
.header-check__table { max-height: 44dvh; overflow: auto; }
.header-check__table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.header-check__table :is(th, td) { padding: 7px; text-align: start; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.header-check__table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.header-check__table th:first-child { width: 18%; }
.header-check__table small { display: block; color: var(--office-muted); }
</style>
