<template>
    <nav class="pdf-outline" aria-label="PDF 目录" :aria-busy="loading || locating || exporting">
        <p v-if="loading" role="status">正在读取目录…</p>
        <p v-else-if="loadError" role="alert">暂时无法读取目录。<button type="button" @click="load">重试</button></p>
        <p v-else-if="!entries.length" role="status">这份 PDF 没有可跳转的目录。</p>
        <template v-else>
            <div class="pdf-outline__controls">
                <input v-model.trim="keyword" type="search" aria-label="查找目录标题" placeholder="查找章节" maxlength="160" />
                <div class="pdf-outline__actions">
                    <button v-if="hasBranches" type="button" :disabled="Boolean(query)" @click="setDepth(0)">全部折叠</button>
                    <button v-if="hasBranches" type="button" :disabled="Boolean(query)" @click="setDepth(Infinity)">全部展开</button>
                    <button type="button" :disabled="locating || exporting || !page" @click="revealCurrent">定位当前章节</button>
                </div>
                <div v-if="exportFileName" class="pdf-outline__actions">
                    <select v-model="exportScope" aria-label="目录导出范围" :disabled="exporting">
                        <option value="all">完整目录</option>
                        <option value="search" :disabled="!searchResults.count">搜索结果及上级章节</option>
                        <option value="branch" :disabled="selected === null">当前章节分支</option>
                    </select>
                    <template v-if="!exporting">
                        <button type="button" :disabled="locating || !exportEntries.length" @click="exportOutline('csv')">
                            {{ exportScope === 'all' ? '导出完整目录 CSV' : '导出 CSV' }}
                        </button>
                        <button type="button" :disabled="locating || !exportEntries.length" @click="exportOutline('md')">导出 Markdown</button>
                    </template>
                    <button v-else type="button" @click="cancelExport">取消导出</button>
                </div>
            </div>
            <p v-if="locating" role="status">正在核对目录页码…</p>
            <p v-if="exporting" role="status">正在整理目录页码…</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <p v-if="query" role="status">{{ searchResults.count ? '匹配 ' + searchResults.count + ' 个标题' : '没有匹配的目录标题' }}</p>
            <ul v-if="visibleEntries.length" class="pdf-outline__entries">
                <li v-for="entry in visibleEntries" :key="entry.id"
                    :style="{ '--indent': Math.min(entry.depth, 6) }" :data-outline-id="entry.id">
                    <button v-if="entry.hasChildren && !query" type="button" class="pdf-outline__branch"
                        :aria-label="(collapsed.has(entry.id) ? '展开 ' : '折叠 ') + entry.title"
                        :aria-expanded="!collapsed.has(entry.id)" @click="toggle(entry.id)">
                        <span aria-hidden="true">{{ collapsed.has(entry.id) ? '▸' : '▾' }}</span>
                    </button>
                    <button v-if="entry.dest" type="button" class="pdf-outline__entry" :disabled="exporting"
                        :aria-current="entry.id === selected ? 'location' : undefined" @click="open(entry)">{{ entry.title }}</button>
                    <span v-else class="pdf-outline__label">{{ entry.title }}</span>
                </li>
            </ul>
        </template>
    </nav>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { collectPdfOutline, pdfOutlinePage } from '@/utils/pdfPreviewViewer.js';
import { comparisonExportName } from '@/utils/comparisonExportFiles.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { encodePdfOutlineCsv, encodePdfOutlineMarkdown, pdfOutlineExportRows, selectPdfOutlineBranch } from '@/utils/pdfOutlineExport.js';

/** 目录只从当前 PDF 快照读取，独立保留展开和筛选状态。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true }, page: Number, active: Boolean,
    exportFileName: String, pageLabels: { type: Array, default: () => [] }
});
const emit = defineEmits(['page']);
const entries = shallowRef([]);
const collapsed = shallowRef(new Set());
const keyword = ref('');
const query = computed(() => keyword.value.toLowerCase());
const notice = ref('');
const loading = ref(true);
const loadError = ref(false);
const locating = ref(false);
const exporting = ref(false);
const exportScope = ref('all');
const selection = shallowRef(null);
/** 对照筛选后可能暂时没有当前页，只有已选目录项才能高亮。@author WangYunL */
const selected = computed(() => selection.value && selection.value.page === props.page ? selection.value.id : null);
const byId = computed(() => new Map(entries.value.map(entry => [entry.id, entry])));
const hasBranches = computed(() => entries.value.some(entry => entry.hasChildren));
let operation = 0;
let disposed = false;
let pageIndex;
const destinationPages = new Map();

/** 逆序处理，命中条目的父级先标记后遍历，仅显示命中和必要的祖先标题。@author WangYunL */
const searchResults = computed(() => {
    const ids = new Set();
    let count = 0;
    if (!query.value) return { ids, count };
    for (let index = entries.value.length - 1; index >= 0; index--) {
        const entry = entries.value[index];
        if (entry.title.toLowerCase().includes(query.value)) {
            count++;
            ids.add(entry.id);
        }
        if (ids.has(entry.id) && entry.parent !== null) ids.add(entry.parent);
    }
    return { ids, count };
});

const visibleEntries = computed(() => {
    if (query.value) return entries.value.filter(entry => searchResults.value.ids.has(entry.id));
    const openParents = new Set([null]);
    return entries.value.filter(entry => {
        if (!openParents.has(entry.parent)) return false;
        if (entry.hasChildren && !collapsed.value.has(entry.id)) openParents.add(entry.id);
        return true;
    });
});

/** 导出范围不取决于折叠状态；搜索结果包含父级以保留层级。@author WangYunL */
const exportEntries = computed(() => {
    if (exportScope.value === 'search') return entries.value.filter(entry => searchResults.value.ids.has(entry.id));
    if (exportScope.value === 'branch') return selectPdfOutlineBranch(entries.value, selected.value);
    return entries.value;
});

async function load() {
    loading.value = true;
    loadError.value = false;
    try {
        const raw = await props.documentPdf.getOutline();
        if (!disposed) entries.value = collectPdfOutline(raw);
    } catch {
        if (!disposed) loadError.value = true;
    } finally {
        loading.value = false;
    }
}

/** 搜索期间不改变原展开状态，清空后恢复目录树。@author WangYunL */
function setDepth(depth) {
    collapsed.value = new Set(entries.value.filter(entry => entry.hasChildren && entry.depth >= depth).map(entry => entry.id));
}

function toggle(id) {
    const updated = new Set(collapsed.value);
    if (updated.has(id)) updated.delete(id);
    else updated.add(id);
    collapsed.value = updated;
}

/** 目录跳转与位置索引共用已解析页号，同一个目标无需重复读取。@author WangYunL */
function resolvePage(entry) {
    if (!destinationPages.has(entry.id)) {
        const pending = pdfOutlinePage(props.documentPdf, entry.dest).catch(() => {
            destinationPages.delete(entry.id);
            return null;
        });
        destinationPages.set(entry.id, pending);
    }
    return destinationPages.get(entry.id);
}

async function open(entry) {
    const current = ++operation;
    locating.value = false;
    notice.value = '';
    const page = await resolvePage(entry);
    if (disposed || current !== operation || !props.active) return;
    if (page) {
        selection.value = { id: entry.id, page };
        emit('page', page);
    } else {
        notice.value = '暂时无法跳转到该章节。';
    }
}

/** 导出与定位共用分批解析，侧栏关闭或者任务取消后不继续读取下批。@author WangYunL */
async function resolveOutlinePages(targets, current) {
    const byEntry = new Map();
    for (let start = 0; start < targets.length; start += 32) {
        const batch = targets.slice(start, start + 32);
        const pages = await Promise.all(batch.map(resolvePage));
        if (disposed || !props.active || current !== operation) return null;
        pages.forEach((page, position) => byEntry.set(batch[position].id, page));
    }
    return byEntry;
}

/** 同页取最深的第一条章节。@author WangYunL */
async function buildPageIndex(current) {
    const targets = entries.value.filter(entry => entry.dest);
    const pages = await resolveOutlinePages(targets, current);
    if (!pages) return null;
    const index = new Map();
    for (const entry of targets) {
        const page = pages.get(entry.id);
        if (page && (index.get(page)?.depth ?? -1) < entry.depth) index.set(page, entry);
    }
    return index;
}

/** 固定提交时的可导出目录和格式，保留分组和无法解析的目标。@author WangYunL */
async function exportOutline(format) {
    if (!props.exportFileName || !props.active || exporting.value || locating.value || !exportEntries.value.length) return;
    const current = ++operation;
    const source = exportEntries.value;
    const scope = exportScope.value;
    exporting.value = true;
    notice.value = '';
    try {
        const pages = await resolveOutlinePages(source.filter(entry => entry.dest), current);
        if (!pages || disposed || !props.active || current !== operation || !props.exportFileName) return;
        const rows = pdfOutlineExportRows(source, pages, props.pageLabels);
        const markdown = format === 'md';
        const body = markdown ? encodePdfOutlineMarkdown(rows) : encodePdfOutlineCsv(rows);
        const media = markdown ? 'text/markdown;charset=utf-8' : 'text/csv;charset=utf-8';
        const suffixes = { all: '书签目录', search: '搜索目录', branch: '章节目录' };
        saveDownload(new Blob([body], { type: media }), comparisonExportName(props.exportFileName, `-${suffixes[scope]}.${format}`));
        notice.value = `已导出 ${source.length} 个目录条目。`;
    } catch {
        if (!disposed && props.active && current === operation) notice.value = '暂时无法导出目录，请重试。';
    } finally {
        if (current === operation) exporting.value = false;
    }
}

function cancelExport() {
    operation++;
    exporting.value = false;
    notice.value = '已取消目录导出。';
}

/** 定位目录行而不翻正文，展开对应祖先，并清除可能挡住当前位置的搜索。@author WangYunL */
async function revealCurrent(event) {
    const panel = event.currentTarget.closest('nav');
    const current = ++operation;
    locating.value = true;
    notice.value = '';
    const index = pageIndex ?? await buildPageIndex(current);
    if (!index || current !== operation || disposed || !props.active) return;
    pageIndex = index;
    locating.value = false;
    let nearest = 0;
    for (const number of index.keys()) {
        if (number <= props.page && number > nearest) nearest = number;
    }
    const target = index.get(nearest);
    if (!target) {
        notice.value = '当前页之前没有可定位的章节。';
        return;
    }
    const updated = new Set(collapsed.value);
    for (let item = target; item; item = byId.value.get(item.parent)) updated.delete(item.id);
    collapsed.value = updated;
    keyword.value = '';
    selection.value = { id: target.id, page: props.page };
    await nextTick();
    if (disposed || current !== operation || !props.active) return;
    const row = panel?.querySelector(`[data-outline-id="${target.id}"] .pdf-outline__entry`);
    row?.focus({ preventScroll: true });
    row?.scrollIntoView({ block: 'nearest' });
}

watch(() => props.active, active => {
    if (active) return;
    operation++;
    locating.value = false;
    exporting.value = false;
});
onMounted(load);
onBeforeUnmount(() => { disposed = true; });
</script>

<style scoped>
/* 标题可完整换行，展开箭头与标题跳转独立操作。@author WangYunL */
.pdf-outline { max-height: min(56dvh, 780px); overflow: auto; border-inline-end: 1px solid var(--office-line); }
.pdf-outline p, .pdf-outline__controls { margin: 7px; }
.pdf-outline__controls { display: grid; gap: 5px; }
.pdf-outline button, .pdf-outline input, .pdf-outline select {
    padding: 5px 8px; border-radius: 6px; border: 1px solid var(--office-line);
    color: var(--office-ink); background: var(--office-surface); font: inherit;
}
.pdf-outline button:disabled { opacity: .5; }
.pdf-outline__controls input { width: 100%; min-width: 0; box-sizing: border-box; }
.pdf-outline__actions { display: flex; flex-wrap: wrap; gap: 5px; }
.pdf-outline__entries { margin: 0; list-style: none; padding: 4px 6px; }
.pdf-outline__entries li { display: flex; align-items: start; padding-inline-start: calc(var(--indent) * 8px); gap: 3px; }
.pdf-outline__entry, .pdf-outline__label { flex: 1; min-width: 0; text-align: start; overflow-wrap: anywhere; }
.pdf-outline__label { padding: 5px 8px; }
.pdf-outline__entry[aria-current] { background: var(--el-color-primary-light-9); border-color: var(--el-color-primary-light-5); }
@media (max-width: 640px) {
    .pdf-outline { max-height: 30dvh; border: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
