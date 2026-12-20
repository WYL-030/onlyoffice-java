<template>
    <ElDialog v-model="visible" title="导出 PDF 文字" width="min(500px, calc(100% - 24px))" append-to-body
        :close-on-click-modal="false" @close="close">
        <form class="pdf-text-export" @submit.prevent="readText('download')">
            <label>导出范围
                <select v-model="scope" :disabled="busy">
                    <option value="current">当前页（第 {{ currentPage }} 页）</option>
                    <option value="all">全部 {{ pageCount }} 页</option>
                    <option value="range">指定页段</option>
                    <option value="selection">自定义页码</option>
                    <option v-if="matches" value="matches">查找命中页（{{ matches.pages.length }} 页）</option>
                </select>
            </label>
            <div v-if="scope === 'range'" class="pdf-text-export__range">
                <label>起始页 <input v-model.number="startPage" type="number" min="1" :max="pageCount" required :disabled="busy"></label>
                <label>结束页 <input v-model.number="endPage" type="number" min="1" :max="pageCount" required :disabled="busy"></label>
            </div>
            <div v-if="scope === 'selection'" class="pdf-text-export__selection">
                <label>页码
                    <input v-model.trim="pageSelection" type="text" maxlength="4096" placeholder="1-3,5,7-11/2"
                        :aria-describedby="selectionHelpId" :disabled="busy" required @input="failure = ''">
                </label>
                <p :id="selectionHelpId">可用逗号分隔单页或页段，例如 1-3,5。7-11/2 表示每隔一页取第 7、9、11 页。</p>
                <p v-if="selectionPlan?.pages.length" role="status">共 {{ selectionPlan.pages.length }} 页，导出顺序
                    {{ selectionPlan.pages.slice(0, 8).join('、') }}{{ selectionPlan.pages.length > 8 ? '…' : '' }}
                </p>
            </div>
            <p v-if="scope === 'matches'">查找「{{ matches.query }}」的命中页，每页导出完整文字。</p>
            <label>文件格式
                <select v-model="format" :disabled="busy">
                    <option value="txt">TXT（纯文字）</option>
                    <option value="json">JSON（按页记录）</option>
                    <option value="zip">ZIP（每页一个 TXT）</option>
                </select>
            </label>
            <p v-if="format === 'json'">JSON 保留每个所选页的物理页码，没有文字的页也会保留空记录。</p>
            <p v-if="format === 'zip'">每个所选页生成一个 TXT，无文字页保留空文件。页码清单记录文件名和文字读取状态。</p>
            <p>导出已有文字层，按物理页分段。纯扫描页需先做文字识别。</p>
            <p v-if="failure" role="alert">{{ failure }}</p>
            <p v-else-if="status" role="status">{{ status }}</p>
            <div v-if="coverage?.missing.length" class="pdf-text-export__preview">
                <p>未读到文字（{{ coverage.missing.length }} 页）：{{ coverage.range }}</p>
                <p>其中可能含扫描页或空白页。</p>
                <ElButton v-if="canPrepareOcr" native-type="button" :disabled="busy" @click="prepareOcr">识别这些页</ElButton>
            </div>
            <div v-if="preview" class="pdf-text-export__preview">
                <label>导出文字预览
                    <textarea ref="previewField" :value="preview.text" rows="8" readonly></textarea>
                </label>
                <p v-if="preview.clipped">仅显示开头约 {{ previewLimit.toLocaleString() }} 个字符，下载时包含所选页的完整文字。</p>
                <ElButton native-type="button" :disabled="busy" @click="copyPreview">复制预览文字</ElButton>
            </div>
            <div class="pdf-text-export__actions">
                <ElButton @click="busy ? cancel() : close()">{{ busy ? '取消读取' : '关闭' }}</ElButton>
                <ElButton native-type="button" :disabled="busy || !pdf" @click="readText('preview')">预览文字</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="busy || !pdf">下载 {{ format.toUpperCase() }}</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, useId, watch } from 'vue';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { compactPdfPageRange, expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { collectPdfExportText, formatPdfExportText, packPdfTextArchive, pdfTextArchivePageLimit } from '@/utils/pdfTextExport.js';

const props = defineProps({ pdf: Object, fileName: { type: String, required: true }, canPrepareOcr: Boolean });
const emit = defineEmits(['prepare-ocr']);
const visible = ref(false);
const scope = ref('current');
const format = ref('txt');
const currentPage = ref(1);
const startPage = ref(1);
const endPage = ref(1);
const pageSelection = ref('');
const selectionHelpId = useId();
const matches = ref(null);
const busy = ref(false);
const failure = ref('');
const status = ref('');
const previewLimit = 12000;
const preview = ref(null);
const coverage = ref(null);
const previewField = ref(null);
const pageCount = computed(() => props.pdf?.numPages ?? 0);
/** 允许按输入顺序拼接，重叠页只保留第一次出现的位置。@author WangYunL */
const selectionPlan = computed(() => {
    if (scope.value !== 'selection') return null;
    const parsed = readPdfPageRanges(pageSelection.value, pageCount.value, true);
    if (parsed.error) return { pages: [], error: parsed.error };
    if (parsed.count > pdfPageRangeLimit) return { pages: [], error: `自定义页码展开后最多可选 ${pdfPageRangeLimit} 页。` };
    return { pages: [...new Set(expandPdfPageRanges(parsed.ordered))] };
});
let active;

/** 离开弹窗或换源时取消读取，不下载不完整的文字文件。@author WangYunL */
function cancel() {
    const task = active;
    active = null;
    task?.abort();
    busy.value = false;
    if (task) status.value = '已取消读取。';
}

function close() {
    cancel();
    preview.value = null;
    coverage.value = null;
    visible.value = false;
}

/** 打开时冻结查找词和物理页号，命中页按顺序去重。@author WangYunL */
function show(page, search) {
    cancel();
    preview.value = null;
    coverage.value = null;
    status.value = '';
    failure.value = '';
    const pages = [...new Set(search?.pages ?? [])].filter(number =>
        Number.isInteger(number) && number >= 1 && number <= pageCount.value).sort((a, b) => a - b);
    matches.value = search?.query && pages.length ? { query: search.query, pages } : null;
    scope.value = matches.value ? 'matches' : 'current';
    format.value = 'txt';
    currentPage.value = startPage.value = endPage.value = page;
    pageSelection.value = String(page);
    visible.value = true;
}

/** 预览与各下载格式共用选页和文字读取，逐页 ZIP 保留所选页顺序。@author WangYunL */
async function readText(action) {
    if (!props.pdf || active) return;
    const requestedScope = scope.value;
    const first = requestedScope === 'all' ? 1 : requestedScope === 'current' ? currentPage.value : startPage.value;
    const last = requestedScope === 'all' ? pageCount.value : requestedScope === 'current' ? currentPage.value : endPage.value;
    failure.value = '';
    status.value = '';
    if (selectionPlan.value?.error) {
        failure.value = selectionPlan.value.error;
        return;
    }
    if (requestedScope !== 'matches' && !selectionPlan.value
        && (!Number.isInteger(first) || !Number.isInteger(last) || first < 1 || last > pageCount.value || first > last)) {
        failure.value = `请选择 1–${pageCount.value} 之间有效的页段。`;
        return;
    }
    const task = new AbortController();
    const source = props.pdf;
    const fileName = props.fileName;
    const name = fileName.replace(/\.pdf$/i, '');
    const exportJson = action === 'download' && format.value === 'json';
    const exportZip = action === 'download' && format.value === 'zip';
    const count = selectionPlan.value?.pages.length ?? (requestedScope === 'matches' ? matches.value.pages.length : last - first + 1);
    if (exportZip && count > pdfTextArchivePageLimit) {
        failure.value = `逐页 ZIP 最多可导出 ${pdfTextArchivePageLimit} 页，请缩小范围后重试。`;
        return;
    }
    const pages = selectionPlan.value?.pages ?? (requestedScope === 'matches' ? matches.value.pages
        : Array.from({ length: last - first + 1 }, (_, index) => first + index));
    let range = first === last ? `第${first}页` : `第${first}-${last}页`;
    if (requestedScope === 'matches') range = `命中${pages.length}页`;
    if (requestedScope === 'selection') range = `选定${pages.length}页`;
    active = task;
    busy.value = true;
    if (action === 'preview') {
        preview.value = null;
        coverage.value = null;
    }
    status.value = '正在读取 PDF 文字…';
    try {
        const result = await collectPdfExportText(source, pages, task.signal, count => {
            status.value = `正在读取 ${count} / ${pages.length} 页…`;
        });
        if (task.signal.aborted || source !== props.pdf) return;
        if (action === 'preview') {
            const missing = result.records.filter(record => !record.text).map(record => record.page).sort((a, b) => a - b);
            coverage.value = { missing, range: compactPdfPageRange(missing) };
        }
        if (!result.textPages && !exportJson && !exportZip) {
            status.value = '所选页没有可导出的文字层，可先使用文字识别。';
            return;
        }
        if (exportZip) {
            status.value = '正在打包逐页文字…';
            const archive = await packPdfTextArchive(fileName, result.records, task.signal);
            if (task.signal.aborted || source !== props.pdf) return;
            saveDownload(archive, `${name}-${range}-逐页文字.zip`);
            status.value = `已打包 ${pages.length} 页，其中 ${result.textPages} 页有文字。`;
            return;
        }
        if (exportJson) {
            const payload = JSON.stringify({ schemaVersion: 1, sourceFileName: fileName, pages: result.records }, null, 2);
            saveDownload(new Blob([payload, '\n'], { type: 'application/json;charset=utf-8' }), `${name}-${range}.json`);
            status.value = `已导出 ${pages.length} 页记录，其中 ${result.textPages} 页有文字。`;
            return;
        }
        const text = formatPdfExportText(result.records);
        if (action === 'preview') {
            preview.value = {
                text: text.slice(0, previewLimit).replace(/[\uD800-\uDBFF]$/, ''),
                clipped: text.length > previewLimit
            };
            status.value = `已读取 ${result.textPages} / ${pages.length} 页的文字。`;
            return;
        }
        saveDownload(new Blob([text, '\n'], { type: 'text/plain;charset=utf-8' }), `${name}-${range}.txt`);
        status.value = `已导出 ${result.textPages} / ${pages.length} 页的文字。`;
    } catch (reason) {
        if (!task.signal.aborted) failure.value = reason?.message || '无法读取 PDF 文字。';
    } finally {
        if (active === task) {
            active = null;
            busy.value = false;
        }
    }
}

/** 无文字页交给已有的可搜索副本界面确认，当前操作不启动识别。@author WangYunL */
function prepareOcr() {
    if (!props.canPrepareOcr || !coverage.value?.missing.length || busy.value) return;
    const pages = coverage.value.missing;
    close();
    emit('prepare-ocr', pages);
}

/** 系统剪贴板不可用时选中文字，允许从预览框手动复制。@author WangYunL */
async function copyPreview() {
    const snapshot = preview.value;
    if (!snapshot) return;
    try {
        await navigator.clipboard.writeText(snapshot.text);
        if (snapshot === preview.value) status.value = '已复制预览文字。';
    } catch {
        if (snapshot !== preview.value) return;
        previewField.value?.focus();
        previewField.value?.select();
        status.value = '已选中预览文字，可用 Ctrl+C 或 ⌘+C 手动复制。';
    }
}

watch([scope, startPage, endPage, pageSelection], () => {
    if (!coverage.value) return;
    preview.value = null;
    coverage.value = null;
    status.value = '';
});
defineExpose({ close, show });
onBeforeUnmount(cancel);
</script>

<style scoped>
.pdf-text-export { display: grid; gap: 12px; }
.pdf-text-export p { margin: 0; overflow-wrap: anywhere; }
.pdf-text-export label, .pdf-text-export__range { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.pdf-text-export :is(select, input) { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.pdf-text-export input { width: 6em; }
.pdf-text-export__selection { display: grid; gap: 8px; }
.pdf-text-export__selection input { flex: 1; min-width: 8em; }
.pdf-text-export__preview { display: grid; justify-items: start; gap: 8px; }
.pdf-text-export__preview label { display: grid; width: 100%; }
.pdf-text-export__preview textarea { width: 100%; min-width: 0; resize: vertical; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; padding: 8px; }
.pdf-text-export__actions { display: flex; flex-wrap: wrap; justify-content: flex-end; }
</style>
