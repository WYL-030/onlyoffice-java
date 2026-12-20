<template>
    <ElDialog v-model="visible" :title="dialogTitle" class="document-dialog" width="min(580px, calc(100% - 28px))"
        append-to-body destroy-on-close :show-close="!working" :close-on-click-modal="!working"
        :close-on-press-escape="!working" @closed="clearWhenClosed">
        <div class="pdf-export">
            <label class="pdf-export__field">导出范围
                <select v-model="scope" :disabled="working">
                    <option value="current" :disabled="!selected">{{ manualOnly ? '手动页对' : '当前组' }}</option>
                    <option v-if="checkedIds.size" value="checked">勾选组（{{ checkedIds.size }}）</option>
                    <option v-if="!manualOnly" value="changes" :disabled="!hasChanges">变化组</option>
                    <option v-if="filteredIds" value="filtered" :disabled="!filteredIds.size">当前筛选结果（{{ filteredIds.size }}）</option>
                    <option v-if="reviewedIds" value="reviewed" :disabled="!reviewedIds.size">已核对组（{{ reviewedIds.size }}）</option>
                    <option v-if="reviewedIds" value="pending" :disabled="!pendingReviewCount">待核对组（{{ pendingReviewCount }}）</option>
                    <option v-if="!manualOnly" value="all">全部组</option>
                </select>
            </label>
            <div v-if="available.length > 1" class="pdf-export__range">
                <label class="pdf-export__field">起始项
                    <input v-model.number="first" type="number" min="1" :max="available.length" :disabled="working" />
                </label>
                <label class="pdf-export__field">结束项
                    <input v-model.number="last" type="number" min="1" :max="available.length" :disabled="working" />
                </label>
            </div>
            <p class="form-help" role="status">{{ groups.length ? `已选择 ${groups.length} 组${presentation ? '对照幻灯片' : '对照页'}。` : '请填写有效的导出范围。' }}</p>
            <label class="pdf-export__field">对照报告纸型
                <select v-model="reportPaper" :disabled="working">
                    <option value="A4">A4 横向</option>
                    <option value="A3">A3 横向</option>
                </select>
            </label>
            <label class="pdf-export__flag">
                <input v-model="highlight" type="checkbox" :disabled="working">{{ printing ? 'PDF 报告包含画面高亮' : '对照画面包含高亮' }}
            </label>
            <label v-if="presentation && !manualOnly" class="pdf-export__flag">
                <input v-model="includeNotes" type="checkbox" :disabled="working">PDF 和 CSV 包含演讲者备注正文
            </label>
            <label v-if="presentation && hasLinkDetails" class="pdf-export__flag">
                <input v-model="includeLinks" type="checkbox" :disabled="working">CSV 包含链接目标和动作
            </label>
            <label v-if="reviewedIds" class="pdf-export__flag">
                <input v-model="includeReview" type="checkbox" :disabled="working">CSV 包含个人核对状态
            </label>
            <label v-if="reviewNotes?.size" class="pdf-export__flag">
                <input v-model="includeReviewNotes" type="checkbox" :disabled="working">CSV 包含个人核对备注
            </label>
            <p class="form-help">{{ scopeDescription }}</p>
            <p v-if="!printing && groups.length !== 1" class="form-help">选择一组后可下载 PNG 对照图。</p>
            <p v-if="readSource" class="form-help">源页 ZIP 包含所选组对应的两侧 PDF 源页和页对映射，PDF 保留可搜索文字。</p>
            <label v-if="readSource" class="pdf-export__flag">
                <input v-model="preserveSourceNavigation" type="checkbox" :disabled="working" />
                源页 ZIP 保留目录、内部链接和原页码标签
            </label>
            <label v-if="readSource" class="pdf-export__flag">
                <input v-model="includeBundleReport" type="checkbox" :disabled="working" />
                源页 ZIP 附带对照 PDF
            </label>
            <label v-if="readSource && pageTexts" class="pdf-export__flag">
                <input v-model="includeBundleText" type="checkbox" :disabled="working" />
                源页 ZIP 附带文字差异 HTML
            </label>
            <p v-if="working && exportMode === 'image'" class="form-help" role="status">正在生成 PNG 对照图…</p>
            <p v-else-if="working && exportStage === 'text'" class="form-help" role="status">正在整理文字差异…</p>
            <p v-else-if="working && exportStage === 'sources'" class="form-help" role="status">正在提取源页并打包…</p>
            <div v-else-if="working" class="pdf-export__progress" role="status">
                <span>已处理 {{ completed }} / {{ groups.length }} 组</span>
                <progress :max="groups.length" :value="completed" aria-label="生成对照报告进度"></progress>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <div v-if="reportUrl" class="pdf-export__result">
                <span>报告已生成 · {{ reportPaper }} 横向 · {{ reportPages }} 页</span>
                <a class="document-dialog__link" :href="reportUrl" :download="reportName">下载对照 PDF</a>
                <a class="document-dialog__link" :href="reportUrl" target="_blank" rel="noopener">预览 PDF</a>
            </div>
        </div>
        <template #footer>
            <div class="document-dialog__footer pdf-export__actions">
                <ElButton v-if="working" :disabled="cancelling" @click="cancel">取消生成</ElButton>
                <ElButton v-else @click="visible = false">关闭</ElButton>
                <ElButton :disabled="!groups.length || working" @click="downloadCsv">{{ presentation ? '下载幻灯片清单 CSV' : '下载页清单 CSV' }}</ElButton>
                <ElButton v-if="pageTexts" :disabled="!groups.length || working" :loading="working && exportMode === 'text'"
                    @click="generate('text')">下载文字差异 HTML</ElButton>
                <ElButton v-if="!printing" :disabled="groups.length !== 1 || working" :loading="working && exportMode === 'image'"
                    @click="generate('image')">下载单组 PNG</ElButton>
                <ElButton v-if="readSource" :disabled="!groups.length || working" :loading="working && exportMode === 'sources'"
                    @click="generate('sources')">下载源页 ZIP</ElButton>
                <ElButton type="primary" :disabled="!groups.length || working" :loading="working && exportMode === 'report'"
                    @click="generate('report')">生成对照 PDF</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { comparisonGroupLabel, generatePdfComparisonImage, generatePdfComparisonReport, pdfComparisonCsv, reportGroups } from '@/utils/pdfComparisonReport.js';
import { collectPdfComparisonSourceFiles } from '@/utils/pdfComparisonSourcePages.js';
import { buildPdfTextComparisonHtml } from '@/utils/pdfComparisonText.js';
import { packStoredZip } from '@/utils/storedZip.js';

/** 导出界面冻结选定组和高亮设置，取消时停止后续渲染并释放结果。@author WangYunL */
const props = defineProps({
    comparison: { type: Object, required: true },
    pairs: { type: Array, required: true },
    selected: String,
    checkedIds: { type: Set, default: () => new Set() },
    filteredIds: Set,
    reviewedIds: Set,
    reviewNotes: Map,
    displayHighlight: Boolean,
    renderPair: { type: Function, required: true },
    pageTexts: Object,
    readSource: Function
});

const visible = ref(false);
const scope = ref('changes');
const first = ref(1);
const last = ref(1);
const highlight = ref(true);
const includeNotes = ref(false);
const includeLinks = ref(false);
const includeReview = ref(false);
const includeReviewNotes = ref(false);
const reportPaper = ref('A4');
/** 源页导航与画面报告的高亮设置相互独立。@author WangYunL */
const preserveSourceNavigation = ref(true);
const includeBundleReport = ref(false);
const includeBundleText = ref(false);
const exportStage = ref('');
const working = ref(false);
const exportMode = ref('');
const cancelling = ref(false);
const completed = ref(0);
const error = ref('');
const notice = ref('');
const reportUrl = ref('');
const reportPages = ref(0);
let transfer;

const hasChanges = computed(() => props.pairs.some(pair => pair.state !== 'same'));
const manualOnly = computed(() => props.pairs.length === 1 && props.pairs[0].manual);
const presentation = computed(() => props.comparison.presentation === true);
const hasLinkDetails = computed(() => props.pairs.some(pair => pair.linksChanged));
const printing = computed(() => props.comparison.workbookPrint === true);
const dialogTitle = computed(() => {
    if (props.comparison.workbookPrintSource) return '导出 Excel 与 PDF 对照';
    if (props.comparison.mixedWord) return '导出 Word 与 PDF 对照';
    if (props.comparison.mixedPresentation) return '导出 PPTX 与 PDF 对照';
    return printing.value ? '导出打印页对照' : (presentation.value ? '导出幻灯片对照' : '导出 PDF 对照');
});
const scopeDescription = computed(() => {
    if (manualOnly.value) return '仅导出本次指定的原稿与新版页面，文件中标记为手动页对。';
    if (printing.value) return 'PDF 每页展示一组打印页及两侧工作表，可通过书签跳转。CSV 记录所选组的实际页码。';
    return presentation.value ? 'PDF 展示对照画面，勾选后另附备注页。CSV 保留序号、差异状态、切换设置以及已读取的动画摘要。'
        : 'PDF 报告每页展示一组对照画面，可用书签跳到对应组。CSV 保存所选组的左右页码与状态。';
});
const available = computed(() => reportGroups(props.pairs, scope.value, props.selected, props.checkedIds,
    { filteredIds: props.filteredIds, reviewedIds: props.reviewedIds }));
const pendingReviewCount = computed(() => props.pairs.filter(pair => pair.state !== 'same' && !props.reviewedIds?.has(pair.id)).length);
const groups = computed(() => {
    const start = first.value;
    const end = last.value;
    if (!Number.isInteger(start) || !Number.isInteger(end) || start < 1 || end < start || end > available.value.length) return [];
    return available.value.slice(start - 1, end);
});
const reportName = computed(() => comparisonExportName(props.comparison.revised.name,
    manualOnly.value ? '-手动页对.pdf' : (printing.value ? '-打印页对照报告.pdf' : '-对照报告.pdf')));

function resetRange() {
    first.value = 1;
    last.value = available.value.length;
}

function clearResult() {
    if (reportUrl.value) URL.revokeObjectURL(reportUrl.value);
    reportUrl.value = '';
    reportPages.value = 0;
    notice.value = '';
    error.value = '';
}

function show() {
    clearResult();
    const defaultScope = hasChanges.value ? 'changes' : (props.selected ? 'current' : 'all');
    scope.value = manualOnly.value ? 'current' : (props.checkedIds.size ? 'checked' : defaultScope);
    highlight.value = props.displayHighlight;
    includeNotes.value = false;
    includeLinks.value = false;
    includeReview.value = false;
    includeReviewNotes.value = false;
    reportPaper.value = 'A4';
    preserveSourceNavigation.value = true;
    includeBundleReport.value = false;
    includeBundleText.value = false;
    resetRange();
    visible.value = true;
}

function downloadCsv() {
    error.value = '';
    try {
        const review = includeReview.value ? props.reviewedIds : undefined;
        const notes = includeReviewNotes.value ? props.reviewNotes : undefined;
        const blob = new Blob([pdfComparisonCsv(groups.value, props.comparison, includeNotes.value, includeLinks.value, review, notes)],
            { type: 'text/csv;charset=utf-8' });
        const name = manualOnly.value ? '-手动页对.csv'
            : (printing.value ? '-打印页差异.csv' : presentation.value ? '-幻灯片清单.csv' : '-页对照清单.csv');
        downloadComparisonBlob(blob, comparisonExportName(props.comparison.revised.name, name));
        notice.value = `已发起 ${groups.value.length} 组${presentation.value ? '幻灯片' : '页'}清单的 CSV 下载。`;
    } catch {
        error.value = '页清单下载失败，请重试。';
    }
}

/** 导出共用冻结的范围和取消状态，图片仅使用选定的一组。@author WangYunL */
async function generate(mode) {
    const image = mode === 'image';
    if (working.value || !groups.value.length || (image && (printing.value || groups.value.length !== 1))) return;
    clearResult();
    const current = new AbortController();
    transfer = current;
    const selectedGroups = groups.value;
    const reviewedIds = includeReview.value && props.reviewedIds ? new Set(props.reviewedIds) : undefined;
    const reviewNotes = includeReviewNotes.value && props.reviewNotes ? new Map(props.reviewNotes) : undefined;
    working.value = true;
    exportMode.value = mode;
    exportStage.value = mode;
    cancelling.value = false;
    completed.value = 0;
    try {
        const source = { comparison: props.comparison, renderPair: props.renderPair, highlight: highlight.value, signal: current.signal };
        const reportOptions = { ...source, groups: selectedGroups, includeNotes: includeNotes.value, paper: reportPaper.value,
            progress: count => { completed.value = count; } };
        const textOptions = { groups: selectedGroups, comparison: source.comparison, pageTexts: props.pageTexts, signal: current.signal };
        if (mode === 'sources') {
            const withReport = includeBundleReport.value;
            const withText = includeBundleText.value;
            const files = await collectPdfComparisonSourceFiles({
                groups: selectedGroups, comparison: source.comparison, readSource: props.readSource,
                preserveNavigation: preserveSourceNavigation.value, reviewedIds, reviewNotes, signal: current.signal
            });
            if (withReport) {
                current.signal.throwIfAborted();
                exportStage.value = 'report';
                const report = await generatePdfComparisonReport(reportOptions);
                files.push({ name: '对照报告.pdf', blob: report.blob });
            }
            if (withText) {
                exportStage.value = 'text';
                files.push({ name: '文字差异.html', blob: await buildPdfTextComparisonHtml(textOptions) });
            }
            exportStage.value = 'sources';
            const blob = await packStoredZip(files, current.signal);
            current.signal.throwIfAborted();
            downloadComparisonBlob(blob, comparisonExportName(source.comparison.revised.name, '-对照源页.zip'));
            notice.value = '已发起源页 ZIP 下载。';
        } else if (mode === 'text') {
            const blob = await buildPdfTextComparisonHtml(textOptions);
            current.signal.throwIfAborted();
            downloadComparisonBlob(blob, comparisonExportName(source.comparison.revised.name, '-文字差异.html'));
            notice.value = '已发起文字差异 HTML 下载。';
        } else if (image) {
            const [group] = selectedGroups;
            const blob = await generatePdfComparisonImage({ ...source, group });
            if (current.signal.aborted) return;
            const name = comparisonExportName(source.comparison.revised.name, `-${comparisonGroupLabel(group)}对照.png`);
            downloadComparisonBlob(blob, name);
            notice.value = '已发起 PNG 对照图下载。';
        } else {
            const file = await generatePdfComparisonReport(reportOptions);
            if (current.signal.aborted) return;
            reportUrl.value = URL.createObjectURL(file.blob);
            reportPages.value = file.pageCount;
        }
    } catch (failure) {
        if (transfer !== current) return;
        if (current.signal.aborted) notice.value = '已取消本次生成。';
        else {
            const fallback = { image: 'PNG 对照图生成失败，请重试。', sources: '源页 ZIP 生成失败，请重试。', text: '文字差异 HTML 生成失败，请重试。',
                report: '对照报告生成失败，请重试。' };
            error.value = message(failure, fallback[mode]);
        }
    } finally {
        if (transfer === current) {
            transfer = null;
            working.value = false;
            cancelling.value = false;
        }
    }
}

function cancel() {
    cancelling.value = true;
    transfer?.abort();
}

function clearWhenClosed() {
    if (!visible.value) clearResult();
}

/** 上层换表或关闭预览时终止报告生成，回收已产生的下载链接。@author WangYunL */
function dismiss() {
    const current = transfer;
    transfer = null;
    current?.abort();
    working.value = false;
    cancelling.value = false;
    visible.value = false;
    clearResult();
}

watch(available, resetRange);
watch([scope, first, last, highlight, includeNotes, reportPaper], clearResult);
onBeforeUnmount(dismiss);
defineExpose({ show, dismiss });
</script>

<style scoped>
/* 导出范围、生成进度和实际结果保持在同一个窗口内。@author WangYunL */
.pdf-export { display: grid; gap: 10px; }
.pdf-export p { margin: 0; }
.pdf-export__field { display: grid; min-width: 0; gap: 4px; }
.pdf-export__field :is(input, select) { min-width: 0; min-height: 32px; padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.pdf-export__range { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.pdf-export__flag { display: flex; align-items: center; gap: 7px; }
.pdf-export__flag input { accent-color: var(--office-accent); }
.pdf-export__progress { display: grid; gap: 4px; color: var(--office-muted); }
.pdf-export__progress progress { width: 100%; }
.pdf-export__result { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; padding: 8px; border: 1px solid var(--office-line); border-radius: 7px; }
.pdf-export__result span { color: var(--office-success); }
.pdf-export__actions { flex-wrap: wrap; gap: 8px; }
.pdf-export__actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
</style>
