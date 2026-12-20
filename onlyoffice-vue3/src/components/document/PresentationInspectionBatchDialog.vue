<template>
    <ElDialog v-model="visible" title="批量放映前检查" width="min(760px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="close">
        <div class="document-dialog__stack">
            <div class="batch-toolbar">
                <p role="status">已检查 {{ processed }} / {{ rows.length }} 份<span v-if="failed"> · {{ failed }} 份失败</span></p>
                <label><input v-model="includeHidden" type="checkbox"> 包含隐藏页</label>
                <label>检查项
                    <select v-model="kind">
                        <option value="all">全部检查项</option>
                        <option v-for="[code, label] in kinds" :key="code" :value="code">{{ label }}</option>
                    </select>
                </label>
            </div>
            <div class="batch-toolbar batch-filters" role="search" aria-label="筛选批量检查文件">
                <label class="batch-search">文件名
                    <input v-model.trim="fileQuery" type="search" maxlength="200" placeholder="搜索已选文件">
                </label>
                <label>文件状态
                    <select v-model="fileStatus">
                        <option value="all">全部状态</option>
                        <option value="issues">有匹配问题</option>
                        <option value="clear">未发现匹配问题</option>
                        <option value="failed">检查失败</option>
                        <option value="pending">待检查或检查中</option>
                        <option value="partial">部分问题待核对</option>
                    </select>
                </label>
                <span v-if="fileQuery || fileStatus !== 'all'" role="status">显示 {{ shownResults.length }} / {{ rows.length }} 份</span>
            </div>
            <p class="form-help">核对对象问题、幻灯片标题和讲稿。点击单份检查可在预览中定位。</p>
            <ul v-if="shownResults.length" class="batch-files" aria-label="批量检查结果">
                <li v-for="row in shownResults" :key="row.file.id">
                    <div class="batch-file">
                        <div>
                            <strong>{{ row.file.name }}</strong>
                            <p>{{ row.status }}<span v-if="row.error"> · {{ row.error }}</span></p>
                            <small v-if="row.partial">部分问题超出单页清单上限。</small>
                        </div>
                        <div v-if="!row.active && (row.report || row.error)" class="batch-file__actions">
                            <ElButton v-if="row.hasDetails" link type="primary" :aria-expanded="expanded === row.file.id"
                                @click="toggleDetails(row.file.id)">{{ expanded === row.file.id ? '收起明细' : '问题明细' }}</ElButton>
                            <ElButton v-if="row.report" link type="primary" @click="emit('inspect', row.file)">查看单份检查</ElButton>
                            <ElButton v-if="row.hasDetails" link type="primary" @click="openIssueHandout(row)">导出问题页讲义</ElButton>
                            <ElButton link :disabled="running" @click="run(row.file.id)">重新检查</ElButton>
                        </div>
                    </div>
                    <section v-if="expanded === row.file.id && visibleDetails.length" class="batch-details" aria-label="文件问题明细">
                        <button v-for="{ page, item } in visibleDetails" :key="page.number + ':' + item.code + ':' + item.path"
                            type="button" @click="inspectFinding(row, page, item)">
                            <strong>第 {{ page.number }} 张{{ page.hidden ? ' · 隐藏' : '' }} · {{ findingLabel(item) }}</strong>
                            <span>{{ item.name }}<small v-if="item.detail"> · {{ item.detail }}</small></span>
                        </button>
                        <div v-if="detailPages > 1" class="batch-details__navigation">
                            <ElButton size="small" :disabled="detailPage <= 1" @click="detailPage--">上一页明细</ElButton>
                            <span>第 {{ detailPage }} / {{ detailPages }} 页</span>
                            <ElButton size="small" :disabled="detailPage >= detailPages" @click="detailPage++">下一页明细</ElButton>
                        </div>
                    </section>
                </li>
            </ul>
            <p v-else class="form-help" role="status">没有符合文件筛选条件的结果。</p>
            <details v-if="shownResults.some(row => row.hasDetails)" class="batch-archive-options">
                <summary>ZIP 讲义设置</summary>
                <div class="batch-toolbar">
                    <label>版式
                        <select v-model="archiveLayout" :disabled="archiving">
                            <option v-for="option in presentationHandoutLayouts" :key="option.value" :value="option.value">每页 {{ option.count }} 张</option>
                            <option value="notes">幻灯片与备注</option>
                            <option value="outline">文字提纲</option>
                        </select>
                    </label>
                    <label>纸型
                        <select v-model="archivePaper" :disabled="archiving">
                            <option v-for="option in presentationHandoutPapers" :key="option.value" :value="option.value">
                                {{ option.label }}
                            </option>
                        </select>
                    </label>
                    <template v-if="archivePaper === 'custom'">
                        <label>短边（mm）
                            <input v-model.number="archiveShortEdgeMm" class="batch-paper-edge" type="number"
                                :min="handoutPaperMinMm" :max="handoutPaperMaxMm" step="any" inputmode="decimal" :disabled="archiving">
                        </label>
                        <label>长边（mm）
                            <input v-model.number="archiveLongEdgeMm" class="batch-paper-edge" type="number"
                                :min="handoutPaperMinMm" :max="handoutPaperMaxMm" step="any" inputmode="decimal" :disabled="archiving">
                        </label>
                    </template>
                    <label>方向
                        <select v-model="archiveOrientation" :disabled="archiving">
                            <option value="portrait">纵向</option>
                            <option value="landscape">横向</option>
                        </select>
                    </label>
                    <label v-if="supportsHandoutSlideOrder(archiveLayout)">排列顺序
                        <select v-model="archiveSlideOrder" :disabled="archiving">
                            <option value="row">按行（先横后竖）</option>
                            <option value="column">按列（先竖后横）</option>
                        </select>
                    </label>
                    <label>页边距
                        <select v-model="archiveMargins" :disabled="archiving">
                            <option value="standard">标准</option>
                            <option value="narrow">窄</option>
                        </select>
                    </label>
                    <template v-if="archiveLayout !== 'outline'">
                        <label><input v-model="archiveSlideFrames" type="checkbox" :disabled="archiving"> 显示画面边框</label>
                        <label><input v-model="archiveSlideNumbers" type="checkbox" :disabled="archiving"> 显示原稿页码</label>
                    </template>
                </div>
                <div class="batch-toolbar batch-archive-margins">
                    <label class="batch-search">页眉
                        <input v-model="archiveHeader" :disabled="archiving" :maxlength="handoutMarginTextLimit">
                    </label>
                    <label class="batch-search">页脚
                        <input v-model="archiveFooter" :disabled="archiving" :maxlength="handoutMarginTextLimit">
                    </label>
                    <label><input v-model="archivePageNumbers" type="checkbox" :disabled="archiving"> 显示成品页码</label>
                </div>
            </details>
            <p v-if="archiveNotice" class="form-help" role="status">{{ archiveNotice }}</p>
            <p v-if="archiveError" class="document-dialog__error" role="alert">{{ archiveError }}</p>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton v-if="running" @click="cancel">停止检查</ElButton>
                <ElButton v-else-if="canContinue" @click="run()">继续或重试</ElButton>
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton type="primary" :disabled="!processed || !shownResults.length" @click="exportCsv">下载汇总 CSV</ElButton>
                <ElButton v-if="archiving" @click="cancelArchive">取消等待归档</ElButton>
                <ElButton v-else :disabled="!shownResults.some(row => row.hasDetails)" @click="exportArchive">下载问题页讲义 ZIP</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { useRouter } from 'vue-router';
import { message, request } from '@/api/http.js';
import { downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { presentationIssueAddress } from '@/utils/presentationIssueLink.js';
import { handoutCustomPaperFields, handoutMarginTextLimit, handoutPaperMaxMm, handoutPaperMinMm, presentationHandoutLayouts, presentationHandoutPapers,
    supportsHandoutSlideOrder } from '@/utils/presentationHandoutLayouts.js';
import { findingLabel, findingTypes, loadPresentationInspectionReport, presentationBatchCsv, presentationBatchPages, presentationBatchRows,
    presentationIssueHandoutSelection } from '@/utils/presentationInspection.js';

/** 一次只检查一份原稿，单件失败后继续，停止时保留已返回的结果。@author WangYunL */
const emit = defineEmits(['inspect', 'issue-handout']);
const router = useRouter();
const visible = ref(false);
const includeHidden = ref(false);
const running = ref(false);
const rows = shallowRef([]);
const kind = ref('all');
const fileQuery = ref('');
const fileStatus = ref('all');
const kinds = Object.entries(findingTypes);
const expanded = ref('');
const detailPage = ref(1);
const detailPageSize = 40;
let operation;
let archiveRequest;
const archiving = ref(false);
const archiveNotice = ref('');
const archiveError = ref('');
const archiveLayout = ref('twoSlides');
const archivePaper = ref('a4');
const archiveShortEdgeMm = ref(210);
const archiveLongEdgeMm = ref(297);
const archiveOrientation = ref('portrait');
const archiveSlideOrder = ref('row');
const archiveMargins = ref('standard');
const archiveSlideFrames = ref(true);
const archiveSlideNumbers = ref(true);
const archiveHeader = ref('');
const archiveFooter = ref('');
const archivePageNumbers = ref(true);

const processed = computed(() => rows.value.filter(row => !row.active && (row.report || row.error)).length);
const failed = computed(() => rows.value.filter(row => !row.active && row.error).length);
const canContinue = computed(() => rows.value.some(row => !row.report));
const results = computed(() => rows.value.map(row => {
    if (row.active) return { ...row, pages: [], error: '', state: 'pending', status: row.report || row.error ? '正在重新检查' : '正在检查' };
    if (!row.report) return { ...row, pages: [], state: row.error ? 'failed' : 'pending', status: row.error ? '检查失败' : '待检查' };
    const pages = presentationBatchPages(row.report.pages, includeHidden.value, kind.value);
    const total = pages.reduce((sum, page) => sum + page.total, 0);
    const partial = pages.some(page => page.partial);
    const status = batchStatus(pages, total, partial);
    const state = total ? 'issues' : pages.length && !partial ? 'clear' : '';
    return { ...row, pages, status, state, partial, hasDetails: pages.some(page => page.visibleFindings.length) };
}));

/** 流程计数使用整个批次，列表和汇总导出使用同一份文件筛选结果。@author WangYunL */
const normalizedFileName = value => value.normalize('NFKC').toLocaleLowerCase();
const normalizedQuery = computed(() => normalizedFileName(fileQuery.value));
const shownResults = computed(() => results.value.filter(row => {
    const matchesName = !normalizedQuery.value || normalizedFileName(row.file.name).includes(normalizedQuery.value);
    if (!matchesName) return false;
    if (fileStatus.value === 'partial') return row.partial;
    return fileStatus.value === 'all' || row.state === fileStatus.value;
}));

const details = computed(() => (results.value.find(row => row.file.id === expanded.value)?.pages || [])
    .flatMap(page => page.visibleFindings.map(item => ({ page, item }))));
const detailPages = computed(() => Math.ceil(details.value.length / detailPageSize));
const visibleDetails = computed(() => details.value.slice((detailPage.value - 1) * detailPageSize, detailPage.value * detailPageSize));
watch([kind, includeHidden], () => { detailPage.value = 1; });
watch(detailPages, count => { detailPage.value = Math.min(detailPage.value, Math.max(1, count)); });

function batchStatus(pages, total, partial) {
    if (!pages.length) return '当前范围没有幻灯片';
    if (kind.value !== 'all' && partial) return `已列出 ${total} 项匹配问题`;
    if (total) return `发现 ${total} 项问题`;
    return kind.value === 'all' ? '未发现问题' : '未发现该类问题';
}

function toggleDetails(id) {
    expanded.value = expanded.value === id ? '' : id;
    detailPage.value = 1;
}

/** 将对象位置与原稿快照摘要一并交给单份检查。@author WangYunL */
function inspectFinding(row, page, item) {
    emit('inspect', row.file, { revision: row.report.revision, number: page.number, item, includeHidden: includeHidden.value });
}

/** 使用当前批量筛选出的该文件问题页，生成前由后端复核摘要。@author WangYunL */
function openIssueHandout(row) {
    emit('issue-handout', row.file, presentationIssueHandoutSelection(row.pages, row.report.revision));
}

function show(files) {
    close();
    archiveNotice.value = '';
    archiveError.value = '';
    archiveLayout.value = 'twoSlides';
    archivePaper.value = 'a4';
    archiveShortEdgeMm.value = 210;
    archiveLongEdgeMm.value = 297;
    archiveOrientation.value = 'portrait';
    archiveSlideOrder.value = 'row';
    archiveMargins.value = 'standard';
    archiveSlideFrames.value = true;
    archiveSlideNumbers.value = true;
    archiveHeader.value = '';
    archiveFooter.value = '';
    archivePageNumbers.value = true;
    includeHidden.value = false;
    kind.value = 'all';
    fileQuery.value = '';
    fileStatus.value = 'all';
    expanded.value = '';
    detailPage.value = 1;
    rows.value = files.map(file => ({ file }));
    visible.value = true;
    void run();
}

function update(index, row) {
    const next = [...rows.value];
    next[index] = row;
    rows.value = next;
}

/** 指定文件时重读该行，支持停止并恢复正在刷新前的结果。@author WangYunL */
async function run(fileId) {
    if (running.value) return;
    const current = new AbortController();
    operation = current;
    running.value = true;
    try {
        for (const [index, row] of rows.value.entries()) {
            if (fileId ? row.file.id !== fileId : row.report) continue;
            const { file } = row;
            update(index, { ...row, active: true });
            try {
                const report = await loadPresentationInspectionReport(file.id, current.signal);
                if (!current.signal.aborted) update(index, { file, report });
            } catch (failure) {
                if (!current.signal.aborted) update(index, { file, error: message(failure, '无法检查此演示文稿。') });
            }
            if (current.signal.aborted) return;
        }
    } finally {
        if (!current.signal.aborted) running.value = false;
    }
}

function cancel() {
    operation?.abort();
    operation = undefined;
    running.value = false;
    rows.value = rows.value.map(row => row.active ? { ...row, active: false } : row);
}

function exportCsv() {
    // 每条明细使用所属文稿的批量检查快照。@author WangYunL
    const csv = presentationBatchCsv(shownResults.value, issueAddress);
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, 'PPTX-批量放映前检查.csv');
}

function issueAddress(row, page, item) {
    return presentationIssueAddress(router, row.file.id, row.report?.revision, page.number, item, includeHidden.value);
}

/** 固定点击时的筛选范围，每份文件分别交付页号和检查版本。@author WangYunL */
async function exportArchive() {
    if (archiving.value) return;
    const currentRows = shownResults.value;
    const files = currentRows.filter(row => row.hasDetails).map(row => {
        const target = presentationIssueHandoutSelection(row.pages, row.report.revision);
        return { id: row.file.id, pages: target.pages, includeHidden: target.includeHidden, expectedRevision: target.revision };
    });
    if (!files.length) return;
    const current = new AbortController();
    archiveRequest = current;
    archiving.value = true;
    archiveError.value = '';
    archiveNotice.value = `正在生成 ${files.length} 份问题页讲义。`;
    try {
        const customPaper = handoutCustomPaperFields(archivePaper.value, archiveShortEdgeMm.value, archiveLongEdgeMm.value);
        const options = { layout: archiveLayout.value, paper: archivePaper.value, orientation: archiveOrientation.value,
            margins: archiveMargins.value,
            slideOrder: supportsHandoutSlideOrder(archiveLayout.value) ? archiveSlideOrder.value : 'row',
            showSlideFrames: archiveSlideFrames.value, showSlideNumbers: archiveSlideNumbers.value,
            headerText: archiveHeader.value, footerText: archiveFooter.value, showPageNumbers: archivePageNumbers.value, ...customPaper };
        const { blob, headers } = await request('onlyoffice/conversion/presentation-handout-batch', {
            method: 'POST', json: { files, options, checklist: presentationBatchRows(currentRows, issueAddress) },
            binary: true, includeHeaders: true, signal: current.signal
        });
        current.signal.throwIfAborted();
        const count = headers.get('X-Office-Handouts-Exported');
        if (blob.type !== 'application/zip' || count === null) throw new Error('未取得完整的讲义归档。');
        downloadComparisonBlob(blob, 'PPTX-问题页讲义.zip');
        archiveNotice.value = `已生成 ${count} / ${files.length} 份讲义，详情见归档内的导出结果。`;
    } catch (failure) {
        if (!current.signal.aborted) {
            archiveNotice.value = '';
            archiveError.value = message(failure, '无法生成问题页讲义归档。');
        }
    } finally {
        if (archiveRequest === current) {
            archiving.value = false;
            archiveRequest = undefined;
        }
    }
}

function cancelArchive() {
    if (!archiveRequest) return;
    archiveRequest.abort();
    archiveRequest = undefined;
    archiving.value = false;
    archiveNotice.value = '';
}

function close() {
    cancel();
    cancelArchive();
}

onBeforeUnmount(close);
defineExpose({ show });
</script>

<style scoped>
.batch-toolbar { display: flex; gap: 8px 20px; align-items: center; flex-wrap: wrap; }
.batch-toolbar p, .batch-files p { margin: 0; }
.batch-toolbar select { max-width: 100%; padding: 4px 6px; border-radius: 5px; border: 1px solid var(--office-line); color: inherit; background: var(--office-surface); }
.batch-filters { gap: 8px 14px; }
.batch-filters label { display: flex; gap: 6px; align-items: center; }
.batch-search { flex: 1 1 260px; min-width: 0; }
.batch-search input { flex: 1; min-width: 0; padding: 5px 7px; border-radius: 5px; border: 1px solid var(--office-line); color: inherit; background: var(--office-surface); }
.batch-archive-options > .batch-toolbar { margin-top: 8px; }
.batch-archive-options label { display: flex; align-items: center; gap: 6px; }
.batch-archive-margins { gap: 8px 14px; }
.batch-archive-options summary { cursor: pointer; }
.batch-paper-edge { width: 6rem; min-width: 0; padding: 4px 6px; border-radius: 5px; border: 1px solid var(--office-line); color: inherit; background: var(--office-surface); }
.batch-files { margin: 0; padding: 0; list-style: none; max-height: 55dvh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.batch-files li { padding: 10px 12px; overflow-wrap: anywhere; }
.batch-files li + li { border-top: 1px solid var(--office-line); }
.batch-file { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 6px 12px; }
.batch-file > div:first-child { flex: 1 1 15rem; min-width: 0; }
.batch-file__actions, .batch-details__navigation { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.batch-file__actions :deep(.el-button + .el-button), .batch-details__navigation :deep(.el-button + .el-button) { margin-inline-start: 0; }
.batch-details { margin-top: 8px; border: 1px solid var(--office-line); border-radius: 6px; overflow: hidden; }
.batch-details > button { display: grid; gap: 3px; width: 100%; text-align: start; padding: 7px 9px; color: inherit; background: var(--office-surface); border: 0; border-bottom: 1px solid var(--office-line); cursor: pointer; overflow-wrap: anywhere; }
.batch-details > button:hover, .batch-details > button:focus-visible { background: var(--office-soft, #eef3ff); }
.batch-details__navigation { padding: 5px 9px; }
.batch-files p, .batch-files small { color: var(--office-muted); }
</style>
