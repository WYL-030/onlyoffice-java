<template>
    <ElDialog v-model="visible" title="演示文稿放映计时清单" width="min(840px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="abort">
        <p v-if="file" class="timing-file">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取已保存的放映计时…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <dl class="timing-summary">
                <div><dt>放映范围</dt><dd>{{ scopeLabel }}</dd></div>
                <div><dt>使用已保存的计时</dt><dd>{{ switchLabel(report.settings?.useTimings) }}</dd></div>
                <div><dt>循环放映</dt><dd>{{ switchLabel(report.settings?.loop) }}</dd></div>
                <div><dt>本次计入</dt><dd>{{ report.slides.length }} 个放映位置</dd></div>
                <div><dt>未计入源页</dt><dd>{{ report.excludedSlides }} / {{ report.sourceSlides }} 张</dd></div>
                <div><dt>自动换片延迟合计</dt><dd>{{ report.settings ? seconds(report.activeDelayTotal) : '待核对' }}</dd></div>
            </dl>
            <p class="form-help">延迟合计根据已保存的换片设置计算。实际放映还受动画、切换效果、手动操作和阅读器影响。</p>
            <form v-if="editing" class="timing-draft" @submit.prevent="applyDraft">
                <strong>设置第 {{ editing.source }} 张幻灯片的换片方式</strong>
                <div class="timing-filters">
                    <label>修改换片方式 <select v-model="draftTrigger">
                        <option v-for="value in editableTriggers" :key="value" :value="value">{{ labels[value] }}</option>
                    </select></label>
                    <label v-if="usesDelay">自动延迟（毫秒）<input v-model.number="draftDelay" type="number"
                        min="0" :max="maxDelay" step="1" required></label>
                    <ElButton @click="editing = null">取消</ElButton>
                    <ElButton native-type="submit" type="primary" :disabled="!validDraft">确认修改</ElButton>
                </div>
                <p v-if="usesDelay && report.settings?.useTimings === false" class="form-help">
                    全局计时当前关闭。本次输入会写入幻灯片；开启全局计时后，放映时才能采用该延迟。
                </p>
            </form>
            <template v-if="report.slides.length">
                <div class="timing-filters">
                    <label>换片方式 <select v-model="trigger">
                        <option value="">全部</option>
                        <option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option>
                    </select></label>
                    <span class="form-help" role="status">当前 {{ filtered.length }} 条</span>
                </div>
                <p v-if="!filtered.length" class="form-help">没有符合条件的幻灯片。</p>
                <div v-else class="timing-table" role="region" aria-label="换片计时详细清单" tabindex="0">
                    <table>
                        <thead><tr><th scope="col">放映顺序</th><th scope="col">源页与标题</th><th scope="col">换片方式</th>
                        <th scope="col">已保存延迟</th><th scope="col">采用的自动延迟</th><th scope="col">操作</th></tr></thead>
                        <tbody><tr v-for="row in filtered" :key="row.position">
                            <th scope="row">{{ row.position }}</th>
                            <td>第 {{ row.source }} 张<span v-if="row.title"> · {{ row.title }}</span></td>
                            <td>{{ labels[row.trigger] }}</td><td>{{ seconds(row.configuredDelay) }}</td>
                            <td>{{ seconds(row.activeDelay) }}</td>
                            <td>
                                <ElButton link :disabled="saving" :aria-label="'设置第 ' + row.source + ' 张换片'"
                                    @click="edit(row)">设置换片</ElButton>
                                <small v-if="drafts.has(row.source)" class="timing-draft-label">
                                    草稿 · {{ draftLabel(drafts.get(row.source)) }}
                                </small>
                            </td>
                        </tr></tbody>
                    </table>
                </div>
            </template>
            <p v-else class="form-help">当前放映范围没有计入的幻灯片。</p>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error" :disabled="loading || saving" @click="load">重新读取</ElButton>
            <ElButton v-if="filtered.length" @click="download">导出当前计时 CSV</ElButton>
            <ElButton v-if="drafts.size" type="primary" :loading="saving" :disabled="Boolean(editing) || saving"
                @click="downloadCopy">下载换片计时副本（{{ drafts.size }} 张）</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 只展示放映设置的只读快照，过滤和导出使用同一页序。@author WangYunL */
const labels = { auto: '自动换片', both: '点击或自动换片', click: '点击换片', unset: '未配置换片触发', unknown: '计时待核对' };
const editableTriggers = ['click', 'auto', 'both', 'unset'];
const maxDelay = 0xffffffff;
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const notice = ref('');
const trigger = ref('');
const drafts = reactive(new Map());
const editing = shallowRef(null);
const draftTrigger = ref('click');
const draftDelay = ref(0);
const usesDelay = computed(() => draftTrigger.value === 'auto' || draftTrigger.value === 'both');
const validDraft = computed(() => !usesDelay.value
    || Number.isInteger(draftDelay.value) && draftDelay.value >= 0 && draftDelay.value <= maxDelay);
let operation;
const filtered = computed(() => (report.value?.slides ?? []).filter(row => !trigger.value || row.trigger === trigger.value));
const scopeLabel = computed(() => {
    const scope = report.value?.settings?.scope;
    if (scope?.kind === 'range') return `第 ${scope.start}–${scope.end} 张`;
    if (scope?.kind === 'custom') return scope.name || '自定义放映';
    return scope?.kind === 'all' ? '全部可放映页' : '范围待核对，按原序列出可放映页';
});

function switchLabel(value) {
    if (value == null) return '待核对';
    return value ? '开启' : '关闭';
}

function seconds(value) {
    return value == null ? '—' : (value / 1000).toLocaleString('zh-CN', { maximumFractionDigits: 3 }) + ' 秒';
}

function abort() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    saving.value = false;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    abort();
    report.value = null;
    error.value = '';
    notice.value = '';
    drafts.clear();
    editing.value = null;
    trigger.value = '';
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const data = await request(`onlyoffice/conversion/${encode(file.value.id)}/presentation-timings`, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取演示文稿计时。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

function triggerFor(click, delay) {
    if (delay != null) return click ? 'both' : 'auto';
    return click ? 'click' : 'unset';
}

/** 自定义放映中即使重复出现，同一张幻灯片也只有一份草稿。@author WangYunL */
function edit(row) {
    const draft = drafts.get(row.source);
    editing.value = row;
    draftTrigger.value = draft ? triggerFor(draft.onClick, draft.advanceAfter) : triggerFor(row.onClick, row.configuredDelay);
    const stored = draft ? draft.advanceAfter : row.configuredDelay;
    draftDelay.value = stored ?? 3000;
    notice.value = '';
}

function applyDraft() {
    if (!editing.value || !validDraft.value) return;
    const { source, onClick: beforeClick, configuredDelay } = editing.value;
    const onClick = draftTrigger.value === 'click' || draftTrigger.value === 'both';
    const advanceAfter = usesDelay.value ? draftDelay.value : null;
    if (onClick === beforeClick && advanceAfter === configuredDelay) drafts.delete(source);
    else drafts.set(source, { page: source, onClick, advanceAfter });
    editing.value = null;
}

function draftLabel(draft) {
    const label = labels[triggerFor(draft.onClick, draft.advanceAfter)];
    return draft.advanceAfter == null ? label : label + ' ' + seconds(draft.advanceAfter);
}

async function downloadCopy() {
    if (!drafts.size || editing.value || saving.value) return;
    const current = new AbortController();
    operation = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        await downloadAttachment(`onlyoffice/conversion/${encode(file.value.id)}/presentation-timings-copy`,
            'PPTX-换片计时副本.pptx', current.signal, { method: 'POST',
                json: { revision: report.value.revision, changes: [...drafts.values()] } });
        if (!current.signal.aborted) notice.value = '换片计时副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            if (failure?.status === 409) {
                drafts.clear();
                editing.value = null;
                report.value = null;
            }
            error.value = message(failure, '暂时无法下载换片计时副本。');
        }
    } finally {
        if (operation === current) saving.value = false;
    }
}

function download() {
    const columns = ['放映范围', '放映顺序', '源页', '标题', '换片方式', '已保存延迟（毫秒）', '采用的自动延迟（毫秒）'];
    const rows = filtered.value.map(row => [
        scopeLabel.value, row.position, row.source, row.title, labels[row.trigger], row.configuredDelay, row.activeDelay
    ]);
    const csv = encodeComparisonCsv([columns, ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(file.value.name, '-放映计时清单.csv'));
}

onBeforeUnmount(abort);
defineExpose({ show });
</script>

<style scoped>
.timing-file, .timing-summary dd { overflow-wrap: anywhere; }
.timing-summary { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(130px, 100%), 1fr));
    gap: 8px; margin: 0; }
.timing-summary div { padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; }
.timing-summary dt { color: var(--office-muted); font-size: 13px; }
.timing-summary dd { margin: 4px 0 0; font-weight: 600; }
.timing-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; }
.timing-filters :is(select, input) { padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink); }
.timing-filters input { max-width: 135px; }
.timing-draft { margin: 0 0 8px; padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; }
.timing-draft strong { display: block; margin-bottom: 6px; }
.timing-draft-label { display: block; color: var(--office-muted); }
.timing-table { max-height: 42dvh; overflow: auto; }
.timing-table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.timing-table :is(th, td) { padding: 7px 5px; text-align: start; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.timing-table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.timing-table th:first-child { width: 11%; }
.timing-table th:nth-child(2) { width: 31%; }
</style>
