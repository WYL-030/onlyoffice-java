<template>
    <ElDialog v-model="visible" title="原始工作簿定位" class="document-dialog" width="min(1440px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="stop">
        <div class="workbook-native">
            <div class="workbook-native__controls" role="group" aria-label="原表差异导航">
                <template v-if="!browsing">
                    <ElButton :disabled="loading || index <= 0" @click="step(-1)">上一处</ElButton>
                    <span aria-live="polite">第 {{ index + 1 }} / {{ count }} 处<span v-if="change?.record?.key"> · 编号 {{ change.record.key }}</span></span>
                    <ElButton :disabled="loading || index + 1 >= count" @click="step(1)">下一处</ElButton>
                </template>
                <ElButton :disabled="!preview" :aria-expanded="manualOpen" @click="manualOpen = !manualOpen">跳到单元格</ElButton>
                <ElButton v-if="!browsing && manualTargets" @click="returnToDifference">返回当前差异</ElButton>
            </div>
            <form v-if="preview && manualOpen" class="workbook-native__jump" aria-label="指定单元格"
                @submit.prevent="jumpCells">
                <fieldset v-for="side in sides" :key="side.key" :disabled="!sheetChoices[side.key].length">
                    <legend>{{ side.label }}</legend>
                    <label>工作表
                        <select v-model="drafts[side.key].sheet" :aria-label="side.label + '目标工作表'">
                            <option v-for="sheet in sheetChoices[side.key]" :key="sheet" :value="sheet">{{ sheet }}</option>
                        </select>
                    </label>
                    <label>单元格
                        <input v-model.trim="drafts[side.key].address" :aria-label="side.label + '目标单元格'" maxlength="12"
                            placeholder="如 C20" @input="jumpError = ''" />
                    </label>
                </fieldset>
                <div class="workbook-native__controls">
                    <ElButton native-type="submit" type="primary">定位单元格</ElButton>
                    <span v-if="jumpError" class="document-dialog__error" role="alert">{{ jumpError }}</span>
                    <span v-else>留空的一侧保留当前位置。</span>
                </div>
            </form>
            <p v-if="loading" role="status">正在核对来源版本并准备只读工作簿…</p>
            <div v-else-if="error" class="document-dialog__error" role="alert">
                <p>{{ error }}</p>
                <ElButton v-if="stale" @click="recompare">重新比较</ElButton>
                <ElButton v-else @click="load">重试</ElButton>
            </div>
            <div v-if="preview" class="workbook-native__pair">
                <section v-for="side in sides" :key="side.key" class="workbook-native__side" :aria-label="side.label">
                    <header>
                        <strong>{{ side.label }}</strong><span>{{ side.name }}</span>
                        <span v-if="side.target" class="workbook-native__target">{{ targetLabel(side.target) }}</span>
                    </header>
                    <div v-if="side.target" class="workbook-native__sheet">
                        <ComparisonDocumentViewer :key="side.config.document.key" :label="side.label" :server="preview.documentServerUrl"
                            :config="side.config" :workbook-target="side.target" @cell-status="status[side.key] = $event" @close="visible = false" />
                    </div>
                    <p v-if="side.target" class="workbook-native__status" role="status">{{ statusLabel(side) }}</p>
                    <p v-else class="workbook-native__missing">{{ missingTarget }}</p>
                </section>
            </div>
            <div class="document-dialog__footer"><ElButton @click="visible = false">关闭</ElButton></div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { workbookComparisonSources } from '@/utils/workbookComparisonSources.js';
import { normalizeWorkbookCellAddress, workbookCellTarget } from '@/utils/workbookCellNavigation.js';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';

/** 同一次比较的两份快照在弹窗内复用，切换差异只移动只读表格中的选区。@author WangYunL */
const props = defineProps({
    comparison: { type: Object, required: true }, revision: String, records: Object, sheetPairs: Array,
    selectedSheetsOnly: Boolean, change: Object, pair: Object,
    index: Number, count: Number, sheets: { type: Array, default: () => [] }
});
const emit = defineEmits(['step', 'recompare']);
const visible = ref(false);
const preview = shallowRef(null);
const status = reactive({ original: '', revised: '' });
const loading = ref(false);
const error = ref('');
const stale = ref(false);
const sideKeys = ['original', 'revised'];
const browsing = ref(false);
const manualOpen = ref(false);
const manualTargets = shallowRef(null);
const drafts = reactive({ original: { sheet: '', address: '' }, revised: { sheet: '', address: '' } });
const jumpError = ref('');
let operation;

const sheetChoices = computed(() => Object.fromEntries(sideKeys.map(key => [key,
    [...new Set(props.sheets.filter(sheet => !sheet.workbookScope).map(sheet => sheet[key + 'Name']).filter(Boolean))]])));
const sides = computed(() => sideKeys.map(key => ({
    key, label: key === 'original' ? '原表' : '新版', target: manualTargets.value ? manualTargets.value[key] : workbookCellTarget(props.change, props.pair, key),
    name: preview.value?.[key + 'Config']?.document?.title || props.comparison[key + 'Name'], config: preview.value?.[key + 'Config']
})));

/** 根据差异类型显示单边位置提示。@author WangYunL */
const missingTarget = computed(() => {
    switch (props.change?.kind) {
        case 'defined-name': return '该侧没有可定位的工作表或固定区域，请核对差异清单。';
        case 'formatted-table': return '该侧没有对应的表格或列。';
        case 'chart': return '该侧没有对应的图表。';
        case 'pivot-table': return '该侧没有对应的数据透视表。';
        default: return '该侧没有对应的工作表或记录位置。';
    }
});

function targetLabel(target) {
    if (!target.address) return target.sheet;
    return `${target.sheet}!${target.address}${target.wholeRow ? '（记录所在行）' : ''}`;
}

function statusLabel(side) {
    switch (status[side.key]) {
        case 'moved': return side.target.address ? '已选中对应位置' : '已打开对应工作表';
        case 'hidden': return '对应工作表设置为隐藏，可在原文件中查看。';
        case 'unavailable': return '暂时无法自动定位，可按上方表名和地址查找。';
        default: return '正在定位到对应位置…';
    }
}

function stop() {
    operation?.abort();
    operation = null;
    preview.value = null;
    loading.value = false;
}

async function load() {
    stop();
    error.value = '';
    stale.value = false;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const json = { ...workbookComparisonSources(props.comparison), revision: props.revision };
        if (props.records) json.records = props.records;
        if (props.sheetPairs?.length) json.sheetPairs = props.sheetPairs;
        if (props.selectedSheetsOnly) json.selectedSheetsOnly = true;
        const result = await request('documents/compare-workbooks/preview', { method: 'POST', json, signal: current.signal });
        if (current.signal.aborted) return;
        if (!result?.originalConfig?.document || !result?.revisedConfig?.document || !result.documentServerUrl) {
            throw new Error('未取得完整工作簿查看配置。');
        }
        preview.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法查看原始工作簿。');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

function show() {
    browsing.value = false;
    manualOpen.value = false;
    returnToDifference();
    visible.value = true;
    void load();
}

/** 直接从已比较的原表和新版打开，结果中没有差异也可按坐标核对。@author WangYunL */
function showBrowse(preferred) {
    browsing.value = true;
    manualOpen.value = true;
    manualTargets.value = Object.fromEntries(sideKeys.map(key => {
        const sheet = preferred?.[key + 'Name'] || sheetChoices.value[key][0];
        return [key, sheet ? { sheet, address: 'A1' } : null];
    }));
    resetDrafts();
    visible.value = true;
    void load();
}

function resetDrafts() {
    jumpError.value = '';
    for (const side of sides.value) {
        drafts[side.key] = { sheet: side.target?.sheet || sheetChoices.value[side.key][0] || '', address: '' };
    }
}

function returnToDifference() {
    manualTargets.value = null;
    resetDrafts();
}

function step(direction) {
    manualTargets.value = null;
    emit('step', direction);
}

/** 先校验两侧请求，再一次性更新已加载画布的目标；留空的一侧沿用原目标。@author WangYunL */
function jumpCells() {
    const requested = sides.value.filter(side => drafts[side.key].address);
    if (!requested.length) {
        jumpError.value = '请输入至少一侧的单元格地址。';
        return;
    }
    const targets = Object.fromEntries(sides.value.map(side => [side.key, side.target]));
    for (const { key, label } of requested) {
        const { sheet, address } = drafts[key];
        const cell = normalizeWorkbookCellAddress(address);
        if (!cell || !sheetChoices.value[key].includes(sheet)) {
            jumpError.value = label + '请选择工作表并输入有效的单格地址。';
            return;
        }
        targets[key] = { sheet, address: cell };
    }
    manualTargets.value = targets;
    resetDrafts();
}

function recompare() {
    visible.value = false;
    emit('recompare');
}

watch(() => props.revision, () => { if (visible.value) visible.value = false; });
watch(() => props.change, () => { if (visible.value && !browsing.value && !manualTargets.value) resetDrafts(); });
onBeforeUnmount(stop);
defineExpose({ show, showBrowse });
</script>

<style scoped>
/* 原生表格在宽屏并排，较窄窗口改为上下两个独立查看器。@author WangYunL */
.workbook-native { display: grid; gap: 10px; }
.workbook-native p { margin: 0; }
.workbook-native__controls { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.workbook-native__jump { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px; }
.workbook-native__jump fieldset { display: flex; flex-wrap: wrap; gap: 6px 10px; min-width: 0; border: 1px solid var(--office-line); }
.workbook-native__jump label { display: grid; gap: 4px; min-width: 0; }
.workbook-native__jump :is(select, input) { box-sizing: border-box; max-width: 100%; min-width: 0; background: var(--office-surface); color: var(--office-ink); }
.workbook-native__jump input { width: 8em; }
.workbook-native__jump .workbook-native__controls { grid-column: 1 / -1; }
.workbook-native__pair { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 10px; }
.workbook-native__side { display: flex; flex-direction: column; gap: 5px; min-width: 0; border: 1px solid var(--office-line); border-radius: 6px; overflow: hidden; }
.workbook-native__side header { display: flex; align-items: baseline; gap: 5px 8px; flex-wrap: wrap; padding: 6px 8px; overflow-wrap: anywhere; }
.workbook-native__target { color: var(--office-accent); font-variant-numeric: tabular-nums; }
.workbook-native__sheet { height: 52dvh; min-height: 280px; }
.workbook-native__status, .workbook-native__missing { padding: 4px 8px 7px; color: var(--office-muted); }
@media (max-width: 760px) {
    .workbook-native__pair, .workbook-native__jump { grid-template-columns: minmax(0,1fr); }
    .workbook-native__sheet { height: 42dvh; min-height: 240px; }
}
</style>
