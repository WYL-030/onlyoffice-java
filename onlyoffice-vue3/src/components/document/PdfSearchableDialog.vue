<template>
    <ElDialog v-model="visible" title="生成可搜索 PDF" width="min(580px, calc(100% - 24px))" class="document-dialog"
        append-to-body :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving" @closed="reset">
        <form v-if="file" class="document-dialog__stack searchable-pdf" @submit.prevent="generate">
            <p class="searchable-pdf__source">{{ file.name }}</p>
            <p v-if="loading" role="status">正在读取源 PDF…</p>
            <template v-else-if="result">
                <p role="status">已生成 {{ result.name }}。加入文字层 {{ report.pages.length }} 页，保留已有文字 {{ report.existing }} 页，未识别到文字 {{ report.empty }} 页。</p>
                <p v-if="report.fallbackLines" class="form-help">{{ report.fallbackLines }} 行未收到有效的 {{ ocrEngineLabels[engineName] }} 识别结果，已采用 Tesseract 的识别文字。</p>
                <p v-if="remainingSuggestedPages.length" class="form-help">还有 {{ remainingSuggestedPages.length }} 个候选页未处理，可在当前副本上继续。</p>
            </template>
            <template v-else-if="total">
                <label for="searchable-pdf-name">副本文件名
                    <ElInput id="searchable-pdf-name" v-model="name" maxlength="200" :disabled="running || saving || !!pending" />
                </label>
                <p v-if="engineName" class="form-help">文字识别引擎 {{ ocrEngineLabels[engineName] }}<template v-if="serverOcrRecognizers[engineName]">，Tesseract 提供行定位。</template></p>
                <label>{{ serverOcrRecognizers[engineName] ? '行定位语言' : '识别语言' }}
                    <select v-model="language" :disabled="running || saving || !!pending">
                        <option v-for="option in ocrLanguageOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
                    </select>
                </label>
                <label>
                    <input v-model="useCustomPages" type="checkbox" :disabled="running || saving || !!pending">
                    使用自定义页码
                </label>
                <template v-if="useCustomPages">
                    <label v-if="batchCount > 1">无文字页批次
                        <select v-model.number="batchIndex" :disabled="running || saving || !!pending" @change="fillSuggestedBatch">
                            <option v-for="number in batchCount" :key="number" :value="number">
                                第 {{ number }} / {{ batchCount }} 批
                            </option>
                        </select>
                    </label>
                    <label for="searchable-page-selection">自定义页码
                        <input id="searchable-page-selection" v-model.trim="customRange" type="text" maxlength="512"
                            placeholder="例如 1-3,5,7-11/2" :disabled="running || saving || !!pending" required
                            :aria-invalid="Boolean(customRange && customPlan.error)">
                    </label>
                    <p v-if="batchCount > 1" class="form-help">切换批次会填入该批页码，可在生成的副本上继续处理剩余页。</p>
                    <p v-if="customRange && customPlan.error" class="document-dialog__error" role="alert">{{ customPlan.error }}</p>
                    <p v-else-if="selectedPages.length" class="form-help">本次识别 {{ selectedPages.length }} 页（{{ selectedRange }}）。</p>
                </template>
                <div v-else class="searchable-pdf__range">
                    <label for="searchable-first-page">起始页
                        <input id="searchable-first-page" v-model.number="first" type="number" min="1" :max="total"
                            :disabled="running || saving || !!pending" required />
                    </label>
                    <label for="searchable-last-page">结束页
                        <input id="searchable-last-page" v-model.number="last" type="number" min="1" :max="total"
                            :disabled="running || saving || !!pending" required />
                    </label>
                </div>
                <p class="form-help">共 {{ total }} 页，每次最多 {{ searchablePdfPageLimit }} 页。已有文字的页会跳过。</p>
            </template>
            <p v-if="running || saving || status" class="form-help" role="status">{{ saving ? '正在保存 PDF 副本…' : status }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton v-if="running" native-type="button" @click="cancel">取消识别</ElButton>
                <ElButton v-else native-type="button" :disabled="saving" @click="visible = false">关闭</ElButton>
                <template v-if="result">
                    <a class="document-dialog__link" :href="apiUrl(`documents/${encode(result.id)}/download`)">下载副本</a>
                    <ElButton :type="remainingSuggestedPages.length ? 'default' : 'primary'" native-type="button" @click="preview">预览副本</ElButton>
                    <ElButton v-if="remainingSuggestedPages.length" type="primary" native-type="button" @click="continueFromCopy">继续处理剩余页</ElButton>
                </template>
                <ElButton v-else-if="!loading && !total" type="primary" native-type="button" @click="load">重读源文件</ElButton>
                <ElButton v-else-if="stale" type="primary" native-type="button" @click="load">重新读取</ElButton>
                <ElButton v-else type="primary" native-type="submit" :loading="saving" :disabled="!canStart || running">
                    {{ pending ? '重试保存' : '识别并生成副本' }}
                </ElButton>
                <ElButton v-if="canSkipEmptyBatch" native-type="button" @click="skipEmptyBatch">跳过本批，选取剩余页</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { newOperation } from '@/utils/operationId.js';
import { defaultOcrLanguage, ocrLanguageOptions } from '@/utils/ocrLanguageOptions.js';
import { compactPdfPageRange, expandPdfPageRanges, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { openOcrSource, recognizeSearchablePages, searchablePdfPageLimit } from '@/utils/searchablePdfOcr.js';
import { loadOcrSettings, ocrEngineLabels, serverOcrRecognizers } from '@/utils/workspaceOcr.js';

/** 将本地识别和服务器保存分开处理，保存请求失败时可重试同一份识别结果。@author WangYunL */
const emit = defineEmits(['created', 'preview']);
const visible = ref(false);
const file = ref(null);
const name = ref('');
/** 新会话默认中英混合，使用副本续批时保留本次语言。@author WangYunL */
const language = ref(defaultOcrLanguage);
const engineName = ref('');
const total = ref(0);
const first = ref(1);
const last = ref(1);
const suggestedPages = shallowRef([]);
const useCustomPages = ref(false);
const customRange = ref('');
const batchIndex = ref(1);
const error = ref('');
const status = ref('');
const loading = ref(false);
const running = ref(false);
const saving = ref(false);
const stale = ref(false);
const report = shallowRef(null);
const pending = shallowRef(null);
const result = shallowRef(null);
const processedPages = shallowRef(new Set());
const completedEmptyBatch = ref(false);
let source;
let transfer;
let task;
let baseName;
let copyNumber;

/** 建立同一份已校验的页选区，保留原有连续页段入口。@author WangYunL */
const availableSuggestedPages = computed(() => suggestedPages.value.filter(number => number <= total.value));
const remainingSuggestedPages = computed(() => availableSuggestedPages.value.filter(number => !processedPages.value.has(number)));
const canSkipEmptyBatch = computed(() => completedEmptyBatch.value && !running.value && remainingSuggestedPages.value.length > 0
    && remainingSuggestedPages.value.length < availableSuggestedPages.value.length);
const batchCount = computed(() => Math.ceil(availableSuggestedPages.value.length / searchablePdfPageLimit));
const customPlan = computed(() => {
    const parsed = readPdfPageRanges(customRange.value, total.value, true);
    if (parsed.error) return { error: parsed.error, pages: [] };
    const pages = [...new Set(expandPdfPageRanges(parsed.ordered))].sort((a, b) => a - b);
    if (pages.length > searchablePdfPageLimit) return { error: `每次最多识别 ${searchablePdfPageLimit} 页。`, pages: [] };
    return { pages };
});
const selectedPages = computed(() => {
    if (useCustomPages.value) return customPlan.value.pages;
    const count = last.value - first.value + 1;
    if (!Number.isInteger(first.value) || !Number.isInteger(last.value) || first.value < 1 || last.value > total.value
        || count < 1 || count > searchablePdfPageLimit) return [];
    return Array.from({ length: count }, (_, index) => first.value + index);
});
const selectedRange = computed(() => compactPdfPageRange(selectedPages.value));
const canStart = computed(() => total.value > 0 && name.value.trim() && selectedPages.value.length > 0);

function reset() {
    if (visible.value) return;
    transfer?.abort();
    task?.abort();
    source?.close();
    source = null;
    file.value = null;
}

/** 批次只是填充页码的入口，识别始终使用用户最后确认的页码。@author WangYunL */
function fillSuggestedBatch() {
    const start = (batchIndex.value - 1) * searchablePdfPageLimit;
    customRange.value = compactPdfPageRange(availableSuggestedPages.value.slice(start, start + searchablePdfPageLimit));
}

function show(documentFile, pages = []) {
    baseName = documentFile.name.replace(/\.pdf$/i, '');
    copyNumber = 1;
    language.value = defaultOcrLanguage;
    openSource(documentFile, pages);
}

function openSource(documentFile, pages) {
    file.value = documentFile;
    suggestedPages.value = [...new Set(pages)].filter(number => Number.isInteger(number) && number >= 1).sort((a, b) => a - b);
    useCustomPages.value = suggestedPages.value.length > 0;
    customRange.value = '';
    batchIndex.value = 1;
    const suffix = copyNumber === 1 ? '-可搜索.pdf' : `-可搜索-续${copyNumber}.pdf`;
    const stem = baseName.slice(0, Math.min(188, 200 - suffix.length)).replace(/[\ud800-\udbff]$/u, '');
    name.value = stem + suffix;
    visible.value = true;
    void load();
}

/** 用已保存的副本重新取得授权快照，只预填当前尚未处理的候选页。@author WangYunL */
function continueFromCopy() {
    if (!result.value || !remainingSuggestedPages.value.length) return;
    copyNumber++;
    openSource(result.value, remainingSuggestedPages.value);
}

/** 空结果无副本可接续，保留当前快照，只从候选中扣除已经完成检查的页。@author WangYunL */
function skipEmptyBatch() {
    if (!canSkipEmptyBatch.value) return;
    suggestedPages.value = remainingSuggestedPages.value;
    batchIndex.value = 1;
    useCustomPages.value = true;
    fillSuggestedBatch();
}

async function load() {
    transfer?.abort();
    source?.close();
    source = null;
    const controller = new AbortController();
    transfer = controller;
    loading.value = true;
    error.value = '';
    status.value = '';
    total.value = 0;
    stale.value = false;
    pending.value = null;
    result.value = null;
    processedPages.value = new Set();
    completedEmptyBatch.value = false;
    engineName.value = '';
    try {
        const settings = await loadOcrSettings(controller.signal);
        controller.signal.throwIfAborted();
        engineName.value = settings.engine;
        const opened = await openOcrSource(file.value, controller.signal);
        if (controller.signal.aborted) { opened.close(); return; }
        source = opened;
        total.value = source.pdf.numPages;
        first.value = 1;
        last.value = Math.min(total.value, searchablePdfPageLimit);
        if (suggestedPages.value.length && !customRange.value) fillSuggestedBatch();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法读取源 PDF，请重试。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

function cancel() {
    task?.abort();
}

async function generate() {
    if (!canStart.value || running.value || saving.value || stale.value) return;
    error.value = '';
    if (!pending.value) await recognize();
    if (pending.value && visible.value) await save();
}

async function recognize() {
    const controller = new AbortController();
    task = controller;
    running.value = true;
    completedEmptyBatch.value = false;
    try {
        const selection = selectedPages.value;
        const selectedLanguage = language.value;
        const settings = await loadOcrSettings(controller.signal);
        controller.signal.throwIfAborted();
        engineName.value = settings.engine;
        let current = selection[0];
        const result = await recognizeSearchablePages(source.pdf, selection, controller.signal, number => {
            status.value = `正在处理第 ${number} 页…`;
            current = number;
        }, progress => {
            if (controller.signal.aborted) return;
            if (progress.status === 'recognizing text') {
                status.value = `正在识别第 ${current} 页 · ${Math.round(progress.progress * 100)}%`;
            }
            if (progress.status === 'recognizing server line') {
                status.value = `${ocrEngineLabels[progress.engine]} 正在识别第 ${current} 页（第 ${progress.line} / ${progress.total} 行）`;
            }
        }, selectedLanguage, settings.engine);
        controller.signal.throwIfAborted();
        report.value = result;
        processedPages.value = new Set(selection);
        if (result.pages.length) {
            pending.value = { name: name.value.trim(), operationId: newOperation(), sourceDigest: source.digest, pages: result.pages };
        } else {
            completedEmptyBatch.value = true;
            status.value = `所选范围没有可添加的文字。已有文字 ${result.existing} 页，未识别到文字 ${result.empty} 页。`;
        }
    } catch (failure) {
        if (controller.signal.aborted) status.value = '识别已取消。';
        else error.value = message(failure, '识别文字失败，请重试。');
    } finally {
        running.value = false;
    }
}

async function save() {
    const controller = new AbortController();
    transfer = controller;
    saving.value = true;
    status.value = '';
    try {
        const created = await request(`documents/${encode(file.value.id)}/searchable-pdf`, { method: 'POST', json: pending.value, signal: controller.signal });
        if (controller.signal.aborted) return;
        result.value = created;
        pending.value = null;
        emit('created', created);
    } catch (failure) {
        if (!controller.signal.aborted) {
            error.value = message(failure, '保存可搜索 PDF 失败，请重试。');
            stale.value = failure?.status === 409;
            if (failure?.status === 422 || failure?.status === 400) pending.value = null;
        }
    } finally {
        if (!controller.signal.aborted) saving.value = false;
    }
}

function preview() {
    visible.value = false;
    emit('preview', result.value);
}

watch(selectedPages, () => {
    if (!completedEmptyBatch.value) return;
    completedEmptyBatch.value = false;
    status.value = '';
});
onBeforeUnmount(() => { visible.value = false; reset(); });
defineExpose({ show });
</script>

<style scoped>
/* 按同一阅读顺序填写两侧页码，窄屏也能完整显示长文件名。@author WangYunL */
.searchable-pdf__source { margin: 0; color: var(--office-muted); overflow-wrap: anywhere; }
.searchable-pdf__range { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.searchable-pdf :is(input[type="text"], input[type="number"], select) { width: 100%; min-width: 0; min-height: 32px; padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.searchable-pdf .form-help { margin: 0; }
</style>
