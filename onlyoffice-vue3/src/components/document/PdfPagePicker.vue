<template>
    <ElDialog v-model="visible" title="缩略图选页" class="document-dialog pdf-page-picker"
        width="min(1060px, calc(100% - 20px))" append-to-body destroy-on-close>
        <p v-if="source" class="picker-file" :title="source.file.name">{{ source.file.name }}</p>
        <p v-if="loading" role="status">正在读取 PDF…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <div v-if="pdf" class="picker-layout">
            <section class="picker-source" aria-label="来源页">
                <div class="picker-toolbar">
                    <strong>来源页</strong>
                    <span role="status">{{ firstPage }}–{{ lastPage }} / {{ pdf.numPages }} 页</span>
                </div>
                <div class="picker-toolbar picker-browse">
                    <ElButton :disabled="firstPage === 1" @click="screen--">上一屏</ElButton>
                    <ElButton :disabled="lastPage >= pdf.numPages" @click="screen++">下一屏</ElButton>
                    <form class="picker-jump" @submit.prevent="jump">
                        <input v-model.number="jumpPage" type="number" min="1" :max="pdf.numPages" required aria-label="跳到源页" />
                        <ElButton native-type="submit">跳页</ElButton>
                    </form>
                    <ElButton :disabled="!unselected.length || chosen.length + unselected.length > limit" @click="append(unselected)">本屏全选</ElButton>
                </div>
                <div class="picker-toolbar picker-browse" role="group" aria-label="按页码批量选页">
                    <ElButton :disabled="limit === 0" @click="selectParity(1)">仅选奇数页</ElButton>
                    <ElButton :disabled="limit === 0 || pdf.numPages < 2" @click="selectParity(2)">仅选偶数页</ElButton>
                </div>
                <p class="picker-shortcut">
                    {{ rangeAnchor ? '连选起点为第 ' + rangeAnchor + ' 页，可按住 Shift 点击另一页。' : '先点击一页，再按住 Shift 点击另一页，可跨屏连选。' }}
                </p>
                <p v-if="selectionError" class="document-dialog__error" role="alert">{{ selectionError }}</p>
                <ul ref="thumbnailGrid" class="picker-grid">
                    <li v-for="number in screenPages" :key="number">
                        <button type="button" class="picker-thumbnail"
                            :aria-label="`源第 ${number} 页`" :aria-pressed="counts.has(number)"
                            :data-source-page="number" :aria-description="blankCandidates.has(number) ? '疑似空白页' : undefined"
                            :disabled="!counts.has(number) && chosen.length >= limit" @click="toggle(number, $event)">
                            <span class="picker-image">
                                <img v-if="images[number]" :src="images[number]" alt="" draggable="false" />
                                <span v-else-if="images[number] === null">缩略图暂不可用</span>
                                <span v-else>渲染中…</span>
                            </span>
                            <span class="picker-thumbnail__caption">
                                <span>第 {{ number }} 页</span>
                                <span v-if="counts.has(number)" class="picker-badge">已选{{ counts.get(number) > 1 ? ' ×' + counts.get(number) : '' }}</span>
                                <span v-if="blankCandidates.has(number)" class="picker-blank-badge">疑似空白</span>
                            </span>
                        </button>
                    </li>
                </ul>
            </section>
            <section class="picker-order" aria-label="待输出页">
                <div class="picker-toolbar">
                    <strong>待输出页</strong>
                    <span role="status">已选 {{ chosen.length }} / {{ limit }} 页</span>
                </div>
                <p v-if="initialNotice" class="picker-muted">{{ initialNotice }}</p>
                <p v-if="limit === 0" class="picker-muted">其他页面组已用完本次的页数额度。</p>
                <ol v-if="chosen.length" class="picker-order__pages">
                    <li v-for="(entry, index) in chosen" :key="entry.key" draggable="true" @dragstart="startDrag(entry.key, $event)"
                        @dragover.prevent @drop.prevent="dropAt(index)" @dragend="dragged = null">
                        <button type="button" :aria-pressed="active === entry.key"
                            :aria-label="`第 ${index + 1} 位，源第 ${entry.page} 页`" @click="active = entry.key">
                            <span class="picker-order__position">{{ index + 1 }}</span>第 {{ entry.page }} 页
                        </button>
                    </li>
                </ol>
                <p v-else class="picker-muted">点击左侧缩略图添加页，选页顺序会带入成品。</p>
                <div class="picker-toolbar picker-actions" role="group" aria-label="排列输出页">
                    <ElButton :disabled="activeIndex <= 0" @click="move(activeIndex, activeIndex - 1)">前移</ElButton>
                    <ElButton :disabled="activeIndex < 0 || activeIndex >= chosen.length - 1" @click="move(activeIndex, activeIndex + 1)">后移</ElButton>
                    <ElButton :disabled="activeIndex < 0 || chosen.length >= limit" @click="duplicate">复制页</ElButton>
                    <ElButton :disabled="activeIndex < 0" @click="remove">移除页</ElButton>
                    <ElButton link :disabled="!chosen.length" @click="clear">清空</ElButton>
                </div>
                <div class="picker-toolbar picker-actions" role="group" aria-label="批量排列输出页">
                    <ElButton :disabled="!canSortAscending" @click="sortPages(1)">页码升序</ElButton>
                    <ElButton :disabled="!canSortDescending" @click="sortPages(-1)">页码降序</ElButton>
                    <ElButton :disabled="chosen.length === counts.size" @click="deduplicate">去除重复页</ElButton>
                </div>
                <div class="picker-toolbar picker-actions" role="group" aria-label="选页历史">
                    <ElButton :disabled="!past.length" @click="restoreOrder(true)">撤销选页</ElButton>
                    <ElButton :disabled="!future.length" @click="restoreOrder(false)">重做选页</ElButton>
                </div>
                <PdfBlankPageReview :document-pdf="pdf" :counts="counts" :ordered-pages="orderedPages"
                    :group-limit="groupLimit" @locate="showBlankPage" @remove="removeBlankPages"
                    @marks="blankCandidates = $event" @split="applyBlankGroups" />
                <p v-if="!groupLimit && blankCandidates.size && splitHint" class="picker-muted">{{ splitHint }}</p>
                <p v-if="rangeError" class="document-dialog__error" role="alert">{{ rangeError }}</p>
            </section>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">取消</ElButton>
                <ElButton type="primary" :disabled="!pdf || !range || !!rangeError" @click="apply">应用选页</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onDeactivated, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { loadPdfApi, openPdfDocument } from '@/utils/pdfPreviewViewer.js';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';
import { compactPdfPageRange, expandPdfPageRanges, pdfPageRangeLimit } from '@/utils/pdfPageRanges.js';
import PdfBlankPageReview from './PdfBlankPageReview.vue';

/** 按原稿版本暂存选页，确认后可按隔页将当前组整体替换为多组。@author WangYunL 2026-12-19 */
const props = defineProps({
    groupLimit: { type: Number, default: 0 },
    splitHint: { type: String, default: '' },
    applyGroups: { type: Function, default: null }
});
const emit = defineEmits(['apply']);
const pageSize = 12;
const historyLimit = 20;
const visible = ref(false);
const source = shallowRef(null);
const pdf = shallowRef(null);
const loading = ref(false);
const error = ref('');
const screen = ref(0);
const jumpPage = ref(1);
const limit = ref(0);
const chosen = shallowRef([]);
const active = ref(null);
const past = shallowRef([]);
const future = shallowRef([]);
const images = ref({});
const thumbnailGrid = ref(null);
const blankCandidates = shallowRef(new Set());
const initialNotice = ref('');
const selectionError = ref('');
/** 连选起点由缩略图点击确定，翻屏或跳页时保留。@author WangYunL */
const rangeAnchor = ref(null);
let nextKey = 0;
let dragged = null;
let download;
let task;

const firstPage = computed(() => screen.value * pageSize + 1);
const lastPage = computed(() => Math.min(firstPage.value + pageSize - 1, pdf.value?.numPages || 0));
const screenPages = computed(() => Array.from({ length: Math.max(0, lastPage.value - firstPage.value + 1) },
    (_, index) => firstPage.value + index));
const activeIndex = computed(() => chosen.value.findIndex(entry => entry.key === active.value));
const counts = computed(() => {
    const tally = new Map();
    for (const entry of chosen.value) tally.set(entry.page, (tally.get(entry.page) || 0) + 1);
    return tally;
});
const unselected = computed(() => screenPages.value.filter(number => !counts.value.has(number)));
const canSortAscending = computed(() => chosen.value.some((item, index, entries) => index > 0 && entries[index - 1].page > item.page));
const canSortDescending = computed(() => chosen.value.some((item, index, entries) => index > 0 && entries[index - 1].page < item.page));
const orderedPages = computed(() => chosen.value.map(entry => entry.page));
const range = computed(() => compactPdfPageRange(orderedPages.value, true));
const rangeError = computed(() => range.value.length > pdfPageRangeLimit ? '页码清单过长，可将当前选页分到多个页面组。' : '');

function entry(page) {
    return { page, key: ++nextKey };
}

/** 每步记录整组页序与活动项，重复页各有独立标识。@author WangYunL */
function keepOrder(history) {
    return [...history, { entries: chosen.value, active: active.value }].slice(-historyLimit);
}

function changeOrder(entries, key) {
    if (entries.length === chosen.value.length && entries.every((item, index) => item.key === chosen.value[index].key)) return;
    past.value = keepOrder(past.value);
    future.value = [];
    chosen.value = entries;
    active.value = key;
    selectionError.value = '';
}

function restoreOrder(undo) {
    const from = undo ? past : future;
    const to = undo ? future : past;
    const previous = from.value.at(-1);
    if (!previous) return;
    to.value = keepOrder(to.value);
    from.value = from.value.slice(0, -1);
    chosen.value = previous.entries;
    active.value = previous.active;
    rangeAnchor.value = null;
    initialNotice.value = '';
    selectionError.value = '';
}

/** 按来源页码排序。去重时保留每页在当前列表首次出现的位置。@author WangYunL */
function sortPages(direction) {
    changeOrder([...chosen.value].sort((first, second) => direction * (first.page - second.page)), active.value);
}

function deduplicate() {
    const firstOccurrences = new Map();
    for (const item of chosen.value) {
        if (!firstOccurrences.has(item.page)) firstOccurrences.set(item.page, item);
    }
    const current = chosen.value[activeIndex.value];
    changeOrder([...firstOccurrences.values()], firstOccurrences.get(current?.page)?.key ?? null);
}

function append(numbers) {
    if (!numbers.length || chosen.value.length + numbers.length > limit.value) return;
    initialNotice.value = '';
    selectionError.value = '';
    const added = numbers.map(entry);
    changeOrder([...chosen.value, ...added], added.at(-1).key);
}

/** Shift 沿起止方向追加未选页，现有顺序和重复页留在原位。@author WangYunL */
function appendRange(first, last) {
    const direction = first <= last ? 1 : -1;
    const missing = [];
    const available = limit.value - chosen.value.length;
    for (let page = first; page !== last + direction; page += direction) {
        if (counts.value.has(page)) continue;
        if (missing.length === available) {
            selectionError.value = '连选范围超过本组剩余页数，请缩小范围或先移除已有页。';
            return;
        }
        missing.push(page);
    }
    append(missing);
}

function toggle(number, event) {
    selectionError.value = '';
    if (event.shiftKey) {
        rangeAnchor.value ??= number;
        appendRange(rangeAnchor.value, number);
        return;
    }
    rangeAnchor.value = number;
    if (counts.value.has(number)) {
        removePages(new Set([number]));
    } else {
        append([number]);
    }
}

/** 奇偶选择按整份 PDF 的源页码计算，校验额度后再替换当前队列。@author WangYunL */
function selectParity(first) {
    const count = Math.floor((pdf.value.numPages - first) / 2) + 1;
    if (count > limit.value) {
        selectionError.value = '整份 PDF 的' + (first === 1 ? '奇数页' : '偶数页') + '共 ' + count + ' 页，超过本组可用额度。';
        return;
    }
    const entries = Array.from({ length: count }, (_, index) => entry(first + 2 * index));
    initialNotice.value = '';
    rangeAnchor.value = null;
    changeOrder(entries, entries.at(-1)?.key ?? null);
}

function move(from, to) {
    if (from < 0 || from === to || to < 0 || to >= chosen.value.length) return;
    const entries = [...chosen.value];
    const [item] = entries.splice(from, 1);
    entries.splice(to, 0, item);
    changeOrder(entries, item.key);
}

function startDrag(key, event) {
    if (!event.dataTransfer) return;
    dragged = key;
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', String(key));
}

function dropAt(index) {
    if (dragged == null) return;
    move(chosen.value.findIndex(item => item.key === dragged), index);
    dragged = null;
}

function duplicate() {
    if (activeIndex.value < 0 || chosen.value.length >= limit.value) return;
    const copy = entry(chosen.value[activeIndex.value].page);
    const entries = [...chosen.value];
    entries.splice(activeIndex.value + 1, 0, copy);
    changeOrder(entries, copy.key);
}

function remove() {
    const index = activeIndex.value;
    if (index < 0) return;
    const entries = chosen.value.filter((_, position) => position !== index);
    changeOrder(entries, (entries[index] || entries.at(-1))?.key ?? null);
}

function clear() {
    changeOrder([], null);
    rangeAnchor.value = null;
    selectionError.value = '';
}

function jump() {
    if (Number.isInteger(jumpPage.value) && jumpPage.value >= 1 && jumpPage.value <= pdf.value.numPages) {
        screen.value = Math.floor((jumpPage.value - 1) / pageSize);
    }
}

/** 候选可以跨屏定位，移除时只清理勾选的当前页面组中的出现项。@author WangYunL */
async function showBlankPage(page) {
    jumpPage.value = page;
    screen.value = Math.floor((page - 1) / pageSize);
    await nextTick();
    thumbnailGrid.value?.querySelector(`[data-source-page="${page}"]`)?.scrollIntoView({ block: 'nearest' });
}

function removeBlankPages(pages) {
    removePages(new Set(pages));
}

function removePages(removed) {
    const entries = chosen.value.filter(item => !removed.has(item.page));
    const key = entries.some(item => item.key === active.value) ? active.value : entries.at(-1)?.key ?? null;
    changeOrder(entries, key);
}

/** 只展开输出额度以内的原范围，超长或非法的旧范围在取消时不变。@author WangYunL */
function seed(check) {
    clear();
    initialNotice.value = '';
    if (!check.ordered || check.count > limit.value) {
        initialNotice.value = '当前范围无法带入，可在此重新选页。';
        return;
    }
    const pages = expandPdfPageRanges(check.ordered);
    append(pages);
    jumpPage.value = pages[0] || 1;
    screen.value = Math.floor((jumpPage.value - 1) / pageSize);
}

/**
 * 记录打开时的组配置并读取已授权版本，后续确认时核对来源和原始选页。
 * @param {object} row 来源页面组。
 * @param {object} check 已解析的页码范围。
 * @param {number} remaining 扣除其他组之后的页数额度。
 * @returns {Promise<void>} 读取快照并展示缩略图，失败时提示。
 * @author WangYunL 2026-12-19
 */
async function show(row, check, remaining) {
    release();
    source.value = { ...row };
    limit.value = remaining;
    screen.value = 0;
    jumpPage.value = 1;
    seed(check);
    past.value = [];
    future.value = [];
    error.value = '';
    loading.value = true;
    visible.value = true;
    const controller = new AbortController();
    download = controller;
    try {
        const [api, blob] = await Promise.all([
            loadPdfApi(),
            request(`pdf-pages/sources/${encode(row.file.id)}/preview?revision=${encode(row.revision)}`,
                { binary: true, signal: controller.signal })
        ]);
        const data = new Uint8Array(await blob.arrayBuffer());
        if (controller.signal.aborted) return;
        task = openPdfDocument(api, { data });
        const documentPdf = await task.promise;
        if (controller.signal.aborted) return;
        if (documentPdf.numPages !== row.pageCount) throw new Error('PDF 页数与来源记录不一致，请重新加入该文件。');
        pdf.value = documentPdf;
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '暂时无法读取此 PDF 的缩略图。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

/**
 * 将隔页分组预览一次性提交到外层工作区，校验失败时保留本次选页。
 * @param {string[]} ranges 按待输出顺序生成的各段页码。
 * @returns {void} 成功时关闭弹窗，失败时显示具体原因。
 * @author WangYunL 2026-12-19
 */
function applyBlankGroups(ranges) {
    if (!pdf.value || !props.applyGroups || !source.value) return;
    const issue = props.applyGroups(source.value, ranges);
    if (issue) {
        error.value = issue;
        return;
    }
    visible.value = false;
}

/**
 * 提交普通选页结果，保留原有单个页面组操作。
 * @returns {void} 选页有效时通知外层并关闭。
 * @author WangYunL 2026-12-19
 */
function apply() {
    if (!pdf.value || !range.value || rangeError.value) return;
    emit('apply', { key: source.value.key, revision: source.value.revision, range: range.value });
    visible.value = false;
}

function release() {
    download?.abort();
    download = null;
    pdf.value = null;
    if (task) void task.destroy().catch(() => {});
    task = null;
    images.value = {};
    blankCandidates.value = new Set();
    dragged = null;
}

/** 顺序绘制当前一屏，翻页或关闭时取消尚未完成的画布任务。@author WangYunL */
watch([pdf, screen], async ([documentPdf], _, onCleanup) => {
    images.value = {};
    if (!documentPdf) return;
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    const rotation = source.value.rotation;
    for (const number of screenPages.value) {
        if (controller.signal.aborted) return;
        try {
            const image = await renderPdfPageThumbnail(documentPdf, number, rotation, controller.signal);
            if (!controller.signal.aborted) images.value[number] = image;
        } catch {
            if (!controller.signal.aborted) images.value[number] = null;
        }
    }
});
watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onDeactivated(() => { visible.value = false; });
onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 双栏在窄屏自动上下排布，按当前视口控制缩略图和队列的滚动区域。@author WangYunL */
.picker-file { color: var(--office-muted); margin: 0 0 12px; overflow-wrap: anywhere; }
.picker-layout { display: grid; grid-template-columns: minmax(0, 1fr) minmax(220px, 31%); gap: 16px; align-items: start; }
.picker-source, .picker-order { min-width: 0; border: 1px solid var(--office-line); border-radius: 8px; padding: 12px; }
.picker-toolbar { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; justify-content: space-between; }
.picker-toolbar span, .picker-muted { color: var(--office-muted); font-size: 13px; }
.picker-shortcut { margin: 8px 0 0; color: var(--office-muted); font-size: 13px; }
.picker-browse, .picker-actions { justify-content: flex-start; margin-top: 8px; }
.picker-toolbar :deep(.el-button) { margin: 0; padding-inline: 9px; }
.picker-jump { display: flex; align-items: center; gap: 4px; }
.picker-jump input { width: 64px; min-height: 30px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.picker-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(95px, 1fr)); align-items: stretch; gap: 8px; margin: 12px 0 0; padding: 0 3px 4px 0; list-style: none; max-height: 50vh; overflow-y: auto; }
.picker-thumbnail { width: 100%; height: 100%; min-width: 0; display: grid; gap: 5px; padding: 5px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); cursor: pointer; }
.picker-thumbnail[aria-pressed="true"], .picker-order button[aria-pressed="true"] { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.picker-thumbnail:disabled { opacity: .65; cursor: default; }
.picker-image { display: grid; place-items: center; height: 104px; border-radius: 4px; background: var(--office-panel, var(--office-surface)); text-align: center; color: var(--office-muted); font-size: 12px; }
.picker-image img { display: block; max-width: 100%; max-height: 104px; object-fit: contain; border: 1px solid var(--office-line); }
.picker-thumbnail__caption { display: flex; align-items: center; flex-wrap: wrap; justify-content: space-between; gap: 3px; min-height: 19px; }
.picker-badge { color: var(--el-color-primary); font-size: 12px; }
.picker-blank-badge { color: var(--el-color-warning-dark-2); font-size: 12px; }
.picker-order__pages { display: flex; flex-wrap: wrap; gap: 5px; max-height: 30vh; overflow-y: auto; padding: 3px 2px 5px; margin: 8px 0 0; list-style: none; align-content: flex-start; }
.picker-order button { cursor: pointer; }
.picker-order li button { display: inline-flex; gap: 4px; align-items: center; padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 6px; color: var(--office-ink); background: var(--office-surface); }
.picker-order__position { color: var(--office-muted); font-size: 12px; font-variant-numeric: tabular-nums; }
@media (max-width: 700px) {
    :global(.pdf-page-picker.el-dialog) { margin-block: 12px; }
    .picker-layout { grid-template-columns: minmax(0, 1fr); gap: 9px; }
    .picker-grid { max-height: 28vh; }
    .picker-order__pages { max-height: 15vh; }
}
</style>
