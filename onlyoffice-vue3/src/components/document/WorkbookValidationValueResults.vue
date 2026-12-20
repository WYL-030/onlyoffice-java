<template>
    <section aria-label="数据验证保存值结果">
        <p role="status">{{ activeSummary?.name || sheet || '全部工作表' }} · 已检查 {{ activeSummary?.checked ?? report.checked }} 项 · {{ matched.length }} 项不符合</p>
        <p class="form-help">检查文本下拉，以及使用常量的数字、日期、时间和文本长度条件。只读取非空保存值。</p>
        <p v-if="summary.skippedRules || summary.skippedValues" role="status" class="form-help">
            跳过 {{ summary.skippedRules }} 条规则、{{ summary.skippedValues }} 项值。
        </p>
        <p v-if="report.truncated" role="status" class="form-help">已达到本次检查上限，以下为部分结果。</p>
        <div class="validation-values__filters">
            <label v-if="!sheet && report.sheets.length > 1">工作表
                <select v-model="sourceSheet" aria-label="筛选不符合项工作表" @change="page = 1">
                    <option value="">全部工作表</option>
                    <option v-for="entry in report.sheets" :key="entry.name" :value="entry.name">
                        {{ entry.name }}（{{ entry.findings }}<template v-if="entry.partial"> · 部分</template>）
                    </option>
                </select>
            </label>
            <ElButton :disabled="!matched.length || stale" @click="exportCsv">导出不符合项 CSV</ElButton>
        </div>
        <template v-if="matched.length">
            <div class="validation-values__table" role="region" aria-label="不符合验证的单元格" tabindex="0">
                <table>
                    <thead><tr><th scope="col">工作表</th><th scope="col">单元格</th><th scope="col">保存值</th><th scope="col">规则设置</th><th scope="col">原因</th></tr></thead>
                    <tbody><tr v-for="(item, index) in rows" :key="index">
                        <td>{{ item.sheet }}<small>{{ visibilityLabel[visibilityBySheet.get(item.sheet)] }}</small></td>
                        <th scope="row"><ElButton v-if="item.locatable" link :disabled="stale"
                            :aria-label="'定位不符合项 ' + item.sheet + ' ' + item.address" @click="emit('locate', { sheet: item.sheet, anchor: item.address })">
                            {{ item.address }}</ElButton><span v-else>{{ item.address }}</span></th>
                        <td>{{ item.value }}</td><td>{{ item.ruleSettings }}</td><td>{{ item.detail }}</td>
                    </tr></tbody>
                </table>
            </div>
            <div v-if="pageCount > 1" class="validation-values__pagination" role="group" aria-label="保存值结果分页">
                <ElButton :disabled="page <= 1" @click="page--">上一页</ElButton>
                <span>{{ page }} / {{ pageCount }}</span>
                <ElButton :disabled="page >= pageCount" @click="page++">下一页</ElButton>
            </div>
        </template>
        <p v-else class="form-help">本次检查未发现可列出的不符合项。</p>
    </section>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { visibilityLabel } from '@/utils/workbookFormulaInspection.js';

/** 检查结果仅包含保存值，定位和取消交给当前文件的检查弹窗。@author WangYunL */
const props = defineProps({ report: { type: Object, required: true }, sheet: { type: String, required: true },
    fileName: { type: String, required: true }, stale: Boolean });
const emit = defineEmits(['locate']);
const page = ref(1);
const sourceSheet = ref('');
const pageSize = 30;
const activeSummary = computed(() => props.report.sheets.find(item => item.name === sourceSheet.value));
const summary = computed(() => activeSummary.value || props.report);
const visibilityBySheet = computed(() => new Map(props.report.sheets.map(item => [item.name, item.visibility])));
const matched = computed(() => props.report.entries.filter(row => !sourceSheet.value || row.sheet === sourceSheet.value));
const pageCount = computed(() => Math.ceil(matched.value.length / pageSize));
const rows = computed(() => matched.value.slice((page.value - 1) * pageSize, page.value * pageSize));

function exportCsv() {
    const all = [['工作表', '单元格', '保存值', '验证类型', '规则设置', '原因', '部分结果']];
    for (const row of matched.value) all.push([row.sheet, row.address, row.value, row.type, row.ruleSettings, row.detail,
        props.report.truncated ? '是' : '否']);
    const data = new Blob([encodeComparisonCsv(all)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(data, comparisonExportName(props.fileName, '-不符合数据验证.csv'));
}
</script>

<style scoped>
/* 结果保持可定位列，并支持长文本换行。@author WangYunL */
.validation-values__table { overflow: auto; margin: 8px 0; max-height: min(52vh, 520px); }
.validation-values__table table { width: 100%; min-width: 420px; border-collapse: collapse; }
.validation-values__table th, .validation-values__table td { text-align: start; vertical-align: top; padding: 6px 8px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; white-space: pre-wrap; }
.validation-values__table small { display: block; color: var(--office-muted); }
.validation-values__filters, .validation-values__filters label { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; }
.validation-values__pagination { display: flex; align-items: center; gap: 8px; }
</style>
