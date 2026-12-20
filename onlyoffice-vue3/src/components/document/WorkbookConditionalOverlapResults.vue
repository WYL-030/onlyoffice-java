<template>
    <section aria-label="条件格式重叠结果">
        <p role="status">已比较 {{ report.comparedPairs }} 对规则 · {{ report.entries.length }} 处重叠</p>
        <p class="form-help">重叠表示适用范围相交。规则是否命中由工作簿中的内容决定。</p>
        <p v-if="report.truncated" role="status" class="form-help">已达到检查上限，以下为部分结果。</p>
        <div class="condition-overlap__controls">
            <label><input v-model="stopOnly" type="checkbox">仅可能停止后续规则</label>
            <ElButton :disabled="!matched.length || stale" @click="exportCsv">导出重叠范围 CSV</ElButton>
        </div>
        <div v-if="rows.length" class="condition-overlap__table" role="region" aria-label="重叠范围表" tabindex="0">
            <table>
                <thead><tr><th scope="col">工作表</th><th scope="col">重叠范围</th><th scope="col">规则一</th>
                    <th scope="col">规则二</th><th scope="col">停止设置</th><th scope="col">操作</th></tr></thead>
                <tbody><tr v-for="(row, index) in rows" :key="index">
                    <th scope="row">{{ row.sheet }}</th><td>{{ row.overlap }}</td>
                    <td>次序 {{ row.firstPosition }} · {{ row.firstType }}</td>
                    <td>次序 {{ row.secondPosition }} · {{ row.secondType }}</td>
                    <td>{{ row.mayStop ? '首条命中时停止后续' : '—' }}</td>
                    <td><ElButton v-if="row.locatable" link :disabled="stale" :aria-label="'定位 ' + row.sheet + ' ' + row.anchor"
                        @click="emit('locate', row)">定位</ElButton><span v-else>工作表隐藏</span></td>
                </tr></tbody>
            </table>
        </div>
        <p v-else class="form-help">当前范围没有可显示的重叠结果。</p>
        <div v-if="pages > 1" class="condition-overlap__controls" aria-label="重叠范围分页" role="group">
            <ElButton :disabled="page <= 1" @click="page--">上一页</ElButton><span>{{ page }} / {{ pages }}</span>
            <ElButton :disabled="page >= pages" @click="page++">下一页</ElButton>
        </div>
    </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 以当前筛选结果生成重叠清单导出，定位使用交集首格。@author WangYunL */
const props = defineProps({ report: { type: Object, required: true }, fileName: { type: String, required: true }, stale: Boolean });
const emit = defineEmits(['locate']);
const stopOnly = ref(false);
const page = ref(1);
const pageSize = 30;
const matched = computed(() => props.report.entries.filter(row => !stopOnly.value || row.mayStop));
const pages = computed(() => Math.ceil(matched.value.length / pageSize));
const rows = computed(() => matched.value.slice((page.value - 1) * pageSize, page.value * pageSize));
watch(stopOnly, () => { page.value = 1; });

function exportCsv() {
    const data = [['工作表', '重叠范围', '首格', '规则一次序', '规则一类型', '规则二次序', '规则二类型', '可能停止后续', '部分结果']];
    for (const item of matched.value) data.push([item.sheet, item.overlap, item.anchor, item.firstPosition, item.firstType,
        item.secondPosition, item.secondType, item.mayStop ? '是' : '否', props.report.truncated ? '是' : '否']);
    downloadComparisonBlob(new Blob([encodeComparisonCsv(data)], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(props.fileName, '-条件格式重叠.csv'));
}
</script>

<style scoped>
/* 结果表在工作区独立滚动，窄屏保留范围和规则序号。@author WangYunL */
.condition-overlap__controls { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; margin: 8px 0; }
.condition-overlap__table { overflow: auto; max-height: min(52vh, 520px); }
.condition-overlap__table table { width: 100%; min-width: 540px; border-collapse: collapse; }
.condition-overlap__table th, .condition-overlap__table td { text-align: start; vertical-align: top; padding: 6px 8px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
</style>
