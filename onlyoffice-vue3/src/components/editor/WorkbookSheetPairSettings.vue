<template>
    <ElDialog v-model="visible" title="指定工作表配对" class="document-dialog"
        width="min(720px, calc(100% - 24px))" append-to-body destroy-on-close>
        <form class="sheet-pair-settings" @submit.prevent="submit">
            <p>指定两侧工作表的对应关系，按单元格地址比较。</p>
            <div class="sheet-pair-settings__presets" role="group" aria-label="工作表配对设置复用">
                <ElButton native-type="button" :disabled="!canImport" @click="presetInput?.click()">导入配对设置</ElButton>
                <ElButton native-type="button" :disabled="!canApply" @click="downloadPreset">下载配对设置</ElButton>
                <ElButton v-if="!sameWorkbook" native-type="button" :disabled="!canImport" :loading="suggestionLoading" @click="loadSuggestions">查找配对建议</ElButton>
                <input ref="presetInput" type="file" accept=".json,application/json" :disabled="!canImport" hidden @change="importPreset" />
            </div>
            <label class="sheet-pair-settings__scope"><input v-model="selectedOnly" type="checkbox" :disabled="sameWorkbook"> 仅比较指定工作表</label>
            <p v-if="loading" role="status">正在读取两份工作簿的工作表…</p>
            <p v-else-if="error" class="document-dialog__error" role="alert">
                {{ error }} <ElButton native-type="button" link @click="load">重试</ElButton>
            </p>
            <p v-if="presetError" class="document-dialog__error" role="alert">{{ presetError }}</p>
            <p v-else-if="presetNotice" role="status">{{ presetNotice }}</p>
            <p v-if="suggestionError" class="document-dialog__error" role="alert">{{ suggestionError }}</p>
            <p v-else-if="suggested && !suggested.length" role="status">未找到表头匹配且唯一的异名工作表。</p>
            <ul v-if="suggested?.length" class="sheet-pair-settings__suggestions" aria-label="配对建议">
                <li v-for="pair in suggested" :key="pair.original">
                    <span>{{ pair.original }} → {{ pair.revised }}</span>
                    <ElButton native-type="button" link :disabled="used('original', pair.original) || used('revised', pair.revised)"
                        @click="addSuggestion(pair)">加入配对</ElButton>
                </li>
            </ul>
            <div v-if="original.length && revised.length" class="sheet-pair-settings__list">
                <div v-for="(row, index) in rows" :key="row.id" class="sheet-pair-settings__row">
                    <label>原表
                        <select v-model="row.original" :aria-label="'配对 ' + (index + 1) + ' 原表'">
                            <option value="">选择原表工作表</option>
                            <option v-for="name in original" :key="name" :value="name" :disabled="used('original', name, row.id) || (sameWorkbook && name === row.revised)">{{ name }}</option>
                        </select>
                    </label>
                    <label>新版
                        <select v-model="row.revised" :aria-label="'配对 ' + (index + 1) + ' 新版'">
                            <option value="">选择新版工作表</option>
                            <option v-for="name in revised" :key="name" :value="name" :disabled="used('revised', name, row.id) || (sameWorkbook && name === row.original)">{{ name }}</option>
                        </select>
                    </label>
                    <ElButton native-type="button" :aria-label="'移除配对 ' + (index + 1)" @click="rows.splice(index, 1)">移除</ElButton>
                </div>
            </div>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="rows.length >= Math.min(original.length, revised.length)" @click="add">添加配对</ElButton>
                <ElButton v-if="!sameWorkbook" native-type="button" :disabled="loading || suggestionLoading" @click="apply([])">恢复同名配对</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!canApply">应用配对</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { workbookComparisonSources } from '@/utils/workbookComparisonSources.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { normalizeWorkbookSheetPairs, parseWorkbookSheetPairPreset, workbookSheetPairPresetMaxBytes } from '@/utils/workbookSheetPairPreset.js';

/** 只提交显式配对，空配置交给服务端执行默认同名匹配。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true },
    sameWorkbook: Boolean,
    original: { type: Array, default: () => [] }, revised: { type: Array, default: () => [] } });
const emit = defineEmits(['compare']);
const visible = ref(false);
const rows = ref([]);
const selectedOnly = ref(false);
const options = shallowRef(null);
const loading = ref(false);
const error = ref('');
const presetInput = ref(null);
const presetError = ref('');
const presetNotice = ref('');
const suggested = shallowRef(null);
const suggestionError = ref('');
const suggestionLoading = ref(false);
const original = computed(() => options.value?.originalSheets || props.original);
const revised = computed(() => options.value?.revisedSheets || props.revised);
let sequence = 0;
let pending;
let suggestionRequest;
let importGeneration = 0;
const draftPairs = computed(() => normalizeWorkbookSheetPairs(rows.value));
const canImport = computed(() => !loading.value && original.value.length > 0 && revised.value.length > 0);
const canApply = computed(() => !loading.value && !suggestionLoading.value && draftPairs.value?.length > 0 && available(draftPairs.value));

function available(pairs) {
    return pairs.every(pair => original.value.includes(pair.original) && revised.value.includes(pair.revised)
        && (!props.sameWorkbook || pair.original !== pair.revised));
}

function used(side, name, id) { return rows.value.some(row => row.id !== id && row[side] === name); }

function add() { rows.value.push({ id: ++sequence, original: '', revised: '' }); }

function cancel() {
    importGeneration++;
    pending?.abort();
    pending = undefined;
    loading.value = false;
    suggestionRequest?.abort();
    suggestionRequest = undefined;
    suggestionLoading.value = false;
}

/** 候选只填入明确选择的草稿项，不覆盖已有配对或自动比较。@author WangYunL */
async function loadSuggestions() {
    if (!canImport.value || suggestionLoading.value) return;
    const current = new AbortController();
    suggestionRequest = current;
    suggestionError.value = '';
    suggested.value = null;
    suggestionLoading.value = true;
    try {
        const json = workbookComparisonSources(props.comparison);
        const pairs = await request('documents/compare-workbooks/sheet-pair-suggestions', { method: 'POST', json, signal: current.signal });
        if (suggestionRequest !== current) return;
        const normalized = normalizeWorkbookSheetPairs(pairs);
        if (!normalized || !available(normalized)) throw new Error('未取得有效的配对建议。');
        suggested.value = normalized;
    } catch (failure) {
        if (suggestionRequest === current) suggestionError.value = message(failure, '读取配对建议失败，请重试。');
    } finally {
        if (suggestionRequest === current) {
            suggestionRequest = undefined;
            suggestionLoading.value = false;
        }
    }
}

function addSuggestion(pair) {
    if (used('original', pair.original) || used('revised', pair.revised)) return;
    const empty = rows.value.find(row => !row.original && !row.revised);
    if (empty) Object.assign(empty, pair);
    else rows.value.push({ ...pair, id: ++sequence });
}

/** 完整比较失败时，单独读取两侧工作表名称。@author WangYunL */
async function load() {
    cancel();
    const current = new AbortController();
    pending = current;
    loading.value = true;
    error.value = '';
    try {
        const json = workbookComparisonSources(props.comparison);
        const listed = await request('documents/compare-workbooks/sheet-options', { method: 'POST', json, signal: current.signal });
        if (pending !== current) return;
        if (!Array.isArray(listed?.originalSheets) || !listed.originalSheets.length
            || !Array.isArray(listed?.revisedSheets) || !listed.revisedSheets.length) {
            throw new Error('未取得两侧工作表名称。');
        }
        options.value = listed;
    } catch (failure) {
        if (pending === current) error.value = message(failure, '读取工作表名称失败，请重试。');
    } finally {
        if (pending === current) {
            pending = undefined;
            loading.value = false;
        }
    }
}

function show(pairs, restricted = false) {
    options.value = null;
    error.value = '';
    presetError.value = '';
    presetNotice.value = '';
    suggested.value = null;
    suggestionError.value = '';
    rows.value = pairs.map(pair => ({ ...pair, id: ++sequence }));
    selectedOnly.value = props.sameWorkbook || restricted;
    if (!rows.value.length) add();
    visible.value = true;
    if (!original.value.length || !revised.value.length) void load();
}

function apply(pairs, restricted = false) {
    visible.value = false;
    emit('compare', pairs, restricted);
}

function submit() {
    if (canApply.value) apply(draftPairs.value, selectedOnly.value);
}

function downloadPreset() {
    if (!canApply.value) return;
    const data = { version: 1, sheetPairs: draftPairs.value, selectedSheetsOnly: selectedOnly.value };
    const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(props.comparison.revisedName, '-工作表配对设置.json'));
}

/** 只有设置完整且表名都存在时才替换草稿；应用配对仍由用户确认。@author WangYunL */
async function importPreset(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || !canImport.value) return;
    const current = ++importGeneration;
    presetError.value = '';
    presetNotice.value = '';
    try {
        const preset = file.size <= workbookSheetPairPresetMaxBytes && parseWorkbookSheetPairPreset(await file.text());
        if (current !== importGeneration || !visible.value) return;
        if (!preset) {
            presetError.value = '无法识别工作表配对设置文件。';
            return;
        }
        if (!available(preset.sheetPairs)) {
            presetError.value = props.sameWorkbook ? '请从同一工作簿中配对两张不同的现有工作表。'
                : '设置中的工作表在对应的工作簿中不存在，请核对表名和左右方向。';
            return;
        }
        rows.value = preset.sheetPairs.map(pair => ({ ...pair, id: ++sequence }));
        selectedOnly.value = props.sameWorkbook || preset.selectedSheetsOnly;
        presetNotice.value = '已导入配对设置，请确认后应用。';
    } catch {
        if (current === importGeneration) presetError.value = '读取工作表配对设置文件失败。';
    }
}

watch(visible, opened => { if (!opened) cancel(); }, { flush: 'sync' });
onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 配对按行展示，完整工作表名称在窄屏下仍可见。@author WangYunL */
.sheet-pair-settings p { margin: 0 0 8px; }
.sheet-pair-settings__presets { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.sheet-pair-settings__presets :deep(.el-button + .el-button) { margin: 0; }
.sheet-pair-settings__scope { display: flex; gap: 6px; align-items: center; margin-bottom: 8px; }
.sheet-pair-settings__suggestions { max-height: 18dvh; overflow: auto; list-style: none; margin: 0 0 8px; padding: 0; }
.sheet-pair-settings__suggestions li { display: flex; gap: 6px; align-items: center; justify-content: space-between; overflow-wrap: anywhere; }
.sheet-pair-settings__list { display: grid; gap: 8px; max-height: 48dvh; overflow: auto; }
.sheet-pair-settings__row { display: grid; align-items: end; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto; gap: 8px; }
.sheet-pair-settings__row label { display: grid; gap: 3px; min-width: 0; }
.sheet-pair-settings__row select {
    min-width: 0; padding: 5px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px;
}
@media (max-width: 480px) { .sheet-pair-settings__row { grid-template-columns: minmax(0, 1fr); } }
</style>
