<template>
    <section class="word-statistics" aria-label="正文统计">
        <div class="word-statistics__actions">
            <label v-if="headings.length">统计范围
                <select v-model="scope">
                    <option v-for="row in rows" :key="row.id" :value="row.id">{{ row.label }}</option>
                </select>
            </label>
            <ElButton v-if="selectedRow?.heading" :disabled="sectionDisabled"
                @click="locateHeading(selectedRow.heading)">定位当前章节</ElButton>
            <ElButton v-if="selectedRow?.heading" :loading="exporting" :disabled="sectionDisabled"
                @click="emit('section-text', selectedRow.heading, includeSubsections)">下载当前章节 TXT</ElButton>
            <ElButton @click="download">下载正文统计 CSV</ElButton>
        </div>
        <label v-if="hasSubsections"><input v-model="includeSubsections" type="checkbox" :disabled="exporting"> 包含子章节</label>
        <dl class="word-statistics__metrics" aria-live="polite">
            <div v-for="[key, label] in metrics" :key="key">
                <dt>{{ label }}</dt>
                <dd>{{ formatter.format(counts[key]) }}</dd>
            </div>
        </dl>
        <details class="word-statistics__overview">
            <summary>检查篇幅</summary>
            <div class="word-statistics__limits">
                <label>检查指标
                    <select v-model="lengthMetric">
                        <option v-for="[key, label] in lengthMetrics" :key="key" :value="key">{{ label }}</option>
                    </select>
                </label>
                <label>最少 <input v-model.trim="minimum" inputmode="numeric" maxlength="9" placeholder="不限"></label>
                <label>最多 <input v-model.trim="maximum" inputmode="numeric" maxlength="9" placeholder="不限"></label>
            </div>
            <p v-if="limitError" class="document-dialog__error" role="alert">{{ limitError }}</p>
            <p v-else class="form-help" role="status">
                {{ activeLimits ? `${selectedRow?.label ?? '全部正文'} · ${lengthResult(counts)}` : '填写任一上限或下限后，显示当前范围和各章节的检查结果。' }}
            </p>
        </details>
        <details v-if="headings.length" class="word-statistics__overview">
            <summary>展开各章节统计</summary>
            <div class="word-statistics__scroll" role="region" aria-label="各范围统计表" tabindex="0">
                <table>
                    <thead>
                        <tr>
                            <th scope="col">范围</th>
                            <th v-for="[key, label] in metrics" :key="key" scope="col">{{ label }}</th>
                            <th v-if="activeLimits" scope="col">篇幅检查</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in rows" :key="row.id">
                            <th scope="row">
                                <button v-if="row.heading" class="word-statistics__heading" type="button" :disabled="sectionDisabled"
                                    :aria-label="`定位第 ${row.heading.number} 个标题 · ${row.heading.title}`"
                                    @click="locateHeading(row.heading)">{{ row.label }}</button>
                                <template v-else>{{ row.label }}</template>
                            </th>
                            <td v-for="[key] in metrics" :key="key">{{ formatter.format(row.counts[key]) }}</td>
                            <td v-if="activeLimits">{{ lengthResult(row.counts) }}</td>
                        </tr>
                    </tbody>
                </table>
            </div>
        </details>
        <p class="form-help">统计已保存的正文，含表格和文本框。{{ rangeHint }}</p>
        <p class="form-help">汉字逐字计数，其他连续字母或数字按一个词组计数。字符数含标点，空白包括空格、制表符和换行。</p>
    </section>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { wordTextMetrics as metrics } from '@/utils/wordTextMetrics.js';

/** 在同一保存版本中切换全文或直属章节，统计范围与大纲序号对应。@author WangYunL */
const props = defineProps({
    result: { type: Object, required: true },
    headings: { type: Array, required: true },
    filename: { type: String, required: true },
    revision: { type: String, required: true },
    exporting: Boolean,
    sectionDisabled: Boolean
});
const emit = defineEmits(['section-text', 'locate']);
const scope = ref('total');
const includeSubsections = ref(false);
const hasSubsections = computed(() => !!props.result.chaptersWithSubsections &&
    props.headings.some((heading, index) => props.headings[index + 1]?.level > heading.level));
const rangeHint = computed(() => includeSubsections.value
    ? '章节统计到下一处同级或更高层标题之前，父章节和子章节的数值会重叠。'
    : '章节统计从该标题到下一标题之前。');
const rows = computed(() => {
    const entries = [{ id: 'total', label: '全部正文', kind: '全部正文', counts: props.result.total }];
    if (props.result.leadIn) {
        entries.push({ id: 'leadIn', label: '首个标题前', kind: '首个标题前', counts: props.result.leadIn });
    }
    for (const heading of props.headings) {
        const grouped = includeSubsections.value ? props.result.chaptersWithSubsections?.[heading.number] : null;
        const counts = grouped ?? props.result.chapters[heading.number];
        if (counts) {
            const kind = grouped ? '章节（含子章节）' : '直属章节';
            entries.push({ id: heading.number, label: `${heading.number}. ${heading.title}`, kind, heading, counts });
        }
    }
    return entries;
});
const selectedRow = computed(() => rows.value.find(row => row.id === scope.value));
const counts = computed(() => selectedRow.value?.counts ?? props.result.total);
const formatter = new Intl.NumberFormat('zh-CN');

/** 对当前统计口径的原始计数做闭区间检查，空边界表示不限。@author WangYunL */
const lengthMetrics = metrics.filter(([key]) => key !== 'textParagraphs');
const lengthMetric = ref('nonWhitespace');
const minimum = ref('');
const maximum = ref('');
const limitError = computed(() => {
    if ([minimum.value, maximum.value].some(value => value && !/^\d{1,9}$/.test(value))) {
        return '请输入 0 至 999999999 的整数。';
    }
    if (minimum.value && maximum.value && Number(minimum.value) > Number(maximum.value)) {
        return '最少数量不能大于最多数量。';
    }
    return '';
});
const activeLimits = computed(() => !limitError.value && Boolean(minimum.value || maximum.value));

function lengthResult(values) {
    const count = values[lengthMetric.value];
    const minimumCount = Number(minimum.value);
    const maximumCount = Number(maximum.value);
    if (minimum.value && count < minimumCount) return `还差 ${formatter.format(minimumCount - count)}`;
    if (maximum.value && count > maximumCount) return `超出 ${formatter.format(count - maximumCount)}`;
    return '符合篇幅要求';
}

/** 从统计表直接定位时，将当前统计范围切到所点章节，返回后继续核对。@author WangYunL */
function locateHeading(heading) {
    scope.value = heading.number;
    emit('locate', heading);
}

/** 导出同一个已保存版本的全部统计范围，标题沿用共享 CSV 文本保护。@author WangYunL */
function download() {
    const header = ['统计范围', '标题序号', '标题层级', '标题', ...metrics.map(([, label]) => label), '文档名', '文档版本'];
    const values = rows.value.map(row => [
        row.kind, row.heading?.number, row.heading?.level, row.heading?.title,
        ...metrics.map(([key]) => row.counts[key]), props.filename, props.revision
    ]);
    const csv = new Blob([encodeComparisonCsv([header, ...values])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(props.filename, '-正文统计.csv'));
}
</script>

<style scoped>
.word-statistics { display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px; }
.word-statistics label { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.word-statistics select { max-width: 100%; min-width: 0; }
.word-statistics__actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.word-statistics__actions label { flex: 1 1 260px; min-width: 0; }
.word-statistics__metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 8px; margin: 0; }
.word-statistics__metrics div { padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.word-statistics__metrics dt { color: var(--office-muted); }
.word-statistics__metrics dd { margin: 4px 0 0; font-size: 20px; font-variant-numeric: tabular-nums; }
/* 窄屏仅在表格容器内滚动，弹窗宽度由视口决定。@author WangYunL */
.word-statistics__overview { min-width: 0; }
.word-statistics__overview summary { cursor: pointer; width: fit-content; }
.word-statistics__limits { display: flex; flex-wrap: wrap; gap: 8px 12px; margin: 8px 0; }
.word-statistics__limits input { width: 9ch; min-height: 28px; padding: 2px 4px; border: 1px solid var(--office-line);
    border-radius: 4px; background: var(--el-bg-color); color: var(--office-ink); }
.word-statistics__scroll { max-height: 280px; overflow: auto; margin-top: 8px; border: 1px solid var(--office-line); }
.word-statistics__scroll table { width: 100%; min-width: 560px; border-collapse: separate; border-spacing: 0; }
.word-statistics__scroll thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.word-statistics__scroll :is(th, td) { padding: 6px 8px; border-block-end: 1px solid var(--office-line); text-align: start; }
.word-statistics__scroll tbody th { max-width: 240px; overflow-wrap: anywhere; }
.word-statistics__heading { padding: 0; border: 0; background: transparent; color: var(--el-color-primary); font: inherit; text-align: start; text-decoration: underline; overflow-wrap: anywhere; cursor: pointer; }
.word-statistics__heading:disabled { color: var(--el-text-color-disabled); cursor: default; }
.word-statistics__scroll td { text-align: end; font-variant-numeric: tabular-nums; }
.word-statistics .form-help { margin: 0; }
</style>
