<template>
    <section class="text-statistics-compare" aria-label="正文统计对照">
        <div class="text-statistics-compare__actions">
            <h2>正文统计对照</h2>
            <ElButton v-if="chapterTarget.original || chapterTarget.revised" @click="emit('locate-chapters', chapterTarget)">在双栏中定位章节</ElButton>
            <ElButton :disabled="!original && !revised" @click="download">导出统计对照 CSV</ElButton>
            <ElButton v-if="hasChapters" :disabled="!canLink"
                @click="downloadChapters(chapterEntries, '-全部章节统计对照.csv')">导出全部章节对照 CSV</ElButton>
            <ElButton v-if="hasChapters" :disabled="!canLink || workbookBusy" @click="downloadChapterWorkbook()">
                导出全部章节对照 XLSX
            </ElButton>
        </div>
        <p v-if="workbookBusy" role="status">正在生成章节统计工作簿…</p>
        <p v-if="workbookError" role="alert">{{ workbookError }}</p>
        <div v-if="hasChapters" class="text-statistics-compare__scopes">
            <label v-for="side in sides" :key="side.key">{{ side.label }}章节
                <select :value="scope[side.key]" :aria-label="`${side.label}章节`" @change="selectScope(side.key, $event.target.value)">
                    <option value="all">全部正文</option>
                    <option value="none">无对应章节</option>
                    <option v-for="chapter in side.chapters" :key="chapter.number" :value="chapter.number">
                        {{ chapter.number }}. {{ chapter.title }}
                    </option>
                </select>
            </label>
            <label v-if="canLink"><input v-model="linked" type="checkbox"> 按双栏大纲配对</label>
            <label><input v-model="includeSubsections" type="checkbox"> 包含子章节</label>
        </div>
        <p>统计已保存的正文，含表格和文本框。增减量按新版减原稿计算。<template v-if="missingSide">缺少对应章节的一侧按零计算增减量。</template></p>
        <p v-if="hasChapters && !canLink">打开原位标记并载入双栏大纲后，可导出全部章节对照。</p>
        <table ref="selectedStatistics" aria-label="所选范围统计" tabindex="-1">
            <thead><tr>
                <th scope="col">指标</th>
                <th scope="col">原稿 <small>{{ comparison.originalName }}</small></th>
                <th scope="col">新版 <small>{{ comparison.revisedName }}</small></th>
                <th scope="col">增减量</th>
            </tr></thead>
            <tbody><tr v-for="row in rows" :key="row.key">
                <th scope="row">{{ row.label }}</th>
                <td>{{ row.original == null ? '—' : formatter.format(row.original) }}</td>
                <td>{{ row.revised == null ? '—' : formatter.format(row.revised) }}</td>
                <td>{{ row.delta == null ? '—' : signed.format(row.delta) }}</td>
            </tr></tbody>
        </table>
        <ComparisonChapterStatisticsOverview v-if="pairs" :entries="chapterEntries" :selected="chapterTarget"
            :include-subsections="includeSubsections" :workbook-busy="workbookBusy" @select-chapters="selectOverviewChapters"
            @export-chapters="items => downloadChapters(items, '-筛选章节统计对照.csv')" @export-workbook="downloadChapterWorkbook" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref } from 'vue';
import { ElButton } from 'element-plus';
import { message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { wordTextMetrics } from '@/utils/wordTextMetrics.js';
import { allWordChapterStatisticsRows, indexWordChapterPairs, wordChapterStatisticsEntries } from '@/utils/wordChapterStatistics.js';
import ComparisonChapterStatisticsOverview from './ComparisonChapterStatisticsOverview.vue';

/** 按比较方向展示全文或所选章节，并在同一会话内复用双栏大纲的配对。@author WangYunL */
const props = defineProps({
    data: { type: Object, required: true },
    comparison: { type: Object, required: true },
    snapshotRequest: { type: Object, required: true },
    outline: { type: Object, default: null }
});
const emit = defineEmits(['locate-chapters']);
const scope = reactive({ original: 'all', revised: 'all' });
const linked = ref(true);
const includeSubsections = ref(false);
const selectedStatistics = ref(null);
const workbookBusy = ref(false);
const workbookError = ref('');
let workbookTransfer;
const sides = computed(() => [
    { key: 'original', label: '原稿', chapters: props.data.originalChapters ?? [] },
    { key: 'revised', label: '新版', chapters: props.data.revisedChapters ?? [] }
]);
const hasChapters = computed(() => sides.value.some(side => side.chapters.length));
const canLink = computed(() => hasChapters.value && sides.value.every(({ key, chapters }) => {
    const entries = props.outline?.[key];
    return entries?.length === chapters.length && chapters.every((chapter, index) =>
        chapter.title === entries[index].title && chapter.level === entries[index].level);
}));
const pairs = computed(() => canLink.value ? indexWordChapterPairs(props.outline) : null);
const chapterEntries = computed(() => pairs.value ? wordChapterStatisticsEntries(props.data, pairs.value) : []);

/** 用对侧自己的书签找回章节，保留大纲对重名标题和未配对项的判断。@author WangYunL */
function selectScope(side, value) {
    scope[side] = value;
    if (!linked.value || !pairs.value || value === 'none') return;
    const opposite = side === 'original' ? 'revised' : 'original';
    if (value === 'all') {
        scope[opposite] = 'all';
        return;
    }
    const peer = pairs.value[side].get(Number(value));
    scope[opposite] = peer ? String(peer) : 'none';
}

function selectedChapter(side) {
    return props.data[`${side}Chapters`]?.[Number(scope[side]) - 1];
}

const chapterTarget = computed(() => ({ original: selectedChapter('original'), revised: selectedChapter('revised') }));

/** 概览的配对行直接选中两个范围，单侧条目保留缺章信息。@author WangYunL */
async function selectOverviewChapters({ original, revised }) {
    scope.original = original ? String(original.number) : 'none';
    scope.revised = revised ? String(revised.number) : 'none';
    await nextTick();
    selectedStatistics.value?.focus();
}

function statistics(side) {
    if (scope[side] === 'all') return props.data[side];
    const chapter = selectedChapter(side);
    return includeSubsections.value ? chapter?.withSubsections : chapter?.direct;
}

const original = computed(() => statistics('original'));
const revised = computed(() => statistics('revised'));
const missingSide = computed(() => Boolean(original.value) !== Boolean(revised.value));
const formatter = new Intl.NumberFormat('zh-CN');
const signed = new Intl.NumberFormat('zh-CN', { signDisplay: 'exceptZero' });
const rows = computed(() => wordTextMetrics.map(([key, label]) => {
    const before = original.value?.[key];
    const after = revised.value?.[key];
    const delta = before == null && after == null ? null : (after ?? 0) - (before ?? 0);
    return { key, label, original: before, revised: after, delta };
}));

function scopeLabel(side) {
    const heading = selectedChapter(side);
    if (heading) return `${heading.number}. ${heading.title}（${includeSubsections.value ? '含子章节' : '直属章节'}）`;
    return scope[side] === 'all' ? '全部正文' : '无对应章节';
}

/** 导出方向和绝对量两列，便于表格软件按数值汇总变化。@author WangYunL */
function download() {
    const header = ['指标', '原稿', '新版', '变化方向', '变化量', '原稿文件名', '新版文件名', '原稿统计范围', '新版统计范围'];
    const { originalName, revisedName } = props.comparison;
    const scopes = [scopeLabel('original'), scopeLabel('revised')];
    const values = rows.value.map(({ label, original, revised, delta }) => [
        label, original, revised, delta === 0 ? '持平' : (delta > 0 ? '增加' : '减少'), Math.abs(delta), originalName, revisedName, ...scopes
    ]);
    const csv = new Blob([encodeComparisonCsv([header, ...values])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(revisedName, '-正文统计对照.csv'));
}

/** 整份和筛选清单共用 CSV 格式，按传入顺序导出全部条目。@author WangYunL */
function downloadChapters(items, suffix) {
    if (!pairs.value || !items.length) return;
    const chapterRows = allWordChapterStatisticsRows(items, includeSubsections.value, props.comparison);
    const csv = new Blob([encodeComparisonCsv(chapterRows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(props.comparison.revisedName, suffix));
}

/** 只提交筛选后的行序号，服务端按同一比较快照复核并生成工作簿。@author WangYunL */
async function downloadChapterWorkbook(items) {
    if (!pairs.value || workbookBusy.value) return;
    const current = new AbortController();
    workbookTransfer = current;
    workbookBusy.value = true;
    workbookError.value = '';
    const suffix = items ? '-筛选章节统计对照.xlsx' : '-全部章节统计对照.xlsx';
    const name = comparisonExportName(props.comparison.revisedName, suffix);
    const chapterRows = items?.map(({ original, revised }) => original ? original.number : -revised.number);
    try {
        await downloadAttachment('onlyoffice/compare/text-statistics/export-xlsx', name, current.signal, {
            method: 'POST',
            json: { ...props.snapshotRequest, includeSubsections: includeSubsections.value, chapterRows }
        });
    } catch (failure) {
        if (!current.signal.aborted) workbookError.value = message(failure, '暂时无法生成章节统计工作簿，请重试。');
    } finally {
        workbookBusy.value = false;
        workbookTransfer = undefined;
    }
}

onBeforeUnmount(() => workbookTransfer?.abort());
</script>

<style scoped>
.text-statistics-compare { min-width: 0; min-height: 0; flex: 1; overflow: auto; padding: 16px; }
.text-statistics-compare__actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; }
.text-statistics-compare h2 { margin: 0; font-size: 17px; }
.text-statistics-compare p { color: var(--office-muted); }
.text-statistics-compare__scopes { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; margin-top: 12px; }
.text-statistics-compare__scopes label { display: flex; align-items: center; gap: 6px; min-width: 0; }
.text-statistics-compare__scopes select { max-width: min(58vw, 290px); }
.text-statistics-compare table { width: 100%; max-width: 920px; table-layout: fixed; border-collapse: collapse; }
.text-statistics-compare :is(th, td) { padding: 8px; border: 1px solid var(--office-line); text-align: start; overflow-wrap: anywhere; }
.text-statistics-compare thead th { background: var(--office-surface-muted, var(--office-surface)); }
.text-statistics-compare small { display: block; color: var(--office-muted); font-weight: normal; }
.text-statistics-compare td { text-align: end; font-variant-numeric: tabular-nums; }
@media (max-width: 540px) {
    .text-statistics-compare { padding: 10px; }
    .text-statistics-compare :is(th, td) { padding: 5px; }
}
</style>
