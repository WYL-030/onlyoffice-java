<template>
    <section class="document-ocr" aria-label="文字识别">
        <div class="document-ocr__tools">
            <span v-if="engineName">{{ ocrEngineLabels[engineName] }}</span>
            <label v-if="!engineName || engineName === tesseractOcr">识别语言
                <select v-model="language" :disabled="running || Boolean(draft)" @change="clearNotice">
                    <option v-for="option in ocrLanguageOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
                </select>
            </label>
            <button type="button" :disabled="running || Boolean(draft)" @click="recognize('current')">{{ currentLabel }}</button>
            <button v-if="pageCount > 1" type="button" :disabled="running || Boolean(draft)" @click="recognize('all')">
                {{ imageBatch ? '识别全部图片' : '识别全部页' }}
            </button>
            <button v-if="pageCount > 1" type="button" :disabled="running || Boolean(draft)" :aria-expanded="rangeOpen"
                :aria-controls="rangeId" @click="rangeOpen = !rangeOpen">{{ imageBatch ? '指定识别图片' : '指定识别页码' }}</button>
            <button v-if="running" type="button" @click="stop">取消识别</button>
            <button type="button" @click="emit('close')">收起识别</button>
        </div>
        <form v-if="rangeOpen" :id="rangeId" class="document-ocr__tools" @submit.prevent="recognize('range')">
            <label>{{ imageBatch ? '图片序号' : '识别页码' }}
                <input v-model.trim="pageRange" type="text" maxlength="1024" placeholder="例如 1-3,5,7-11/2"
                    :aria-invalid="Boolean(pageRange && rangePlan.error)" :disabled="running || Boolean(draft)" required>
            </label>
            <button type="submit" :disabled="running || Boolean(draft) || !rangePlan.pages.length">{{ imageBatch ? '识别指定图片' : '识别指定页' }}</button>
            <span v-if="pageRange && rangePlan.error" class="document-dialog__error" role="alert">{{ rangePlan.error }}</span>
            <span v-else-if="rangePlan.pages.length">选中 {{ rangePlan.pages.length }} {{ unit }}，待识别 {{ remainingRangePages.length }} {{ unit }}</span>
        </form>
        <p v-if="status" class="document-ocr__status" role="status">{{ status }}</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <div v-if="recognized.length" class="document-ocr__result">
            <template v-if="draft">
                <label class="document-ocr__text-label">
                    {{ singlePage ? '校对图片文字' : '校对文字 · ' + sourceLabel(draft.page) }}
                    <textarea v-model="draft.text" ref="draftField" rows="5"></textarea>
                </label>
                <div class="document-ocr__tools">
                    <button type="button" @click="saveCorrection">保存校对</button>
                    <button type="button" @click="draft = null">取消校对</button>
                </div>
            </template>
            <template v-else>
                <div class="document-ocr__tools">
                    <input v-model="query" type="search" maxlength="160" aria-label="查找识别文字" placeholder="查找识别文字">
                    <button v-if="visibleText" type="button" @click="copyText">复制文字</button>
                    <button v-if="tableText.rowCount" type="button" :disabled="running"
                        title="只带入当前显示结果中有制表符的行" @click="importTable">表格转入 Excel</button>
                    <button v-if="displayResult" type="button" :disabled="running" @click="editCorrection">校对文字</button>
                    <button v-if="displayResult?.correction !== undefined" type="button" :disabled="running" @click="restoreMachineText">恢复机器识别</button>
                    <label v-if="!singlePage">下载范围
                        <select v-model="downloadScope">
                            <option value="all">{{ imageBatch ? '全部已识别图片' : '全部已识别页' }}</option>
                            <option value="current">{{ imageBatch ? '当前图片' : '当前 PDF 页' }}（第 {{ page }} {{ unit }}）</option>
                            <option value="matches" :disabled="!searchTerm">{{ imageBatch ? '查找命中图片' : '查找命中页' }}</option>
                        </select>
                    </label>
                    <a v-if="canDownload" href="#" :download="downloadName" @click="prepareDownload">下载识别文本</a>
                    <span v-else-if="downloadScope !== 'all'" role="status">{{ noDownloadText }}</span>
                    <button v-if="canDownload" type="button" :disabled="wordExporting" @click="downloadWord">
                        {{ wordExporting ? '正在生成 Word…' : '下载 Word' }}
                    </button>
                    <span v-if="wordNotice" role="status">{{ wordNotice }}</span>
                    <span v-if="wordError" class="document-dialog__error" role="alert">{{ wordError }}</span>
                    <span v-if="searchTerm" role="status">{{ found.length ? `匹配 ${found.length} ${unit}` : '没有匹配文字' }}</span>
                    <span v-if="copied" role="status">{{ copied }}</span>
                    <span v-if="displayResult?.correction !== undefined">已校对</span>
                </div>
                <ul v-if="searchTerm && found.length && !singlePage" class="document-ocr__matches">
                    <li v-for="result in found" :key="result.page">
                        <button type="button" :aria-pressed="result.page === page" @click="emit('page', result.page)">{{ sourceLabel(result.page) }}</button>
                    </li>
                </ul>
                <label v-if="displayResult" class="document-ocr__text-label">
                    {{ singlePage ? '识别文字' : sourceLabel(displayResult.page) + '识别文字' }}
                    <textarea v-if="visibleText" ref="output" :value="visibleText" readonly rows="5"></textarea>
                    <span v-else>{{ displayResult.correction === '' ? '当前结果已清空。' : '没有识别到文字。' }}</span>
                </label>
                <p v-else-if="!searchTerm && !singlePage">{{ imageBatch ? '当前图片还没有识别结果。' : '当前页还没有识别结果。' }}</p>
            </template>
        </div>
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue';
import { message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { defaultOcrLanguage, ocrLanguageOptions } from '@/utils/ocrLanguageOptions.js';
import { expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { loadOcrSettings, ocrEngineLabels, serverOcrRecognizers, tesseractOcr } from '@/utils/workspaceOcr.js';
import { ocrTableText } from '@/utils/ocrTableText.js';

/** 图片与 PDF 共用逐页识别、查找和文字结果操作。@author WangYunL */
const props = defineProps({
    page: { type: Number, default: 1 },
    pageCount: { type: Number, default: 1 },
    imageNames: { type: Array, default: () => [] },
    singlePage: Boolean,
    enableTableImport: Boolean,
    readPage: { type: Function, required: true }
});
const emit = defineEmits(['close', 'page', 'ocr-table']);
/** 批量图片沿用页序作为任务键，名称同时用于核对及导出。@author WangYunL */
const imageBatch = computed(() => Boolean(props.imageNames.length));
const unit = computed(() => imageBatch.value ? '张' : '页');
const currentLabel = computed(() => {
    if (props.singlePage) return '识别图片文字';
    return imageBatch.value ? '识别当前图片' : '识别当前页';
});

function sourceLabel(number) {
    const name = props.imageNames[number - 1];
    return '第 ' + number + ' ' + unit.value + (name ? ' · ' + name : '');
}
/** 预览结果按引擎和语言隔离，切换时继续查看对应的识别和校对结果。@author WangYunL */
const language = ref(defaultOcrLanguage);
const engineName = ref('');
const resultsByMode = ref(new Map());
const emptyResults = new Map();
const resultKey = computed(() => engineName.value === tesseractOcr ? `${engineName.value}/${language.value}` : engineName.value);
const results = computed(() => resultsByMode.value.get(resultKey.value) ?? emptyResults);
const query = ref('');
const running = ref(false);
const status = ref('');
const error = ref('');
const copied = ref('');
const output = ref(null);
const draft = ref(null);
const draftField = ref(null);
const downloadScope = ref('all');
const rangeOpen = ref(false);
const rangeId = useId();
const pageRange = ref('');
let active;
let downloadUrl;
let wordTransfer;
const wordExporting = ref(false);
const wordNotice = ref('');
const wordError = ref('');
const initialSettings = new AbortController();

// 扫描识别可能在中文词或换行处插入空格，查找时按连续文字匹配。@author WangYunL
const normalize = value => value.normalize('NFKC').toLowerCase().replace(/\s+/gu, '');
const searchTerm = computed(() => normalize(query.value));
const recognized = computed(() => [...results.value.values()].sort((a, b) => a.page - b.page));
const effectiveText = result => result?.correction ?? result?.text ?? '';
const found = computed(() => recognized.value.filter(result => normalize(effectiveText(result)).includes(searchTerm.value)));
const displayResult = computed(() => {
    const current = results.value.get(props.page);
    if (!searchTerm.value) return current;
    return found.value.find(result => result.page === props.page) || found.value[0];
});
const visibleText = computed(() => effectiveText(displayResult.value));
const tableText = computed(() => props.enableTableImport ? ocrTableText(visibleText.value) : { rowCount: 0 });

/** 只带入当前显示页的已保存校对结果，继续走 Excel 导入预览。@author WangYunL */
function importTable() {
    if (!tableText.value.rowCount || running.value) return;
    emit('ocr-table', { ...tableText.value, page: props.singlePage ? null : displayResult.value.page });
}

/** 页码沿用工作台的物理页段输入规则，已完成的结果按当前语言判断。@author WangYunL */
const rangePlan = computed(() => {
    const parsed = readPdfPageRanges(pageRange.value, props.pageCount, true);
    if (parsed.error) return { pages: [], error: parsed.error };
    if (parsed.count > pdfPageRangeLimit) return { pages: [], error: `指定范围展开后最多可选 ${pdfPageRangeLimit} 页。` };
    return { pages: [...new Set(expandPdfPageRanges(parsed.ordered))].sort((a, b) => a - b) };
});
const remainingRangePages = computed(() => rangePlan.value.pages.filter(number => !results.value.has(number)));

/** 单页下载使用 PDF 的实际页码，命中页下载使用完整匹配清单。@author WangYunL */
const downloadResults = computed(() => {
    if (downloadScope.value === 'current') {
        const current = results.value.get(props.page);
        return current ? [current] : [];
    }
    if (downloadScope.value === 'matches') return searchTerm.value ? found.value : [];
    return recognized.value;
});
const canDownload = computed(() => downloadResults.value.some(result => effectiveText(result).trim()));
const noDownloadText = computed(() => {
    if (downloadScope.value === 'current') return imageBatch.value ? '当前图片没有可下载的文字' : '当前 PDF 页没有可下载的文字';
    return imageBatch.value ? '没有匹配图片可下载' : '没有匹配页可下载';
});
const downloadName = computed(() => {
    if (downloadScope.value === 'current') return `识别文字-第${props.page}${unit.value}.txt`;
    if (downloadScope.value === 'matches') return `识别文字-命中${downloadResults.value.length}${unit.value}.txt`;
    return '识别文字.txt';
});

function clearNotice() {
    status.value = '';
    error.value = '';
    copied.value = '';
}

/** 草稿绑定开始校对时的页码，翻页后仍可保存到原页。@author WangYunL */
async function editCorrection() {
    const result = displayResult.value;
    if (!result || running.value) return;
    copied.value = '';
    draft.value = { page: result.page, text: effectiveText(result) };
    await nextTick();
    draftField.value?.focus();
}

function saveCorrection() {
    const editing = draft.value;
    if (!editing) return;
    const result = results.value.get(editing.page);
    if (result) result.correction = editing.text === result.text ? undefined : editing.text;
    draft.value = null;
    status.value = '已保存本次校对。';
}

function restoreMachineText() {
    if (!displayResult.value || running.value) return;
    displayResult.value.correction = undefined;
    status.value = '已恢复机器识别文字。';
    copied.value = '';
}

/** 每次开始先读取系统设置，当前任务固定引擎、语言和开始时选中的物理页。@author WangYunL */
async function recognize(scope) {
    if (running.value || draft.value) return;
    if (scope === 'range' && !rangePlan.value.pages.length) return;
    const selection = scope === 'range' ? rangePlan.value.pages : scope === 'all'
        ? Array.from({ length: props.pageCount }, (_, index) => index + 1) : [props.page];
    initialSettings.abort();
    const controller = new AbortController();
    active = controller;
    const { signal } = controller;
    const selectedLanguage = language.value;
    running.value = true;
    clearNotice();
    status.value = '正在读取识别设置…';
    let engine;
    let currentPage;
    const failed = [];
    let firstFailure = '';
    try {
        const settings = await loadOcrSettings(signal);
        signal.throwIfAborted();
        engineName.value = settings.engine;
        const recognizeOnServer = serverOcrRecognizers[settings.engine];
        const key = resultKey.value;
        if (!resultsByMode.value.has(key)) resultsByMode.value.set(key, new Map());
        const taskResults = resultsByMode.value.get(key);
        const pages = scope === 'current' ? selection : selection.filter(number => !taskResults.has(number));
        if (!pages.length) {
            status.value = imageBatch.value ? '所选图片均已有识别结果。'
                : (scope === 'range' ? '所选页均已有识别结果。' : '全部页已有识别结果。');
            return;
        }
        if (!recognizeOnServer) {
            status.value = '正在加载所选识别模型…';
            const { createLocalOcr } = await import('@/utils/localOcr.js');
            engine = await createLocalOcr(signal, ({ status: phase, progress }) => {
                if (!signal.aborted && currentPage && phase === 'recognizing text') {
                    status.value = `正在识别${sourceLabel(currentPage)} · ${Math.round(progress * 100)}%`;
                }
            }, selectedLanguage);
        }
        for (const number of pages) {
            currentPage = number;
            status.value = `${ocrEngineLabels[settings.engine]} 正在识别${sourceLabel(number)}`;
            let canvas;
            try {
                canvas = await props.readPage(number, signal);
                const renderSmaller = props.singlePage || imageBatch.value ? undefined : scale => props.readPage(number, signal, scale);
                // 服务端引擎按整页识别，浏览器引擎继续使用原有采样和语言。@author WangYunL
                const text = recognizeOnServer ? await recognizeOnServer(canvas, signal) : await engine.recognize(canvas, renderSmaller);
                signal.throwIfAborted();
                taskResults.set(number, { page: number, text, correction: taskResults.get(number)?.correction });
            } catch (failure) {
                if (signal.aborted || (recognizeOnServer && !imageBatch.value)) throw failure;
                failed.push(number);
                if (imageBatch.value && !firstFailure) firstFailure = message(failure, '图片读取或识别失败。');
            } finally {
                if (canvas) {
                    canvas.width = 0;
                    canvas.height = 0;
                }
            }
        }
        const done = pages.length - failed.length;
        status.value = props.singlePage ? (done ? '图片识别完成。' : '') : `本次完成 ${done} ${unit.value}，共 ${recognized.value.length} / ${props.pageCount} ${unit.value}。`;
        if (failed.length) {
            if (imageBatch.value) error.value = `第 ${failed.join('、')} 张图片识别失败，可重新识别未完成的图片。${firstFailure}`;
            else error.value = props.singlePage ? '图片识别失败，可重新识别。' : `第 ${failed.join('、')} 页识别失败，可重新识别未完成的页面。`;
        }
    } catch (failure) {
        if (!signal.aborted) {
            status.value = '';
            error.value = message(failure, '文字识别服务无法初始化，请重试。');
        }
    } finally {
        engine?.close();
        if (active === controller) {
            active = undefined;
            running.value = false;
        }
    }
}

function stop() {
    active?.abort();
    active = undefined;
    running.value = false;
    status.value = '已取消识别，已完成的文字仍可查看。';
}

async function copyText() {
    const key = resultKey.value;
    try {
        await navigator.clipboard.writeText(visibleText.value);
        if (key === resultKey.value) copied.value = '已复制文字。';
    } catch {
        if (key !== resultKey.value) return;
        output.value?.focus();
        output.value?.select();
        copied.value = '已选中文字，可使用复制快捷键。';
    }
}

/** 使用预览内的下载链接，由浏览器执行用户发起的 TXT 下载。@author WangYunL */
function prepareDownload(event) {
    const text = props.singlePage ? effectiveText(downloadResults.value[0])
        : downloadResults.value.map(result => `${sourceLabel(result.page)}\n${effectiveText(result)}`).join('\n\n');
    if (downloadUrl) URL.revokeObjectURL(downloadUrl);
    downloadUrl = URL.createObjectURL(new Blob(['\uFEFF', text], { type: 'text/plain;charset=utf-8' }));
    event.currentTarget.href = downloadUrl;
}

/** Word 和文本下载共用范围，以已保存校对结果为准。@author WangYunL */
async function downloadWord() {
    if (wordExporting.value || !canDownload.value) return;
    const current = new AbortController();
    wordTransfer = current;
    wordExporting.value = true;
    wordNotice.value = '';
    wordError.value = '';
    const pages = downloadResults.value.map(result => ({ page: result.page, text: effectiveText(result), sourceName: props.imageNames[result.page - 1] }));
    try {
        await downloadAttachment('ocr/word', '识别文字.docx', current.signal,
            { method: 'POST', json: { pageHeadings: !props.singlePage, pages } });
        if (!current.signal.aborted) wordNotice.value = '识别文字已生成 Word。';
    } catch (failure) {
        if (!current.signal.aborted) wordError.value = message(failure, '暂时无法生成识别文字 Word。');
    } finally {
        if (wordTransfer === current) {
            wordTransfer = undefined;
            wordExporting.value = false;
        }
    }
}

onMounted(async () => {
    try {
        const settings = await loadOcrSettings(initialSettings.signal);
        if (!initialSettings.signal.aborted) engineName.value = settings.engine;
    } catch (failure) {
        if (!initialSettings.signal.aborted) error.value = message(failure, '无法读取 OCR 设置，可点击识别重试。');
    }
});

onBeforeUnmount(() => {
    initialSettings.abort();
    active?.abort();
    wordTransfer?.abort();
    if (downloadUrl) URL.revokeObjectURL(downloadUrl);
});
</script>

<style scoped>
/* 识别结果可选中，输入与结果不占用 PDF 原有翻页控件的位置。@author WangYunL */
.document-ocr { display: grid; gap: 7px; margin: 9px 0; padding: 9px; border: 1px solid var(--office-line); border-radius: 6px; }
.document-ocr__tools, .document-ocr__matches { display: flex; flex-wrap: wrap; align-items: center; gap: 7px; }
.document-ocr__result { display: grid; gap: 7px; min-width: 0; }
.document-ocr__status, .document-ocr__result p { margin: 0; color: var(--office-muted); }
.document-ocr button, .document-ocr a, .document-ocr input, .document-ocr select, .document-ocr textarea { font: inherit; padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.document-ocr__tools label { display: inline-flex; align-items: center; gap: 5px; }
.document-ocr a { text-decoration: none; }
.document-ocr button:disabled { opacity: .55; }
.document-ocr input { width: min(17rem, 100%); }
.document-ocr__matches { max-height: 7rem; overflow: auto; list-style: none; margin: 0; padding: 0; }
.document-ocr__matches button[aria-pressed='true'] { background: var(--office-table-head); }
.document-ocr__text-label { display: grid; row-gap: 4px; }
.document-ocr textarea { width: 100%; resize: vertical; }
</style>
