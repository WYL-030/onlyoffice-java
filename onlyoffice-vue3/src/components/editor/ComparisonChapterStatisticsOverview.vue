<template>
    <details class="chapter-statistics-overview">
        <summary>展开章节篇幅概览</summary>
        <div class="chapter-statistics-overview__filters">
            <label>标题关键字 <input v-model.trim="query" type="search" maxlength="240" aria-label="章节标题关键字"></label>
            <label>统计指标
                <select v-model="metric" aria-label="概览统计指标">
                    <option v-for="[key, label] in wordTextMetrics" :key="key" :value="key">{{ label }}</option>
                </select>
            </label>
            <label>显示范围
                <select v-model="filter" aria-label="概览显示范围">
                    <option value="all">全部章节</option>
                    <option value="changed">所选指标有变化</option>
                    <option value="original">仅原稿</option>
                    <option value="revised">仅新版</option>
                </select>
            </label>
            <label>排序
                <select v-model="order" aria-label="概览排序">
                    <option value="outline">大纲顺序</option>
                    <option value="magnitude">变化幅度从大到小</option>
                    <option value="descending">净增减从大到小</option>
                    <option value="ascending">净增减从小到大</option>
                </select>
            </label>
            <ElButton :disabled="!filtered.length" @click="emit('export-chapters', filtered)">导出筛选章节 CSV</ElButton>
            <ElButton :disabled="!filtered.length || workbookBusy"
                @click="emit('export-workbook', filtered)">导出筛选章节 XLSX</ElButton>
        </div>
        <p role="status">匹配 {{ filtered.length }} / {{ entries.length }} 个章节范围</p>
        <div v-if="visible.length" class="chapter-statistics-overview__table" role="region" aria-label="两稿章节篇幅表" tabindex="0">
            <table>
                <thead><tr>
                    <th scope="col">原稿章节</th><th scope="col">原稿值</th>
                    <th scope="col">新版章节</th><th scope="col">新版值</th>
                    <th scope="col">增减量</th><th scope="col">配对状态</th><th scope="col">操作</th>
                </tr></thead>
                <tbody><tr v-for="item in visible" :key="`${item.original?.number ?? 0}-${item.revised?.number ?? 0}`">
                    <td>{{ caption(item.original) }}</td><td>{{ format(item.before) }}</td>
                    <td>{{ caption(item.revised) }}</td><td>{{ format(item.after) }}</td>
                    <td>{{ signed.format(item.delta) }}</td><td>{{ wordChapterPairLabels[item.status] }}</td>
                    <td><ElButton link :aria-current="isSelected(item) ? 'true' : undefined"
                        @click="emit('select-chapters', item)">查看统计</ElButton></td>
                </tr></tbody>
            </table>
        </div>
        <div v-if="pages > 1" class="chapter-statistics-overview__filters">
            <ElButton size="small" :disabled="page === 1" @click="page--">上一页</ElButton>
            <span>第 {{ page }} / {{ pages }} 页</span>
            <ElButton size="small" :disabled="page >= pages" @click="page++">下一页</ElButton>
        </div>
    </details>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { wordChapterPairLabels } from '@/utils/wordChapterStatistics.js';
import { wordTextMetrics } from '@/utils/wordTextMetrics.js';

/** 概览按所选指标筛选，分页控制长文档的渲染规模。@author WangYunL */
const props = defineProps({
    entries: { type: Array, required: true },
    selected: { type: Object, required: true },
    includeSubsections: Boolean,
    workbookBusy: Boolean
});
const emit = defineEmits(['select-chapters', 'export-chapters', 'export-workbook']);
const query = ref('');
const metric = ref('nonWhitespace');
const filter = ref('all');
const order = ref('outline');
const page = ref(1);
const pageSize = 25;
const formatter = new Intl.NumberFormat('zh-CN');
const signed = new Intl.NumberFormat('zh-CN', { signDisplay: 'exceptZero' });
// 数值相同时沿用原有大纲顺序，排序仅应用于当前匹配结果。@author WangYunL
const sorts = {
    magnitude: (left, right) => Math.abs(right.delta) - Math.abs(left.delta),
    descending: (left, right) => right.delta - left.delta,
    ascending: (left, right) => left.delta - right.delta
};

function format(value) {
    return value == null ? '—' : formatter.format(value);
}

function caption(chapter) {
    return chapter ? `${chapter.number}. ${chapter.title}` : '—';
}

function isSelected(item) {
    return props.selected.original?.number === item.original?.number && props.selected.revised?.number === item.revised?.number;
}

const filtered = computed(() => {
    const term = query.value.toLocaleLowerCase();
    const mode = props.includeSubsections ? 'withSubsections' : 'direct';
    const matches = props.entries.filter(({ original, revised, status }) =>
        (filter.value === 'all' || filter.value === 'changed' || filter.value === status) &&
        (!term || [original, revised].some(chapter => chapter?.title.toLocaleLowerCase().includes(term))))
        .map(item => {
            const before = item.original?.[mode]?.[metric.value];
            const after = item.revised?.[mode]?.[metric.value];
            return { ...item, before, after, delta: (after ?? 0) - (before ?? 0) };
        })
        .filter(item => filter.value !== 'changed' || item.delta !== 0);
    const compare = sorts[order.value];
    return compare ? matches.sort(compare) : matches;
});
const pages = computed(() => Math.ceil(filtered.value.length / pageSize));
const visible = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
watch([query, metric, filter, order, () => props.includeSubsections, () => props.entries], () => { page.value = 1; });
</script>

<style scoped>
.chapter-statistics-overview { max-width: 920px; margin-top: 16px; }
.chapter-statistics-overview summary { width: fit-content; cursor: pointer; font-weight: 600; }
.chapter-statistics-overview__filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-top: 8px; }
.chapter-statistics-overview__filters input { max-width: 46vw; }
.chapter-statistics-overview__table { max-width: 100%; overflow-x: auto; }
table { width: 100%; min-width: 590px; table-layout: fixed; border-collapse: collapse; }
:is(th, td) { padding: 6px; border: 1px solid var(--office-line); text-align: start; overflow-wrap: anywhere; }
thead th { background: var(--office-surface-muted, var(--office-surface)); }
th:is(:first-child, :nth-child(3)) { width: 22%; }
td:nth-child(2), td:nth-child(4), td:nth-child(5) { font-variant-numeric: tabular-nums; text-align: end; }
</style>
