<template>
    <ElDialog v-model="visible" title="提取 PDF 页面"
        :width="artifact ? 'min(1100px, calc(100% - 24px))' : 'min(520px, calc(100% - 24px))'"
        class="document-dialog" append-to-body destroy-on-close @close="close">
        <form v-show="!artifact" class="document-dialog__stack" @submit.prevent="generate(false)">
            <fieldset v-if="searchSelection" class="pdf-extract-matches" :disabled="working || expired">
                <legend>匹配页范围</legend>
                <p class="form-help">「{{ searchSelection.query }}」命中 {{ searchSelection.pages.length }} 页，去重后选取 {{ matchPages.length }} 页。</p>
                <div class="pdf-extract-context">
                    <label>每个命中页前
                        <select v-model.number="contextBefore" @change="selectMatchBatch(0)">
                            <option v-for="count in contextOptions" :key="count" :value="count">{{ count }} 页</option>
                        </select>
                    </label>
                    <label>每个命中页后
                        <select v-model.number="contextAfter" @change="selectMatchBatch(0)">
                            <option v-for="count in contextOptions" :key="count" :value="count">{{ count }} 页</option>
                        </select>
                    </label>
                </div>
            </fieldset>
            <div v-else-if="layoutSelection" class="pdf-extract-matches">
                <p role="status" class="form-help">版式筛选 · {{ layoutSelection.layout }} · 匹配 {{ matchPages.length }} 页</p>
                <p v-if="layoutSelection.unreadable" class="form-help">尺寸无法读取的 {{ layoutSelection.unreadable }} 页未纳入。</p>
            </div>
            <p v-else-if="bookmarkSelection.length" class="form-help" role="status">已带入 {{ bookmarkSelection.length }} 个书签页，页码可继续调整。</p>
            <label v-if="matchBatchCount > 1" class="pdf-extract-match-batch">{{ layoutSelection ? '版式页批次' : '匹配页批次' }}
                <select :value="matchBatch" :aria-label="layoutSelection ? '版式页批次' : '匹配页批次'" :disabled="working || expired"
                    @change="selectMatchBatch(Number($event.target.value))">
                    <option v-for="index in matchBatchCount" :key="index" :value="index - 1">
                        第 {{ index }} 批（第 {{ (index - 1) * pageLimit + 1 }}–{{ Math.min(index * pageLimit, matchPages.length) }} 个选中页）
                    </option>
                </select>
            </label>
            <details class="pdf-extract-chapters" @toggle="openChapters">
                <summary>按目录选章节</summary>
                <p v-if="chapterStatus === 'loading'" role="status">正在读取目录…</p>
                <p v-else-if="chapterError" role="alert">
                    {{ chapterError }} <ElButton link native-type="button" @click="loadChapters">重试</ElButton>
                </p>
                <template v-else-if="chapters.length">
                    <ElInput v-model.trim="chapterQuery" maxlength="160" aria-label="搜索 PDF 章节" placeholder="搜索章节名称" clearable />
                    <ul v-if="matchingChapters.length" class="pdf-extract-chapters__list" aria-label="可提取章节">
                        <li v-for="chapter in matchingChapters" :key="chapter.id">
                            <button type="button" :disabled="working || expired" @click="selectChapter(chapter)">
                                <span>{{ chapter.title }}</span><small>{{ chapterLabel(chapter) }}</small>
                            </button>
                        </li>
                    </ul>
                    <p v-else role="status">没有匹配的章节。</p>
                </template>
                <p v-else-if="chapterStatus === 'ready'" role="status">这份 PDF 没有可定位的章节，可直接填写页码。</p>
            </details>
            <fieldset v-if="!pageSelection" class="pdf-extract-presets" :disabled="working || expired">
                <legend>快速选页</legend>
                <div class="pdf-extract-presets__actions">
                    <ElButton v-for="option in presets" :key="option.key" native-type="button"
                        :aria-pressed="preset === option.key" :disabled="option.key === 'even' && pageCount < 2"
                        @click="applyPreset(option.key, 0)">{{ option.label }}</ElButton>
                    <label><input v-model="presetDescending" type="checkbox" @change="changePresetDirection">倒序提取</label>
                </div>
                <label v-if="presetPlan.batchCount > 1" class="pdf-extract-match-batch">快速选页批次
                    <select :value="presetBatch" aria-label="快速选页批次" @change="applyPreset(preset, Number($event.target.value))">
                        <option v-for="number in presetPlan.batchCount" :key="number" :value="number - 1">
                            第 {{ number }} 批 · {{ presetPlan.range(number - 1) }}
                        </option>
                    </select>
                </label>
                <p v-if="presetPlan.batchCount > 1" class="form-help">共选中 {{ presetPlan.count }} 页，可切换批次分别提取。</p>
            </fieldset>
            <label for="pdf-extract-range">源页码</label>
            <ElInput id="pdf-extract-range" v-model.trim="range" :maxlength="extractRangeLimit"
                :disabled="working || expired" placeholder="例如 1-3,5 或 9-1/2" aria-describedby="pdf-extract-help"
                @input="clearPreset" />
            <p id="pdf-extract-help" class="form-help">从 1 至 {{ pageCount }} 选择页码。按输入顺序提取，支持倒序、重复和间隔。单次最多 {{ pageLimit }} 页。</p>
            <p v-if="plan.error" class="document-dialog__error" role="alert">{{ plan.error }}</p>
            <p v-else role="status">共 {{ plan.count }} 页 · 顺序 {{ sequence }}</p>
            <label><input v-model="preserveNavigation" type="checkbox" :disabled="working || expired" /> 保留指向已提取页的目录和内部链接</label>
            <label><input v-model="preservePageLabels" type="checkbox" :disabled="working || expired" /> 保留原页码标签</label>
            <label v-if="bookmarkSelection.length">
                <input v-model="includeBookmarkNames" type="checkbox" :disabled="working || expired || !matchingBookmarks.length" />
                将 {{ matchingBookmarks.length }} 个书签名称加入成品目录
            </label>
            <p v-if="labelSequence" class="form-help">成品标签 {{ labelSequence }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="feedback" role="status">{{ feedback }}</p>
            <p v-if="working" class="form-help" role="status">正在提取 PDF 页面…</p>
            <div class="document-dialog__footer pdf-extract-actions">
                <ElButton native-type="button" @click="close">{{ working ? '取消' : '关闭' }}</ElButton>
                <ElButton native-type="button" :disabled="working || !!plan.error || expired" @click="generate(true)">
                    预览提取结果
                </ElButton>
                <ElButton native-type="submit" type="primary" :loading="working" :disabled="!!plan.error || expired">
                    下载提取 PDF
                </ElButton>
            </div>
        </form>
        <template v-if="artifact">
            <div class="pdf-extract-preview">
                <PortablePdfPreview :url="artifact.url" />
            </div>
            <div class="document-dialog__footer pdf-extract-actions">
                <ElButton @click="clearPreview">返回取页设置</ElButton>
                <ElButton type="primary" @click="savePreview">下载预览 PDF</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { attachmentName, saveDownload } from '@/utils/attachmentDownload.js';
import { compactPdfPageRange, expandPdfPageRanges, planPdfExtractionPreset, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { readPdfOutlineChapters } from '@/utils/pdfOutlineChapters.js';

/** 打开时记录来源版本和当前物理页，附件沿用该次预览的文件。@author WangYunL */
const props = defineProps({
    copySource: { type: Object, required: true },
    pageLabels: { type: Array, default: () => [] }
});
const pageLimit = 300;
const extractRangeLimit = pageLimit * 8 - 1;
const visible = ref(false);
const pageCount = ref(0);
const range = ref('');
const presets = [{ key: 'all', label: '全部页' }, { key: 'odd', label: '奇数页' }, { key: 'even', label: '偶数页' }];
const preset = ref('');
const presetBatch = ref(0);
const presetDescending = ref(false);
const presetPlan = computed(() => preset.value
    ? planPdfExtractionPreset(pageCount.value, preset.value, presetDescending.value, pageLimit)
    : { count: 0, batchCount: 0 });
const preserveNavigation = ref(true);
const preservePageLabels = ref(true);
const working = ref(false);
const expired = ref(false);
const feedback = ref('');
const error = ref('');
/** 预览阅读器独立加载，只有生成成品后才创建。@author WangYunL */
const PortablePdfPreview = defineAsyncComponent(() => import('./PortablePdfPreview.vue'));
const artifact = shallowRef(null);
const chapterStatus = ref('idle');
const chapterError = ref('');
const chapterQuery = ref('');
const chapters = shallowRef([]);
const pageSelection = shallowRef(null);
const searchSelection = computed(() => pageSelection.value?.query ? pageSelection.value : null);
const layoutSelection = computed(() => pageSelection.value?.layout ? pageSelection.value : null);
const bookmarkSelection = computed(() => pageSelection.value?.bookmarks ?? []);
const includeBookmarkNames = ref(false);
const matchBatch = ref(0);
const contextOptions = [0, 1, 2, 3, 5];
const contextBefore = ref(0);
const contextAfter = ref(0);
/** 前后相邻页以物理页号为准，到文档边界为止，重叠后按源页顺序只取一次。@author WangYunL */
const matchPages = computed(() => {
    const matched = pageSelection.value?.pages ?? [];
    if (!searchSelection.value || (!contextBefore.value && !contextAfter.value)) return matched;
    const selected = new Set();
    for (const page of matched) {
        const first = Math.max(1, page - contextBefore.value);
        const last = Math.min(pageCount.value, page + contextAfter.value);
        for (let number = first; number <= last; number++) selected.add(number);
    }
    return [...selected].sort((left, right) => left - right);
});
const matchBatchCount = computed(() => Math.ceil(matchPages.value.length / pageLimit));
let source;
let documentPdf;
let chapterRequest;
let transfer;

const plan = computed(() => {
    const checked = readPdfPageRanges(range.value, pageCount.value, true);
    return checked.count > pageLimit ? { error: '单次最多提取 ' + pageLimit + ' 页。' } : checked;
});
/** 改动页范围时，只附带成品仍包含的个人书签。@author WangYunL */
const matchingBookmarks = computed(() => {
    if (!bookmarkSelection.value.length || plan.value.error) return [];
    const pages = new Set(expandPdfPageRanges(plan.value.ordered));
    return bookmarkSelection.value.filter(item => pages.has(item.page));
});
/** 标签用于核对成品，输入及书签范围继续以物理页号计算。@author WangYunL */
const firstPages = computed(() => plan.value.error ? [] : expandPdfPageRanges(plan.value.ordered).slice(0, 8));
const sequence = computed(() => firstPages.value.join('、') + (plan.value.count > 8 ? ' …' : ''));
const labelSequence = computed(() => {
    if (!preservePageLabels.value || !props.pageLabels.length || !firstPages.value.length) return '';
    const labels = firstPages.value.map(page => {
        const label = props.pageLabels[page - 1];
        return label === '' ? '（空标签）' : label ?? String(page);
    });
    return labels.join('、') + (plan.value.count > 8 ? ' …' : '');
});
const matchingChapters = computed(() => {
    const query = chapterQuery.value.toLowerCase();
    return chapters.value.filter(chapter => chapter.title.toLowerCase().includes(query));
});

function show(pdf, page, matched = null) {
    close();
    const { id, updatedAt } = props.copySource;
    source = { id, updatedAt };
    documentPdf = pdf;
    chapterStatus.value = 'idle';
    chapterError.value = '';
    chapterQuery.value = '';
    chapters.value = [];
    pageCount.value = pdf.numPages;
    range.value = String(page);
    preset.value = '';
    presetBatch.value = 0;
    presetDescending.value = false;
    preserveNavigation.value = true;
    preservePageLabels.value = true;
    includeBookmarkNames.value = false;
    error.value = '';
    feedback.value = '';
    expired.value = false;
    pageSelection.value = matched;
    contextBefore.value = 0;
    contextAfter.value = 0;
    if (matched) selectMatchBatch(0);
    visible.value = true;
}

/** 按原页序分批处理完整匹配集合，切换时重填该批页码。@author WangYunL */
function selectMatchBatch(index) {
    matchBatch.value = index;
    const first = index * pageLimit;
    range.value = compactPdfPageRange(matchPages.value.slice(first, first + pageLimit), true);
    feedback.value = '';
    error.value = '';
}

/** 快捷选页只填写现有的物理页范围，预览及下载继续使用同一校验。@author WangYunL */
function applyPreset(mode, index) {
    preset.value = mode;
    const pages = presetPlan.value.range(index);
    if (!pages) return;
    presetBatch.value = index;
    range.value = pages;
    feedback.value = '';
    error.value = '';
}

function changePresetDirection() {
    if (preset.value) applyPreset(preset.value, 0);
}

function clearPreset() {
    preset.value = '';
    presetBatch.value = 0;
    feedback.value = '';
    error.value = '';
}

function close() {
    chapterRequest?.abort();
    chapterRequest = null;
    documentPdf = null;
    transfer?.abort();
    transfer = null;
    working.value = false;
    visible.value = false;
    clearPreview();
}

function openChapters(event) {
    if (event.currentTarget.open && chapterStatus.value === 'idle') void loadChapters();
}

/** 目录按需读取，关闭或切换来源时旧结果不会覆盖新窗口。@author WangYunL */
async function loadChapters() {
    if (!documentPdf || chapterStatus.value === 'loading') return;
    const current = new AbortController();
    chapterRequest = current;
    chapterStatus.value = 'loading';
    chapterError.value = '';
    try {
        const items = await readPdfOutlineChapters(documentPdf, current.signal);
        if (!current.signal.aborted) {
            chapters.value = items;
            chapterStatus.value = 'ready';
        }
    } catch (failure) {
        if (!current.signal.aborted) {
            chapterStatus.value = 'error';
            chapterError.value = message(failure, '暂时无法读取目录，可直接填写页码。');
        }
    }
}

function chapterLabel({ first, last }) {
    return first === last ? '第 ' + first + ' 页' : '第 ' + first + '–' + last + ' 页';
}

/** 回填后仍可按需调整范围，章节操作本身不发起下载。@author WangYunL */
function selectChapter({ first, last }) {
    clearPreset();
    range.value = first === last ? String(first) : first + '-' + last;
}

/** 预览和下载使用相同的成品请求，关窗后取消旧请求。@author WangYunL */
async function generate(preview) {
    if (working.value || expired.value || plan.value.error || !source) return;
    const current = new AbortController();
    transfer = current;
    working.value = true;
    error.value = '';
    feedback.value = '';
    try {
        const bookmarks = includeBookmarkNames.value && matchingBookmarks.value.length
            ? matchingBookmarks.value.map(item => ({ title: item.label, page: item.page, level: 1 }))
            : undefined;
        const { blob, headers } = await request(`pdf-pages/sources/${encode(source.id)}/extract`, {
            method: 'POST', json: {
                sourceUpdatedAt: source.updatedAt, pages: range.value,
                preserveNavigation: preserveNavigation.value, preservePageLabels: preservePageLabels.value, bookmarks
            }, binary: true, includeHeaders: true, signal: current.signal
        });
        if (current.signal.aborted) return;
        const name = attachmentName(headers, '提取页面.pdf');
        if (preview) {
            artifact.value = { blob, name, url: URL.createObjectURL(blob) };
        } else {
            saveDownload(blob, name);
            feedback.value = '提取完成，已开始下载。';
        }
    } catch (failure) {
        if (!current.signal.aborted) {
            expired.value = failure?.status === 409;
            error.value = message(failure, '无法提取 PDF 页面，请重试。');
        }
    } finally {
        if (current === transfer) {
            transfer = null;
            working.value = false;
        }
    }
}

/** 下载已显示的文件，无需再次读取或生成。@author WangYunL */
function savePreview() {
    if (artifact.value) saveDownload(artifact.value.blob, artifact.value.name);
}

function clearPreview() {
    if (artifact.value) URL.revokeObjectURL(artifact.value.url);
    artifact.value = null;
}

onBeforeUnmount(close);
defineExpose({ show, close });
</script>

<style scoped>
/* 允许完整章节路径自然换行，目录独立滚动。@author WangYunL */
.pdf-extract-chapters summary { cursor: pointer; }
.pdf-extract-matches { min-width: 0; margin: 0; padding: 6px 8px 8px; border: 1px solid var(--office-line); border-radius: 6px; overflow-wrap: anywhere; }
.pdf-extract-matches .form-help { margin: 0 0 5px; }
.pdf-extract-presets { min-width: 0; margin: 0; padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 6px; }
.pdf-extract-presets__actions { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.pdf-extract-presets__actions :deep(.el-button) { margin: 0; }
.pdf-extract-presets__actions :deep([aria-pressed="true"]) { color: var(--el-color-primary); border-color: var(--el-color-primary); }
.pdf-extract-presets .form-help { margin: 4px 0 0; }
.pdf-extract-context { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 115px), 1fr)); gap: 8px; }
.pdf-extract-context label,
.pdf-extract-match-batch { display: grid; gap: 4px; }
.pdf-extract-context select,
.pdf-extract-match-batch select { width: 100%; min-height: 32px; padding: 4px 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px; }
.pdf-extract-chapters :deep(.el-input) { margin-block-start: 8px; }
.pdf-extract-chapters__list { max-height: min(26dvh, 230px); margin: 8px 0 0; padding: 0; overflow: auto; list-style: none; }
.pdf-extract-chapters__list button { display: grid; gap: 2px; width: 100%; padding: 7px 5px; border: 0; border-block-end: 1px solid var(--office-line); background: var(--office-surface); color: var(--office-ink); text-align: start; overflow-wrap: anywhere; cursor: pointer; }
.pdf-extract-chapters__list button:hover { background: var(--office-panel, var(--office-surface)); }
.pdf-extract-chapters__list small { color: var(--office-muted); }
.pdf-extract-preview { height: min(66dvh, 760px); min-height: 240px; }
.pdf-extract-preview :deep(.portable-pdf) { height: 100%; }
.pdf-extract-actions { flex-wrap: wrap; gap: 8px; }
.pdf-extract-actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
</style>
