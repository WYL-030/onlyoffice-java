<template>
    <ElDialog v-model="visible" title="按编号匹配记录" width="min(700px, calc(100% - 24px))" class="document-dialog"
        append-to-body @close="cancelRead">
        <form class="document-dialog__stack" @submit.prevent="submit">
            <div class="record-settings__presets" role="group" aria-label="编号匹配设置复用">
                <ElButton native-type="button" :disabled="busy" @click="presetFile?.click()">导入匹配设置</ElButton>
                <ElButton native-type="button" :disabled="!ready" @click="downloadSettings">下载匹配设置</ElButton>
                <input ref="presetFile" type="file" accept=".json,application/json" :disabled="busy" hidden @change="importSettings" />
            </div>
            <div class="record-settings__sides">
                <fieldset v-for="side in sides" :key="side.id" :disabled="busy">
                    <legend>{{ side.label }}</legend>
                    <p class="record-settings__filename">{{ side.name }}</p>
                    <label :for="`record-sheet-${side.id}`">工作表
                        <select :id="`record-sheet-${side.id}`" v-model="ranges[side.id].sheet" :aria-label="`${side.label}工作表`">
                            <option v-if="!details" value="">{{ loading ? '正在读取工作表' : '读取表头后选择' }}</option>
                            <option v-for="name in details?.[side.id].sheets || []" :key="name" :value="name">{{ name }}</option>
                        </select>
                    </label>
                    <div class="record-settings__rows">
                        <label :for="`record-header-${side.id}`">表头行
                            <input :id="`record-header-${side.id}`" v-model.number="ranges[side.id].headerRow" :aria-label="`${side.label}表头行`"
                                type="number" min="1" :max="maxRow - 1" step="1" required />
                        </label>
                        <label :for="`record-last-${side.id}`">结束行
                            <input :id="`record-last-${side.id}`" v-model.number="ranges[side.id].lastRow" :aria-label="`${side.label}结束行`"
                                type="number" min="2" :max="maxRow" step="1" placeholder="至末尾" />
                        </label>
                    </div>
                </fieldset>
            </div>
            <div class="record-settings__headers">
                <ElButton native-type="button" :loading="loading" :disabled="!validRanges || busy" @click="inspect()">读取表头</ElButton>
                <span v-if="headersReady && !loading" role="status">找到 {{ commonFields.length }} 个同名字段。</span>
                <span v-else-if="details && !loading" role="status">工作表或表头行有变化，请重新读取表头。</span>
            </div>
            <fieldset class="record-settings__keys" :disabled="!headersReady || busy">
                <legend>编号列（已选 {{ keyFields.length }} / 3）</legend>
                <ElInput v-if="commonFields.length > 8" v-model="keyQuery" aria-label="查找编号列" placeholder="查找编号列" clearable />
                <div v-if="visibleFields.length" class="record-settings__field-list">
                    <label v-for="name in visibleFields" :key="name">
                        <input v-model="keyFields" type="checkbox" :value="name" :disabled="keyFields.length >= 3 && !keyFields.includes(name)" />
                        <span>{{ name }}</span>
                    </label>
                </div>
                <p v-else class="form-help">{{ headersReady ? '没有可选的同名字段。' : '读取表头后显示同名字段。' }}</p>
            </fieldset>
            <label class="record-settings__case">
                <input v-model="ignoreKeyCase" type="checkbox" :disabled="busy" />
                忽略编号中的英文字母大小写
            </label>
            <label class="record-settings__case">
                <input v-model="matchNumericText" type="checkbox" :disabled="busy" />
                允许值相同的文本和数值编号匹配
            </label>
            <p v-if="matchNumericText" class="form-help">例如数值 123 可匹配文本 123，文本 00123 仍保留前导零。</p>
            <fieldset class="record-settings__keys" :disabled="!headersReady || busy">
                <legend>比较字段</legend>
                <label class="record-settings__case">
                    <input v-model="limitCompareFields" type="checkbox" /> 仅比较指定字段
                </label>
                <template v-if="limitCompareFields">
                    <div class="record-settings__compare-controls">
                        <ElInput v-model="compareFieldQuery" aria-label="查找比较字段" placeholder="查找比较字段" clearable @keydown.enter.prevent />
                        <select v-model="compareFieldSide" aria-label="字段所在侧">
                            <option value="">全部字段</option>
                            <option value="both">两侧都有</option>
                            <option value="original">仅原表</option>
                            <option value="revised">仅新版</option>
                        </select>
                        <ElButton native-type="button" :disabled="busy || !unselectedVisibleFields.length"
                            @click="compareFields = [...compareFields, ...unselectedVisibleFields]">选中当前列表</ElButton>
                        <ElButton native-type="button" :disabled="busy || !visibleSelectedCount"
                            @click="clearVisibleCompareFields">取消当前列表</ElButton>
                    </div>
                    <div v-if="visibleCompareFields.length" class="record-settings__field-list" aria-label="可选比较字段">
                        <label v-for="name in visibleCompareFields" :key="name">
                            <input v-model="compareFields" type="checkbox" :value="name" :aria-label="name" />
                            <span>{{ name }}
                                <small v-if="compareFieldSides.get(name) !== 'both'" class="record-settings__field-side">
                                    {{ compareFieldSides.get(name) === 'original' ? '仅原表' : '仅新版' }}
                                </small>
                            </span>
                        </label>
                    </div>
                    <p v-else class="form-help">没有符合条件的字段。</p>
                    <p class="form-help" role="status">
                        已选 {{ compareFields.length }} 个字段<span v-if="compareFields.length > visibleSelectedCount">，其中 {{ compareFields.length - visibleSelectedCount }} 个不在当前列表</span>。记录新增和删除仍会列出。
                    </p>
                </template>
            </fieldset>
            <p class="form-help">组合后的编号须在每份表中唯一。结束行留空时会比较到表尾。</p>
            <div v-if="currentCheck" class="record-settings__check" role="region" aria-label="编号检查结果">
                <div v-if="currentCheck.overview" class="record-settings__match" role="group" aria-label="编号匹配概况">
                    <p role="status">
                        <strong>可匹配 {{ currentCheck.overview.matched }} 条</strong>
                        · 仅原表 {{ currentCheck.overview.originalOnly }} 条
                        · 仅新版 {{ currentCheck.overview.revisedOnly }} 条
                    </p>
                    <p v-if="!currentCheck.overview.matched && (currentCheck.overview.originalOnly || currentCheck.overview.revisedOnly)"
                        class="form-help">两侧没有相同编号，请核对编号列、范围以及文本和数值类型。</p>
                </div>
                <section v-for="side in sides" :key="side.id">
                    <h3>{{ side.label }} · {{ currentCheck[side.id].sheet }}</h3>
                    <p role="status">有效编号（去重）{{ currentCheck[side.id].records }} 个 · 问题 {{ currentCheck[side.id].issueCount }} 处</p>
                    <ul v-if="currentCheck[side.id].issues.length">
                        <li v-for="(issue, index) in currentCheck[side.id].issues" :key="index">
                            {{ issue.message }}
                            <ElButton v-if="issue.address && currentCheck.revision" native-type="button" link type="primary"
                                :disabled="busy" @click="locateIssue(side, issue.address)">定位 {{ issue.address }}</ElButton>
                            <ElButton v-if="issue.previousAddress && currentCheck.revision" native-type="button" link type="primary"
                                :disabled="busy" @click="locateIssue(side, issue.previousAddress)">首次出现 {{ issue.previousAddress }}</ElButton>
                        </li>
                    </ul>
                    <p v-if="currentCheck[side.id].issueCount > currentCheck[side.id].issues.length" class="form-help">
                        已显示前 {{ currentCheck[side.id].issues.length }} 处。
                    </p>
                    <details v-if="currentCheck.overview?.[side.id + 'Samples'].length">
                        <summary>独有记录样例（{{ currentCheck.overview[side.id + 'Samples'].length }} 条）</summary>
                        <ul>
                            <li v-for="sample in currentCheck.overview[side.id + 'Samples']" :key="sample.address">
                                {{ sample.key }}
                                <ElButton v-if="currentCheck.revision" native-type="button" link type="primary"
                                    :disabled="busy" @click="locateIssue(side, sample.address)">定位 {{ sample.address }}</ElButton>
                            </li>
                        </ul>
                    </details>
                </section>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-else-if="notice" class="form-help" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="visible = false">取消</ElButton>
                <ElButton native-type="button" :loading="checking" :disabled="!ready" @click="checkRecords">检查编号</ElButton>
                <ElButton v-if="currentCheck?.revision && (currentCheck.original.issueCount || currentCheck.revised.issueCount)"
                    native-type="button" :loading="exportingCheck" :disabled="busy" @click="exportRecordCheck">下载完整问题清单</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!ready">比较记录</ElButton>
            </div>
        </form>
    </ElDialog>
    <WorkbookRecordIssueViewer ref="issueViewer" @stale="recordCheck = null" />
</template>

<script setup>
import { computed, onUnmounted, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { message, request } from '@/api/http.js';
import { workbookComparisonSources } from '@/utils/workbookComparisonSources.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { maxWorkbookRow as maxRow, parseWorkbookRecordPreset, workbookRecordPresetMaxBytes } from '@/utils/workbookRecordPreset.js';
import WorkbookRecordIssueViewer from './WorkbookRecordIssueViewer.vue';

/** 每一侧独立选择工作表和范围，读取同名表头后可选编号组合。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true } });
const emit = defineEmits(['compare']);
const sides = computed(() => [
    { id: 'original', label: '原表', name: props.comparison.originalName },
    { id: 'revised', label: '新版', name: props.comparison.revisedName }
]);
const ranges = reactive({ original: { sheet: '', headerRow: 1, lastRow: '' }, revised: { sheet: '', headerRow: 1, lastRow: '' } });
const visible = ref(false);
const loading = ref(false);
const error = ref('');
const notice = ref('');
const presetFile = ref(null);
const details = shallowRef(null);
const keyFields = ref([]);
const ignoreKeyCase = ref(false);
const matchNumericText = ref(false);
const limitCompareFields = ref(false);
const compareFields = ref([]);
const compareFieldQuery = ref('');
const compareFieldSide = ref('');
const keyQuery = ref('');
const readSignature = ref('');
const checking = ref(false);
const exportingCheck = ref(false);
const busy = computed(() => loading.value || checking.value || exportingCheck.value);
const recordCheck = shallowRef(null);
const issueViewer = ref(null);
let operation;
let generation = 0;

const signature = computed(() => JSON.stringify(sides.value.map(({ id }) => [ranges[id].sheet, ranges[id].headerRow])));
const headersReady = computed(() => readSignature.value === signature.value);
const commonFields = computed(() => {
    if (!details.value) return [];
    const second = new Set(details.value.revised.fields);
    return details.value.original.fields.filter(field => second.has(field));
});
const eligibleFields = computed(() => details.value ? [...new Set([...details.value.original.fields, ...details.value.revised.fields])] : []);
/** 根据两侧表头标记字段所在侧，搜索与批量勾选均使用同一列表。@author WangYunL */
const compareFieldSides = computed(() => {
    const original = new Set(details.value?.original.fields);
    const revised = new Set(details.value?.revised.fields);
    return new Map(eligibleFields.value.map(name => [name, original.has(name) && revised.has(name)
        ? 'both' : original.has(name) ? 'original' : 'revised']));
});
const visibleCompareFields = computed(() => {
    const query = compareFieldQuery.value.trim().toLocaleLowerCase();
    const side = compareFieldSide.value;
    return eligibleFields.value.filter(field => (!side || compareFieldSides.value.get(field) === side)
        && field.toLocaleLowerCase().includes(query));
});
const unselectedVisibleFields = computed(() => {
    const selected = new Set(compareFields.value);
    return visibleCompareFields.value.filter(field => !selected.has(field));
});
const visibleSelectedCount = computed(() => visibleCompareFields.value.length - unselectedVisibleFields.value.length);
const visibleFields = computed(() => {
    const term = keyQuery.value.trim().toLocaleLowerCase();
    return commonFields.value.filter(field => keyFields.value.includes(field) || field.toLocaleLowerCase().includes(term));
});
const validRanges = computed(() => sides.value.every(({ id }) => {
    const { headerRow, lastRow } = ranges[id];
    return Number.isInteger(headerRow) && headerRow > 0 && headerRow < maxRow
        && (lastRow === '' || Number.isInteger(lastRow) && lastRow > headerRow && lastRow <= maxRow);
}));
const ready = computed(() => !busy.value && validRanges.value && headersReady.value && keyFields.value.length > 0
    && (!limitCompareFields.value || compareFields.value.length > 0));
const checkSignature = computed(() => JSON.stringify(recordOptions()));
const currentCheck = computed(() => recordCheck.value?.signature === checkSignature.value ? recordCheck.value.result : null);

function rangeOptions() {
    return Object.fromEntries(sides.value.map(({ id }) => {
        const { sheet, headerRow, lastRow } = ranges[id];
        return [id, { sheet, headerRow, lastRow: lastRow === '' ? null : lastRow }];
    }));
}

/** 选项随比较、预检及设置文件使用，默认保持原有精确规则。@author WangYunL */
function recordOptions() {
    return { ...rangeOptions(), keyFields: [...keyFields.value], ...(ignoreKeyCase.value ? { ignoreKeyCase: true } : {}),
        ...(matchNumericText.value ? { matchNumericText: true } : {}),
        ...(limitCompareFields.value ? { compareFields: [...compareFields.value] } : {}) };
}

function recordCheckRequest() {
    return { ...workbookComparisonSources(props.comparison), records: recordOptions() };
}

function clearVisibleCompareFields() {
    const visible = new Set(visibleCompareFields.value);
    compareFields.value = compareFields.value.filter(field => !visible.has(field));
}

/** 单元格地址来自预检结果，位置窗口仍使用该次预检的保存版本。@author WangYunL */
function locateIssue(side, address) {
    const checked = currentCheck.value;
    if (!checked?.revision || busy.value) return;
    issueViewer.value?.show({ ...recordCheckRequest(), revision: checked.revision, side: side.id },
        { sheet: checked[side.id].sheet, address }, side.label);
}

/** 预检保存发起时的选项签名，变更范围或编号列后隐藏旧结果。@author WangYunL */
async function checkRecords() {
    if (!ready.value) return;
    const signature = checkSignature.value;
    const controller = new AbortController();
    operation = controller;
    recordCheck.value = null;
    checking.value = true;
    error.value = '';
    notice.value = '';
    try {
        const json = recordCheckRequest();
        const result = await request('documents/compare-workbooks/record-check', { method: 'POST', json, signal: controller.signal });
        if (!controller.signal.aborted && signature === checkSignature.value) recordCheck.value = { signature, result };
    } catch (failure) {
        if (!controller.signal.aborted && signature === checkSignature.value) error.value = message(failure, '暂时无法检查编号。');
    } finally {
        if (operation === controller) {
            operation = undefined;
            checking.value = false;
        }
    }
}

/** 将检查版本连同设置提交，源文件保存后要求重新检查。@author WangYunL */
async function exportRecordCheck() {
    const revision = currentCheck.value?.revision;
    if (busy.value || !revision) return;
    const controller = new AbortController();
    operation = controller;
    exportingCheck.value = true;
    error.value = '';
    try {
        const json = { ...recordCheckRequest(), revision };
        const blob = await request('documents/compare-workbooks/record-check/export',
            { method: 'POST', json, binary: true, signal: controller.signal });
        if (!controller.signal.aborted) downloadComparisonBlob(blob, '编号检查问题清单.csv');
    } catch (failure) {
        if (!controller.signal.aborted) {
            if (failure?.status === 409) recordCheck.value = null;
            error.value = message(failure, '暂时无法下载编号检查问题清单。');
        }
    } finally {
        if (operation === controller) {
            operation = undefined;
            exportingCheck.value = false;
        }
    }
}

/** 先读取目标表头，通过后再更新输入；缺失编号列时要求重新选择组合。@author WangYunL */
async function inspect(requested, preferredKeys = keyFields.value) {
    if (busy.value || (!requested && !validRanges.value)) return;
    const selectedRanges = requested || rangeOptions();
    const controller = new AbortController();
    operation = controller;
    recordCheck.value = null;
    error.value = '';
    notice.value = '';
    loading.value = true;
    try {
        const json = { ...workbookComparisonSources(props.comparison), records: selectedRanges };
        const metadata = await request('documents/compare-workbooks/record-fields', { method: 'POST', json, signal: controller.signal });
        if (controller.signal.aborted) return;
        for (const { id } of sides.value) {
            const range = selectedRanges[id];
            Object.assign(ranges[id], { sheet: metadata[id].selectedSheet, headerRow: range.headerRow, lastRow: range.lastRow ?? '' });
        }
        details.value = metadata;
        readSignature.value = signature.value;
        const available = preferredKeys.every(field => commonFields.value.includes(field));
        keyFields.value = available ? [...preferredKeys] : [];
        if (requested) ignoreKeyCase.value = requested.ignoreKeyCase === true;
        if (requested) matchNumericText.value = requested.matchNumericText === true;
        if (!available) notice.value = '部分编号列在当前工作簿中不可用，请重新选择编号列。';
        if (requested) limitCompareFields.value = Boolean(requested.compareFields);
        const wantedFields = requested ? requested.compareFields || [] : compareFields.value;
        compareFields.value = wantedFields.filter(field => eligibleFields.value.includes(field));
        if (compareFields.value.length !== wantedFields.length) {
            compareFields.value = [];
            notice.value = '部分比较字段在当前工作簿中不可用，请重新选择字段范围。';
        }
        compareFieldQuery.value = '';
        compareFieldSide.value = '';
        keyQuery.value = '';
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '暂时无法读取表头，请重试。');
    } finally {
        if (operation === controller) {
            operation = undefined;
            loading.value = false;
        }
    }
}

function show(previous) {
    cancelRead();
    visible.value = true;
    if (previous) void inspect(previous, previous.keyFields);
    else if (!details.value) void inspect();
}

function cancelRead() {
    generation++;
    operation?.abort();
    operation = undefined;
    loading.value = false;
    checking.value = false;
    exportingCheck.value = false;
    recordCheck.value = null;
}

function downloadSettings() {
    if (!ready.value) return;
    const records = recordOptions();
    const blob = new Blob([JSON.stringify({ version: 1, records }, null, 2)], { type: 'application/json;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(props.comparison.revisedName, '-编号匹配设置.json'));
}

async function importSettings(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || busy.value) return;
    const current = ++generation;
    error.value = '';
    notice.value = '';
    try {
        const records = file.size <= workbookRecordPresetMaxBytes && parseWorkbookRecordPreset(await file.text());
        if (current !== generation || !visible.value) return;
        if (!records) {
            error.value = '无法识别编号匹配设置文件。';
            return;
        }
        await inspect(records, records.keyFields);
    } catch {
        if (current === generation) error.value = '无法读取编号匹配设置文件。';
    }
}

function submit() {
    if (!ready.value) return;
    visible.value = false;
    emit('compare', recordOptions());
}

onUnmounted(cancelRead);
defineExpose({ show });
</script>

<style scoped>
/* 两侧使用各自的行号控件，长名称在窄屏不遮挡字段。@author WangYunL */
.record-settings__sides { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.record-settings__sides fieldset, .record-settings__keys { min-width: 0; padding: 8px 12px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.record-settings__sides legend, .record-settings__keys legend { padding: 0 3px; color: var(--office-ink); font-weight: 650; }
.record-settings__filename { max-width: 100%; margin: 0 0 8px; color: var(--office-muted); overflow-wrap: anywhere; }
.record-settings__rows { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 8px; }
.record-settings__sides :is(input, select) { width: 100%; min-width: 0; min-height: 32px; padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.record-settings__headers { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.record-settings__presets { display: flex; flex-wrap: wrap; gap: 6px; }
.record-settings__presets :deep(.el-button + .el-button) { margin: 0; }
.record-settings__headers span { color: var(--office-muted); font-size: 13px; }
.record-settings__field-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); max-height: 108px; overflow-y: auto; gap: 2px 10px; }
.record-settings__field-list label { display: flex; flex-direction: row; gap: 6px; align-items: baseline; overflow-wrap: anywhere; }
.record-settings__field-list input { flex-shrink: 0; }
.record-settings__case { display: flex; align-items: center; gap: 6px; }
.record-settings__compare-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; margin-block: 6px; }
.record-settings__compare-controls .el-input { flex: 1 1 160px; }
.record-settings__compare-controls select { min-height: 32px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.record-settings__compare-controls :deep(.el-button + .el-button) { margin: 0; }
.record-settings__field-side { display: inline-block; margin-inline: 3px; color: var(--office-muted); font-size: 12px; }
/* 问题较多时滚动查看，保留底部检查和比较入口。@author WangYunL */
.record-settings__check { max-height: 30dvh; overflow: auto; padding: 8px 12px; border: 1px solid var(--office-line); border-radius: 6px; overflow-wrap: anywhere; }
.record-settings__check h3 { margin: 0; font-weight: 650; }
.record-settings__check section + section { margin-top: 10px; }
.record-settings__check ul { list-style: disc; padding-inline-start: 20px; }
.record-settings__match { padding-block-end: 8px; margin-block-end: 8px; border-block-end: 1px solid var(--office-line); }
.record-settings__check details summary { cursor: pointer; }
@media (max-width: 540px) {
    .record-settings__sides { grid-template-columns: minmax(0, 1fr); }
}
</style>
