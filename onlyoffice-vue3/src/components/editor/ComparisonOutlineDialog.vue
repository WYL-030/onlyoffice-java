<template>
    <ElDialog v-model="visible" :title="hasHeadings ? '双栏章节大纲' : '核对进度'" class="document-dialog" width="min(920px, calc(100% - 28px))"
        append-to-body destroy-on-close>
        <div class="outline-dialog">
            <section class="outline-dialog__progress" aria-label="整份比较核对进度">
                <div class="outline-dialog__row">
                    <strong>整份比较</strong>
                    <span v-if="reviewLoading" role="status">正在读取核对状态…</span>
                    <span v-else aria-live="polite">{{ summaryText(totals) }}</span>
                </div>
                <progress v-if="reviewReady && totals.total" :max="totals.total" :value="totals.checked" aria-label="整份比较已核对进度" />
                <div v-if="reviewError" class="outline-dialog__row">
                    <span role="status">{{ reviewError }}</span>
                    <ElButton :disabled="reviewLoading" @click="emit('reload-review')">重新读取核对记录</ElButton>
                </div>
            </section>
            <div v-if="changes.length" class="outline-dialog__actions" role="group" aria-label="核对进度视图">
                <button type="button" :aria-pressed="grouping === 'chapter'" @click="grouping = 'chapter'">按章节</button>
                <button type="button" :aria-pressed="grouping === 'type'" @click="grouping = 'type'">按类型</button>
                <button type="button" :aria-pressed="grouping === 'scope'" @click="grouping = 'scope'">按部位</button>
            </div>
            <p v-if="grouping === 'scope'" class="outline-dialog__meta">一条差异涉及多个部位时，会显示在对应各组中。整份比较只计一次。</p>
            <ul v-if="grouping !== 'chapter'" class="outline-dialog__group-list" :aria-label="grouping === 'type' ? '按类型核对进度' : '按部位核对进度'">
                <li v-for="entry in groupedProgress" :key="entry.key" class="outline-dialog__row">
                    <div class="outline-dialog__group">
                        <strong>{{ entry.label }}</strong>
                        <span class="outline-dialog__meta">{{ summaryText(entry.counts) }}</span>
                    </div>
                    <div class="outline-dialog__actions">
                        <button type="button" :aria-label="'查看差异 ' + entry.label" @click="selectGroup(entry, false)">查看差异</button>
                        <button v-if="reviewReady && entry.counts.remaining" type="button" :aria-label="'继续核对 ' + entry.label"
                            :disabled="!ready || !entry.counts.firstPending" @click="selectGroup(entry, true)">继续核对</button>
                    </div>
                </li>
            </ul>
            <div v-if="grouping === 'chapter' && unassigned.total" class="outline-dialog__row outline-dialog__unassigned" aria-label="未归属章节">
                <div class="outline-dialog__group">
                    <strong>未归属章节</strong>
                    <span class="outline-dialog__meta">{{ summaryText(unassigned) }}</span>
                </div>
                <div class="outline-dialog__actions">
                    <button type="button" aria-label="查看未归属章节差异" @click="selectChapter(unassignedChapter)">查看差异</button>
                    <button v-if="reviewReady" type="button" aria-label="核对未归属章节"
                        :disabled="!ready || !unassigned.firstPending" @click="startReview(unassignedChapter)">继续核对</button>
                </div>
            </div>
            <div v-if="grouping === 'chapter' && hasHeadings" class="outline-dialog__controls">
                <label class="outline-dialog__search">搜索标题
                    <input v-model="query" type="search" maxlength="160" />
                </label>
                <label class="outline-dialog__search">显示章节
                    <select v-model="showMode">
                        <option value="all">全部标题</option>
                        <option value="changed">有差异</option>
                        <option value="pending" :disabled="!reviewReady">有未核对</option>
                    </select>
                </label>
            </div>
            <p v-if="grouping === 'chapter' && hasHeadings" class="outline-dialog__meta">各章节包含下级小节，同一章内的两侧差异按条目去重。</p>
            <div v-if="grouping === 'chapter' && hasHeadings" class="outline-dialog__pair">
                <section v-for="side in sides" :key="side.key" class="outline-dialog__side" :aria-label="side.label + '章节'">
                    <strong>{{ side.label }}<span class="outline-dialog__meta">（{{ side.headings.length }}）</span></strong>
                    <ul v-if="side.headings.length" class="outline-dialog__items">
                        <li v-for="heading in pageItems(side)" :key="heading[side.key + 'Bookmark']">
                            <button type="button" class="outline-dialog__locate" :disabled="!ready" :style="{ paddingInlineStart: indent(heading) }"
                                @click="select(heading)">
                                <span>{{ heading.title }}</span>
                                <small>{{ heading.originalBookmark && heading.revisedBookmark ? '定位两侧' : '定位本侧' }}</small>
                            </button>
                            <div class="outline-dialog__row outline-dialog__chapter" :style="{ paddingInlineStart: indent(heading) }">
                                <span class="outline-dialog__meta">{{ summaryText(progress(heading)) }}</span>
                                <div class="outline-dialog__actions">
                                    <button type="button" :aria-label="`查看本章差异 ${heading.title}`" @click="selectChapter(heading)">本章差异</button>
                                    <button v-if="reviewReady && progress(heading).remaining" type="button" :aria-label="`继续核对 ${heading.title}`"
                                        title="显示本章全部未核对项并定位第一处" :disabled="!ready || !progress(heading).firstPending"
                                        @click="startReview(heading)">继续核对</button>
                                </div>
                            </div>
                        </li>
                    </ul>
                    <p v-else class="outline-dialog__meta">{{ query || showMode !== 'all' ? '没有匹配的标题' : '暂无大纲标题' }}</p>
                    <nav v-if="pageCount(side) > 1" :aria-label="side.label + '大纲分页'" class="outline-dialog__pages">
                        <ElButton :disabled="pages[side.key] === 0" @click="pages[side.key]--">上一页</ElButton>
                        <span>{{ pages[side.key] + 1 }} / {{ pageCount(side) }}</span>
                        <ElButton :disabled="pages[side.key] + 1 >= pageCount(side)" @click="pages[side.key]++">下一页</ElButton>
                    </nav>
                </section>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { comparisonChapterKey, comparisonChapterProgress, unassignedComparisonChapter } from '@/utils/comparisonChapterProgress.js';
import { comparisonChangeLabels, comparisonChangeScopes, comparisonScopeLabels } from '@/utils/comparisonChanges.js';

/** 按两侧各自的标题顺序显示并分页，定位不会写入差异的核对或续看记录。@author WangYunL */
const props = defineProps({
    outline: { type: Object, required: true }, chapterIndex: { type: Map, required: true }, changes: { type: Array, required: true },
    reviewed: { type: Set, required: true }, ready: Boolean, reviewReady: Boolean, reviewLoading: Boolean, reviewError: String
});
const emit = defineEmits(['locate', 'filter-chapter', 'review-chapter', 'filter-differences', 'reload-review']);
const visible = ref(false);
const grouping = ref('chapter');
const query = ref('');
const showMode = ref('all');
const pages = reactive({ original: 0, revised: 0 });
const pageSize = 80;
const unassignedChapter = unassignedComparisonChapter;
const hasHeadings = computed(() => Boolean(props.outline.original?.length || props.outline.revised?.length));
const emptyProgress = { total: 0, checked: 0, remaining: 0 };
const totals = computed(() => comparisonChapterProgress(props.changes, props.reviewed));
/** 部位沿用清单的双侧归类，整份比较仍按不同差异条目统计。@author WangYunL */
const groupedProgress = computed(() => {
    const byScope = grouping.value === 'scope';
    const labels = byScope ? comparisonScopeLabels : comparisonChangeLabels;
    const groups = new Map();
    for (const change of props.changes) {
        for (const key of byScope ? comparisonChangeScopes(change) : [change.type]) {
            if (!groups.has(key)) groups.set(key, []);
            groups.get(key).push(change);
        }
    }
    return Object.entries(labels).filter(([key]) => groups.has(key)).map(([key, label]) =>
        ({ key, label, counts: comparisonChapterProgress(groups.get(key), props.reviewed) }));
});
const chapterProgress = computed(() => {
    const result = new Map();
    for (const [key, items] of props.chapterIndex) result.set(key, comparisonChapterProgress(items, props.reviewed));
    return result;
});
const unassigned = computed(() => chapterProgress.value.get(unassignedChapter.key) || emptyProgress);
const sides = computed(() => {
    const match = query.value.trim().toLocaleLowerCase();
    return [
        { key: 'original', label: '原稿', headings: props.outline.original || [] },
        { key: 'revised', label: '新版', headings: props.outline.revised || [] }
    ].map(side => ({ ...side, headings: side.headings.filter(heading => {
        if (match && !heading.title.toLocaleLowerCase().includes(match)) return false;
        if (showMode.value === 'changed') return progress(heading).total > 0;
        if (showMode.value === 'pending') return props.reviewReady && progress(heading).remaining > 0;
        return true;
    }) }));
});

function progress(heading) {
    return chapterProgress.value.get(comparisonChapterKey(heading)) || emptyProgress;
}

function summaryText(counts) {
    return props.reviewReady ? `已核对 ${counts.checked} / ${counts.total} 处 · 未核对 ${counts.remaining} 处` : `共 ${counts.total} 处差异`;
}

function indent(heading) {
    return 7 + (heading.level - 1) * 8 + 'px';
}

function pageItems(side) {
    const start = pages[side.key] * pageSize;
    return side.headings.slice(start, start + pageSize);
}
function pageCount(side) {
    return Math.ceil(side.headings.length / pageSize);
}
function resetPages() {
    pages.original = 0;
    pages.revised = 0;
}
function show() {
    grouping.value = hasHeadings.value || !props.changes.length ? 'chapter' : 'type';
    query.value = '';
    showMode.value = 'all';
    resetPages();
    visible.value = true;
}
function select(heading) {
    visible.value = false;
    emit('locate', heading);
}
function selectChapter(heading) {
    visible.value = false;
    emit('filter-chapter', heading);
}

function startReview(heading) {
    if (!props.ready || !props.reviewReady || !progress(heading).firstPending) return;
    visible.value = false;
    emit('review-chapter', heading);
}

function selectGroup(entry, pending) {
    if (pending && (!props.ready || !props.reviewReady || !entry.counts.firstPending)) return;
    visible.value = false;
    emit('filter-differences', {
        type: grouping.value === 'type' ? entry.key : 'all',
        part: grouping.value === 'scope' ? entry.key : 'all',
        target: pending ? entry.counts.firstPending : undefined
    });
}

watch([query, showMode], resetPages);
watch(() => props.reviewReady, available => { if (!available && showMode.value === 'pending') showMode.value = 'all'; });
watch(sides, data => {
    for (const side of data) pages[side.key] = Math.min(pages[side.key], Math.max(0, pageCount(side) - 1));
});
defineExpose({ show });
</script>

<style scoped>
.outline-dialog__group-list { display: grid; gap: 6px; list-style: none; margin: 0; padding: 0; }
.outline-dialog__group-list li { padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; }
/* 标题可换行，两个大纲保留各自的层级和滚动位置。@author WangYunL */
.outline-dialog { display: grid; gap: 10px; }
.outline-dialog p { margin: 0; }
.outline-dialog__progress, .outline-dialog__unassigned { border: 1px solid var(--office-line); border-radius: 6px; padding: 8px 10px; }
.outline-dialog__progress progress { display: block; width: 100%; height: 8px; margin-top: 5px; accent-color: var(--office-accent); }
.outline-dialog__controls, .outline-dialog__row, .outline-dialog__group, .outline-dialog__actions { display: flex; align-items: center; gap: 6px 10px; flex-wrap: wrap; }
.outline-dialog__row { justify-content: space-between; }
.outline-dialog__group { min-width: 0; }
.outline-dialog__search { display: flex; align-items: center; gap: 8px; }
.outline-dialog__search:first-child { flex: 1; }
.outline-dialog__search input, .outline-dialog__search select { min-width: 0; flex: 1; padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.outline-dialog__pair { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 12px; }
.outline-dialog__side { min-width: 0; padding: 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.outline-dialog__items { list-style: none; margin: 8px 0 0; padding: 0; overflow-y: auto; max-height: 48dvh; }
.outline-dialog__items li { border-bottom: 1px solid var(--office-line); }
.outline-dialog__items button, .outline-dialog__actions button { padding-block: 6px; border: 0; text-align: start; font: inherit; color: var(--office-ink); background: var(--office-surface); cursor: pointer; }
.outline-dialog__locate { display: flex; align-items: baseline; gap: 8px; justify-content: space-between; width: 100%; }
.outline-dialog__chapter { padding: 0 5px 3px; }
.outline-dialog__actions button { padding-inline: 6px; color: var(--office-accent); font-size: 12px; }
.outline-dialog__actions button[aria-pressed=true] { background: var(--office-accent-soft); border-radius: 4px; font-weight: 600; }
.outline-dialog button:disabled { opacity: .55; cursor: default; }
.outline-dialog__items button:not(:disabled):hover, .outline-dialog__actions button:not(:disabled):hover { background: var(--office-accent-soft); }
.outline-dialog__items button span { min-width: 0; overflow-wrap: anywhere; }
.outline-dialog__items small, .outline-dialog__meta { color: var(--office-muted); font-size: 12px; }
.outline-dialog__items small { flex: none; }
.outline-dialog__pages { display: flex; justify-content: space-between; align-items: center; gap: 6px; margin-top: 7px; color: var(--office-muted); }
@media (max-width: 640px) {
    .outline-dialog__pair { grid-template-columns: minmax(0,1fr); }
    .outline-dialog__items { max-height: 25dvh; }
}
</style>
