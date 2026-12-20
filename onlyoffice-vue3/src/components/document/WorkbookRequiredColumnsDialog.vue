<template>
    <ElDialog v-model="visible" title="工作表必填列检查" width="min(720px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="reset">
        <p v-if="source" class="required-source">{{ source.file.name }} · {{ source.sheet.name }}</p>
        <form @submit.prevent="check" @input="reset">
            <fieldset class="required-controls" :disabled="stale">
                <legend>检查范围</legend>
                <label>数据范围 <input v-model.trim="range" maxlength="24" placeholder="例如 A1:F200"></label>
                <label>必填列 <input v-model.trim="columns" maxlength="128" placeholder="例如 A,C"></label>
                <label><input v-model="header" type="checkbox">首行为表头</label>
                <label><input v-model="includeEmpty" type="checkbox">检查完全空白的行</label>
                <ElButton native-type="submit" type="primary" :loading="loading" :disabled="!range || !columns || stale">检查必填列</ElButton>
            </fieldset>
            <p class="form-help">用逗号分隔列字母。公式只看已保存的结果，合并单元格按左上角值判断。</p>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <p role="status">检查 {{ report.checkedRows }} 行 · 跳过 {{ report.skippedRows }} 行 ·
                {{ report.problemRows }} 行待核对 · {{ report.issues.length }} 个问题单元格</p>
            <p v-if="!report.issues.length" class="form-help">
                {{ report.checkedRows ? '已检查的必填单元格都有有效值。' : '当前范围没有参与检查的数据行。' }}
            </p>
            <template v-else>
                <label class="required-filter">问题类型
                    <select v-model="kind" @change="page = 1">
                        <option value="">全部</option>
                        <option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option>
                    </select>
                </label>
                <p v-if="!filtered.length" class="form-help">没有该类型的问题。</p>
                <table v-else class="required-table">
                    <thead><tr><th scope="col">单元格</th><th scope="col">问题</th><th scope="col">合并区域左上角</th></tr></thead>
                    <tbody><tr v-for="item in rows" :key="item.address">
                        <th scope="row">{{ item.address }}</th><td>{{ labels[item.kind] }}</td><td>{{ item.anchor || '—' }}</td>
                    </tr></tbody>
                </table>
                <div v-if="pageCount > 1" class="required-controls">
                    <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                    <span>第 {{ page }} / {{ pageCount }} 页</span>
                    <ElButton :disabled="page === pageCount" @click="page++">下一页</ElButton>
                </div>
            </template>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="filtered.length" @click="download">导出当前问题 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 检查绑定已读取的结构版本，导出当前类型筛选内的完整清单。@author WangYunL */
const emit = defineEmits(['stale']);
const labels = { missing: '缺值', error: '错误值', uncached: '公式没有已保存结果' };
const visible = ref(false);
const source = shallowRef(null);
const report = shallowRef(null);
const range = ref('');
const columns = ref('');
const header = ref(true);
const includeEmpty = ref(false);
const stale = ref(false);
const loading = ref(false);
const error = ref('');
const page = ref(1);
const kind = ref('');
const pageSize = 12;
const filtered = computed(() => (report.value?.issues ?? []).filter(item => !kind.value || item.kind === kind.value));
const pageCount = computed(() => Math.ceil(filtered.value.length / pageSize));
const rows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
let operation;

function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    error.value = '';
    page.value = 1;
    kind.value = '';
    report.value = null;
}

function show(file, sheet, revision) {
    reset();
    source.value = { file, sheet, revision };
    range.value = sheet.range || '';
    columns.value = /^\$?([A-Z]+)/iu.exec(range.value)?.[1] ?? '';
    header.value = true;
    includeEmpty.value = false;
    stale.value = false;
    visible.value = true;
}

async function check() {
    if (loading.value || stale.value || !range.value || !columns.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    const { file, sheet, revision } = source.value;
    const query = new URLSearchParams({ revision, sheet: sheet.name, range: range.value,
        columns: columns.value, header: String(header.value), includeEmpty: String(includeEmpty.value) });
    try {
        const data = await request(`documents/${encode(file.id)}/workbook-structure/required-columns?` + query, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法检查必填列。');
            if (stale.value) emit('stale');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

function download() {
    const { sheet, range: checkedRange } = report.value;
    const headings = ['工作表', '检查范围', '必填列', '单元格', '问题', '合并区域左上角'];
    const detail = filtered.value.map(item => [sheet, checkedRange, columns.value, item.address, labels[item.kind], item.anchor]);
    const csv = encodeComparisonCsv([headings, ...detail]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(source.value.file.name, '-必填列检查.csv'));
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.required-source { overflow-wrap: anywhere; }
.required-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
fieldset.required-controls { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px; }
.required-controls input:not([type="checkbox"]), .required-filter select {
    min-height: 30px; padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink);
}
.required-controls input:not([type="checkbox"]) { width: min(130px, 42vw); }
.required-table { width: 100%; margin-bottom: 8px; border-collapse: collapse; }
.required-table :is(th, td) { padding: 5px 8px; text-align: start; border-bottom: 1px solid var(--office-line); }
</style>
