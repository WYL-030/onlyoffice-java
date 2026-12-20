<template>
    <section class="workspace-content document-workspace conversion-workspace" aria-labelledby="conversion-title">
        <WorkspacePageHeader heading-id="conversion-title" title="格式转换" icon="convert">
            <ElButton class="document-command" :disabled="loading || running || Boolean(error)" @click="planDialog?.show()">导入转换方案</ElButton>
            <ElButton class="document-command" :loading="loading" :disabled="running" @click="load()"><WorkspaceIcon name="refresh" />刷新文件</ElButton>
        </WorkspacePageHeader>

        <section class="workspace-panel" aria-labelledby="queue-title">
            <div class="workspace-list-bar">
                <div class="workspace-list-heading"><h2 id="queue-title">转换队列</h2><span class="workspace-list-count">{{ rows.length }} / {{ limit }} 项</span></div>
                <form class="conversion-add workspace-actions" @submit.prevent="addSelection">
                    <ElSelect v-model="sourceId" aria-label="源文件" placeholder="搜索文件库" filterable popper-class="conversion-source-options"
                        :disabled="loading || running || rows.length >= limit">
                        <ElOption v-for="file in availableSources" :key="file.id" :value="file.id" :label="file.name">
                            <span class="conversion-source-name">{{ file.name }}</span>
                        </ElOption>
                    </ElSelect>
                    <ElButton v-if="supportsConversionRevision(sourceFile)" link native-type="button" :disabled="loading || running"
                        @click="openVersion()">选择源版本</ElButton>
                    <small v-if="supportsConversionRevision(sourceFile)" class="conversion-picked-version" :title="pickedRevision?.digest">
                        {{ conversionRevisionLabel(pickedRevision) }}
                    </small>
                    <fieldset v-if="sourceFile" ref="targetPicker" class="conversion-output-choices" :disabled="loading || running">
                        <legend>输出格式（可多选）</legend>
                        <label v-for="format in sourceFile.targets" :key="format">
                            <input v-model="chosenTargets" type="checkbox" :value="format"
                                :disabled="hasOutput(sourceId, format, pickedRevision) || (!chosenTargets.includes(format) && chosenTargets.length >= remaining)" />
                            {{ format.toUpperCase() }}<small v-if="hasOutput(sourceId, format, pickedRevision)">已在队列</small>
                        </label>
                    </fieldset>
                    <ElButton native-type="submit" class="workspace-action"
                        :disabled="loading || running || !sourceFile || !chosenTargets.length || chosenTargets.length > remaining || Boolean(error)">
                        <WorkspaceIcon name="plus" />加入队列
                    </ElButton>
                </form>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="loading && !rows.length" class="conversion-empty" role="status">正在读取可转换文件…</p>
            <p v-else-if="!rows.length" v-show="!sourceFile" class="conversion-empty">选择源文件和需要的输出格式，再加入队列。</p>
            <template v-else>
                <div class="conversion-queue-tools workspace-actions">
                    <label class="conversion-filter">状态
                        <select v-model="stateFilter" aria-label="转换状态筛选">
                            <option value="all">全部（{{ rows.length }}）</option>
                            <option v-for="(label, state) in stateLabel" :key="state" :value="state">{{ label }}（{{ counts[state] }}）</option>
                        </select>
                    </label>
                    <ElButton class="workspace-action" @click="exportQueue">导出队列清单</ElButton>
                    <ElButton class="workspace-action" @click="exportPlan">保存转换方案 JSON</ElButton>
                    <form v-if="batchTargets.length" class="conversion-batch-target workspace-actions" @submit.prevent="applyBatchTarget(batchTarget)">
                        <label class="conversion-filter">批量目标格式
                            <select v-model="batchTarget" aria-label="批量目标格式" :disabled="running">
                                <option value="">选择格式</option>
                                <option v-for="option in batchTargets" :key="option.format" :value="option.format">
                                    {{ option.format.toUpperCase() }}（{{ option.supported ? option.supported + ' 个未完成项支持' : '可追加' }}）
                                </option>
                            </select>
                        </label>
                        <ElButton native-type="submit" class="workspace-action" :disabled="loading || running || !batchChoice?.supported">
                            应用到未完成项
                        </ElButton>
                        <ElButton native-type="button" class="workspace-action" :disabled="loading || running || !appendCount"
                            @click="appendBatchTarget(batchTarget)">追加为新项{{ batchChoice ? `（${appendCount}）` : '' }}</ElButton>
                    </form>
                </div>
                <p v-if="!visibleRows.length" class="conversion-empty" role="status">当前没有「{{ stateLabel[stateFilter] }}」的项目。</p>
                <ul v-else class="conversion-list">
                    <li v-for="row in visibleRows" :key="row.rowId" class="conversion-row" :aria-label="rowLabel(row)">
                        <div class="conversion-file">
                            <strong>{{ row.file.name }}</strong>
                            <span>{{ row.file.fileType.toUpperCase() }}<template v-if="!row.sourceRevision"> · {{ formatSize(row.file.size) }}</template></span>
                            <span v-if="supportsConversionRevision(row.file)" :title="row.sourceRevision?.digest">
                                <template v-if="row.sourceRevision">源版本 · </template>{{ conversionRevisionLabel(row.sourceRevision) }}
                            </span>
                        </div>
                        <label class="conversion-target">
                            <span>目标格式</span>
                            <select :value="row.target" :aria-label="rowLabel(row) + ' 目标格式'" :disabled="running || row.state === 'completed'"
                                @change="selectTarget(row, $event.target.value)">
                                <option v-for="format in row.file.targets" :key="format" :value="format"
                                    :disabled="format !== row.target && hasOutput(row.file.id, format, row.sourceRevision)">{{ format.toUpperCase() }}</option>
                            </select>
                        </label>
                        <span class="conversion-status" :data-state="row.state">{{ stateLabel[row.state] }}</span>
                        <div class="workspace-actions">
                            <ElButton v-if="row.state === 'pending' || row.state === 'failed'" link :disabled="loading || running"
                                :aria-label="(row.state === 'failed' ? '仅重试 ' : '仅转换 ') + rowLabel(row)" @click="runOne(row)">
                                {{ row.state === 'failed' ? '仅重试' : '仅转换' }}
                            </ElButton>
                            <template v-if="row.state === 'pending' || row.state === 'failed'">
                                <ElButton v-if="supportsConversionRevision(row.file)" link :disabled="loading || running"
                                    @click="openVersion(row)">指定源版本</ElButton>
                                <ElButton link :disabled="!canMove(row, -1)" :aria-label="'上移 ' + rowLabel(row)" @click="move(row, -1)">上移</ElButton>
                                <ElButton link :disabled="!canMove(row, 1)" :aria-label="'下移 ' + rowLabel(row)" @click="move(row, 1)">下移</ElButton>
                            </template>
                            <a v-if="row.result" class="document-dialog__link workspace-action"
                                :href="libraryFileAddress(router, row.result.id)" target="_blank" rel="noopener"
                                :aria-label="'在新标签查看 ' + row.result.name">查看成品</a>
                            <ElButton v-if="row.result" link :aria-label="'复制成品链接 ' + row.result.name"
                                @click="copyResultLink(row.result)">复制链接</ElButton>
                            <a v-if="row.result" class="document-dialog__link workspace-action" :href="apiUrl(`documents/${encode(row.result.id)}/download`)">
                                <WorkspaceIcon name="download" />下载
                            </a>
                            <ElButton v-if="availableSourceIds.has(row.file.id) && freeTargets(row.file, row.sourceRevision).length"
                                link :disabled="loading || running || !remaining" @click="chooseMore(row)">追加格式</ElButton>
                            <ElButton link :disabled="running" :aria-label="'移出 ' + rowLabel(row)" @click="remove(row)">移出</ElButton>
                        </div>
                        <p v-if="row.error" class="document-dialog__error conversion-detail" role="alert">{{ row.error }}</p>
                        <div v-if="row.result" class="conversion-detail conversion-result">
                            <span>已保存至文件库 · {{ row.result.name }}</span>
                            <label class="conversion-archive-option">
                                <input v-model="archiveIds" type="checkbox" :value="row.result.id" :disabled="downloading"
                                    :aria-label="`勾选成品 ${row.result.name}`">加入选中成品 ZIP
                            </label>
                        </div>
                        <p v-if="resultLink?.copied && resultLink.id === row.result?.id" class="conversion-detail" role="status">已复制成品内部链接。</p>
                        <label v-if="resultLink?.address && resultLink.id === row.result?.id" class="conversion-detail conversion-link">
                            手动复制成品链接
                            <input :value="resultLink.address" readonly @focus="$event.target.select()">
                        </label>
                    </li>
                </ul>
                <footer class="conversion-footer workspace-list-bar">
                    <span role="status">完成 {{ counts.completed }} 项 · 失败 {{ counts.failed }} 项 · 待转换 {{ counts.pending }} 项</span>
                    <div class="workspace-actions">
                        <ElButton v-if="canStop" :disabled="stopping" @click="stop">停止后续</ElButton>
                        <ElButton v-else-if="!running && counts.failed" class="workspace-action" :disabled="loading"
                            @click="run('failed')"><WorkspaceIcon name="refresh" />重试失败项</ElButton>
                        <ElButton link :disabled="running" @click="clear">清空队列</ElButton>
                        <label v-if="results.length" class="conversion-archive-option">
                            <input v-model="includeChecksums" type="checkbox" :disabled="downloading">附 SHA-256 校验清单
                        </label>
                        <ElButton v-if="selectedResults.length" class="workspace-action" :disabled="downloading"
                            :loading="zipMode === 'selected'" @click="downloadZip('selected')">
                            下载选中成品 ZIP（{{ selectedResults.length }}）
                        </ElButton>
                        <ElButton class="workspace-action" :disabled="!results.length || downloading" :loading="zipMode === 'all'" @click="downloadZip('all')">
                            <WorkspaceIcon v-if="!downloading" name="download" />下载结果 ZIP
                        </ElButton>
                        <ElButton type="primary" class="workspace-action" :disabled="loading || running || !counts.pending" @click="run('pending')">
                            <WorkspaceIcon name="convert" />开始转换
                        </ElButton>
                    </div>
                </footer>
            </template>
            <p v-if="note" class="conversion-notice" role="status">{{ note }}</p>
            <p v-if="zipStatus" class="conversion-notice" role="status">{{ zipStatus }}</p>
        </section>
        <ConversionQueuePlanDialog ref="planDialog" :inspect="inspectPlan" :append="appendPlan" :blocked="loading || running || Boolean(error)" />
        <ConversionSourceVersionDialog ref="versionDialog" :apply="applyVersion" />
    </section>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue';
import { ElButton, ElOption, ElSelect } from 'element-plus';
import { useRoute, useRouter } from 'vue-router';
import { apiUrl, encode, message } from '@/api/http.js';
import { pinConversionRevision, useDocumentConversionQueue } from '@/hooks/useDocumentConversionQueue.js';
import { formatSize } from '@/utils/format.js';
import { downloadDocumentsZip } from '@/utils/documentZip.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { libraryFileAddress } from '@/utils/libraryFileLink.js';
import { encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { conversionSourceKey, conversionRevisionLabel, serializeConversionPlan, supportsConversionRevision } from '@/utils/conversionQueuePlan.js';
import ConversionQueuePlanDialog from '@/components/document/ConversionQueuePlanDialog.vue';
import ConversionSourceVersionDialog from '@/components/document/ConversionSourceVersionDialog.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import '@/assets/styles/documents.css';

/** 在文件库按来源和保存版本组织多格式转换，成品可单独或打包下载。@author WangYunL 2026-12-19 */
defineOptions({ name: 'DocumentConversionsWorkspace' });
const props = defineProps({ pending: { type: Array, default: () => [] } });
const emit = defineEmits(['reload']);
const route = useRoute();
const router = useRouter();
const sourceId = ref('');
const targetPicker = ref(null);
const chosenTargets = ref([]);
const planDialog = ref(null);
const versionDialog = ref(null);
const versionRow = shallowRef(null);
const pickedRevision = shallowRef(null);
const zipMode = ref('');
const downloading = computed(() => Boolean(zipMode.value));
const archiveIds = ref(new Set());
const includeChecksums = ref(false);
const zipStatus = ref('');
const resultLink = ref(null);
let linkOperation = 0;
const stateFilter = ref('all');
const batchTarget = ref('');
const stateLabel = { pending: '待转换', running: '转换中', completed: '已完成', failed: '失败' };
const { rows, availableSources, results, loading, running, stopping, canStop, counts, limit, error, note,
    load, addTargets, hasOutput, freeTargets, inspectPlan, appendPlan, selectTarget, revisionGroup, changeRevision,
    batchTargets, applyBatchTarget, appendBatchTarget,
    remove, clear, canMove, move, run, runOne, stop } =
    useDocumentConversionQueue(() => props.pending, () => emit('reload'));
const remaining = computed(() => limit - rows.value.length);
const availableSourceIds = computed(() => new Set(availableSources.value.map(file => file.id)));
const sourceFile = computed(() => availableSources.value.find(file => file.id === sourceId.value));
const availableTargets = computed(() => sourceFile.value ? freeTargets(sourceFile.value, pickedRevision.value) : []);
const pickerKey = computed(() => conversionSourceKey(sourceId.value, pickedRevision.value));
const batchChoice = computed(() => batchTargets.value.find(option => option.format === batchTarget.value));
const appendCount = computed(() => Math.min(remaining.value, batchChoice.value?.additions.length ?? 0));

/** 换文件清空选版，同一文件切换保存稿时保留仍可用的输出勾选。@author WangYunL 2026-12-19 */
watch(sourceId, () => { pickedRevision.value = null; }, { flush: 'sync' });
watch([sourceId, pickerKey, availableTargets], ([id, key, formats], [previousId, previousKey]) => {
    if (id && !sourceFile.value) sourceId.value = '';
    const retained = id === previousId ? chosenTargets.value.filter(format => formats.includes(format)) : [];
    chosenTargets.value = key !== previousKey && !retained.length ? formats.slice(0, 1) : retained;
});

/** 筛选只控制显示，成品打包沿用队列顺序及独立勾选状态。@author WangYunL */
const visibleRows = computed(() => stateFilter.value === 'all' ? rows.value
    : rows.value.filter(row => row.state === stateFilter.value));
const selectedResults = computed(() => results.value.filter(file => archiveIds.value.has(file.id)));

watch(results, files => {
    const retained = files.filter(file => archiveIds.value.has(file.id));
    if (retained.length !== archiveIds.value.size) archiveIds.value = new Set(retained.map(file => file.id));
});

watch(batchTargets, formats => {
    if (!formats.some(option => option.format === batchTarget.value)) batchTarget.value = '';
});

/**
 * 按完整队列顺序导出状态，含固定版本时追加版本名称、归档标识和摘要。
 * @returns {void} 触发 CSV 下载。
 * @author WangYunL 2026-12-19
 */
function exportQueue() {
    const header = ['源文件', '源格式', '目标格式', '状态', '结果文件', '失败原因'];
    const data = rows.value.map(row => [
        row.file.name, row.file.fileType.toUpperCase(), row.target.toUpperCase(), stateLabel[row.state],
        row.result?.name, row.error
    ]);
    if (rows.value.some(row => row.sourceRevision)) {
        header.push('转换源版本', '归档文件标识', '归档 SHA-256');
        rows.value.forEach((row, index) => data[index].push(conversionRevisionLabel(row.sourceRevision),
            row.sourceRevision?.fileId || '', row.sourceRevision?.digest || ''));
    }
    const csv = new Blob([encodeComparisonCsv([header, ...data])], { type: 'text/csv;charset=utf-8' });
    saveDownload(csv, '格式转换队列.csv');
}

/**
 * 保存队列顺序、目标格式和固定版本引用。
 * @returns {void} 队列非空时触发方案下载。
 * @author WangYunL 2026-12-19
 */
function exportPlan() {
    if (!rows.value.length) return;
    saveDownload(new Blob([serializeConversionPlan(rows.value)], { type: 'application/json;charset=utf-8' }), '格式转换方案.json');
}

/**
 * 将表单中选定的版本和目标加入队列。
 * @returns {void} 成功后清空来源选择。
 * @author WangYunL 2026-12-19
 */
function addSelection() {
    if (addTargets(sourceId.value, chosenTargets.value, pickedRevision.value)) sourceId.value = '';
}

/**
 * 以源版本和目标格式区分同一文件的多次输出。
 * @param {object} row 队列项。
 * @returns {string} 供队列行与操作按钮使用的可访问名称。
 * @author WangYunL 2026-12-19
 */
function rowLabel(row) {
    const version = row.sourceRevision ? ' · ' + conversionRevisionLabel(row.sourceRevision) : '';
    return row.file.name + version + ' → ' + row.target.toUpperCase();
}

/**
 * 将原队列项的来源和版本带回追加表单。
 * @param {object} row 需要补充目标格式的队列项。
 * @returns {Promise<void>} 等待表单更新后聚焦格式选择。
 * @author WangYunL 2026-12-19
 */
async function chooseMore(row) {
    sourceId.value = row.file.id;
    pickedRevision.value = row.sourceRevision || null;
    await nextTick();
    targetPicker.value?.querySelector('input:enabled')?.focus();
}

/**
 * 打开版本选择器，显示同组未完成项数量。
 * @param {object|null} row 已入队的来源行，空值表示新增表单。
 * @returns {void} 无返回值。
 * @author WangYunL 2026-12-19
 */
function openVersion(row = null) {
    versionRow.value = row;
    if (row) versionDialog.value.show(row.file, row.sourceRevision, revisionGroup(row).length);
    else if (sourceFile.value) versionDialog.value.show(sourceFile.value, pickedRevision.value);
}

/**
 * 先核对保存内容，再绑定到表单或整组未完成项。
 * @param {string} id 文件库来源标识。
 * @param {object|null} revision 所选版本，空值表示执行时读取现稿。
 * @param {AbortSignal} signal 版本选择窗口的取消信号。
 * @returns {Promise<void>} 完成版本绑定，来源变化时向选择器报告错误。
 * @author WangYunL 2026-12-19
 */
async function applyVersion(id, revision, signal) {
    if (revision) await pinConversionRevision(id, revision, signal);
    signal.throwIfAborted();
    if (versionRow.value) changeRevision(versionRow.value, revision);
    else if (sourceFile.value?.id === id) pickedRevision.value = revision;
    else throw new Error('转换来源已变化，请重新选择。');
}

/**
 * 复制文件库内的成品链接，剪贴板不可用时显示可手动复制的地址。
 * @param {object} file 已发布的转换成品。
 * @returns {Promise<void>} 更新当前成品链接的复制状态。
 * @author WangYunL 2026-12-19
 */
async function copyResultLink(file) {
    const current = ++linkOperation;
    const address = libraryFileAddress(router, file.id);
    resultLink.value = null;
    try {
        await navigator.clipboard.writeText(address);
        if (current === linkOperation) resultLink.value = { id: file.id, copied: true };
    } catch {
        if (current === linkOperation) resultLink.value = { id: file.id, address };
    }
}

/**
 * 按成品标识打包成功项，可同时附加校验清单。
 * @param {'selected'|'all'} mode 下载已勾选或全部成功的输出。
 * @returns {Promise<void>} 触发 ZIP 下载并更新结果提示。
 * @author WangYunL 2026-12-19
 */
async function downloadZip(mode) {
    const files = mode === 'selected' ? selectedResults.value : results.value;
    if (!files.length || downloading.value) return;
    zipMode.value = mode;
    zipStatus.value = '';
    try {
        const filename = mode === 'selected' ? '选中转换结果.zip' : '转换结果.zip';
        await downloadDocumentsZip(files.map(file => file.id), filename, { includeChecksums: includeChecksums.value });
        zipStatus.value = 'ZIP 已生成，已发起下载。';
    } catch (failure) {
        zipStatus.value = message(failure, '暂时无法打包转换结果。');
    } finally {
        zipMode.value = '';
    }
}

onMounted(() => {
    const preselected = [].concat(route.query.files || []).filter(file => typeof file === 'string');
    void load(preselected);
});
</script>

<style scoped>
/* 长文件名完整换行，队列状态和底部操作按可用宽度排布。@author WangYunL */
.conversion-empty, .conversion-file span, .conversion-detail, .conversion-notice, .conversion-footer > span { color: var(--office-muted); }
.conversion-add { flex: 0 1 auto; min-width: 0; max-width: 100%; flex-wrap: wrap; }
.conversion-add :deep(.el-select) { flex: 1 1 180px; min-width: 0; }
.conversion-output-choices { display: flex; flex-wrap: wrap; gap: 4px 12px; margin: 0; padding: 4px 8px; min-width: 0;
    border: 1px solid var(--office-line); border-radius: 6px; }
.conversion-output-choices legend, .conversion-output-choices small { font-size: 12px; color: var(--office-muted); }
.conversion-output-choices label { display: inline-flex; align-items: center; gap: 4px; }
.conversion-picked-version { max-width: min(19rem, 100%); overflow-wrap: anywhere; color: var(--office-muted); }
.conversion-notice { overflow-wrap: anywhere; }
.conversion-queue-tools { margin-top: 12px; }
.conversion-filter { display: flex; align-items: center; gap: 6px; }
.conversion-batch-target { margin-inline-start: auto; }
.conversion-list { margin: 14px 0; padding: 0; list-style: none; }
.conversion-row { display: grid; grid-template-columns: minmax(0, 1fr) 140px 75px auto; align-items: center; gap: 6px 12px; padding: 10px 0; border-top: 1px solid var(--office-line); }
.conversion-row:last-child { border-bottom: 1px solid var(--office-line); }
.conversion-file { min-width: 0; display: grid; gap: 3px; overflow-wrap: anywhere; }
.conversion-file span, .conversion-detail { font-size: 12px; }
.conversion-detail { grid-column: 1 / -1; margin: 0; overflow-wrap: anywhere; }
.conversion-result { display: flex; flex-wrap: wrap; gap: 4px 12px; }
.conversion-archive-option { display: inline-flex; align-items: center; gap: 4px; }
.conversion-link { display: grid; gap: 4px; min-width: 0; }
.conversion-link input { width: 100%; box-sizing: border-box; padding: 5px 7px; border: 1px solid var(--office-line); }
.conversion-target { display: grid; gap: 4px; font-size: 12px; }
:is(.conversion-target, .conversion-filter) select { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.conversion-status {
    justify-self: start; padding: 3px 8px; border-radius: 999px;
    color: var(--office-muted); background: var(--office-table-head); font-size: 12px; white-space: nowrap;
}
.conversion-status[data-state='running'] { color: var(--office-accent); background: var(--office-accent-soft); }
.conversion-status[data-state='completed'] { color: var(--office-success); background: var(--el-color-success-light-9); }
.conversion-status[data-state='failed'] { color: var(--office-error); background: var(--el-color-danger-light-9); }
.conversion-source-name { display: block; overflow-wrap: anywhere; }
:global(.conversion-source-options .el-select-dropdown__item) { height: auto; white-space: normal; padding-block: 6px; line-height: 1.5; }
@container workspace-page (max-width: 860px) {
    .conversion-row { grid-template-columns: minmax(0, 1fr) 140px auto; }
    .conversion-row > .workspace-actions { grid-column: 1 / -1; }
    .conversion-batch-target { margin-inline-start: 0; flex-wrap: wrap; }
    .conversion-filter { max-width: 100%; flex-wrap: wrap; }
    .conversion-filter select { max-width: 100%; }
}
@container workspace-page (max-width: 560px) {
    .conversion-row { grid-template-columns: minmax(0, 1fr) auto; }
    .conversion-file { grid-column: 1 / -1; }
}
</style>
