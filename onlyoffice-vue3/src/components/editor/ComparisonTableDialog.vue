<template>
    <ElDialog v-model="visible" :title="title" class="document-dialog" width="min(1060px, calc(100% - 28px))"
        append-to-body destroy-on-close @close="closeTransfers">
        <div v-if="item" class="table-preview">
            <div class="table-preview__summary">
                <strong>{{ item.label }}</strong>
                <span v-if="item.before || item.after">{{ item.before || (textMode ? '原稿此处无改动文字' : '原稿无对应表格') }} → {{ item.after || (textMode ? '新版此处无改动文字' : '新版无对应表格') }}</span>
            </div>
            <p v-if="item.label === '表格列数变化'" class="form-help">列号对应各自的 Word 网格。可回到原文核对列的位置。</p>
            <p v-if="item.type === 'table-layout'" class="form-help">在 Word 中可查看实际尺寸、边框和底纹。</p>
            <nav v-if="navigation?.ids.length" class="table-preview__navigation" aria-label="表内文字差异导航">
                <ElButton :disabled="loading || currentIndex < 1" @click="step(-1)">上一处</ElButton>
                <span aria-live="polite">{{ scopeLabel }}文字差异 {{ currentIndex + 1 }} / {{ navigation.ids.length }}</span>
                <ElButton :disabled="loading || currentIndex >= navigation.ids.length - 1" @click="step(1)">下一处</ElButton>
                <label><input v-model="highlightAll" type="checkbox" :disabled="loading || navigation.ids.length < 2" @change="reloadPositions" />高亮本表文字改动</label>
            </nav>
            <p v-if="loading" class="form-help" role="status">正在读取表格网格…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }} <ElButton link @click="load(lastPage)">重试</ElButton></p>
            <p v-if="exportError" class="document-dialog__error" role="alert">{{ exportError }}</p>
            <ComparisonTableSearch v-if="visible && searchSides.length" :key="item.id"
                :snapshot-request="snapshotRequest" :change-id="item.id" :sides="searchSides" :busy="loading"
                @locate="findCell" @clear="searchFocus = null" />
            <label v-if="data?.original || data?.revised" class="table-preview__export-option">
                <input v-model="markCurrent" type="checkbox" :disabled="Boolean(exporting)" />
                {{ textMode && highlightAll ? 'XLSX 标记本表文字改动' : 'XLSX 标记当前差异' }}
            </label>
            <div v-if="data" class="table-preview__pair" :class="{ 'is-layout': item.type === 'table-layout' }">
                <ComparisonTableGrid class="table-preview__original" label="原稿" :name="comparison.originalName" :grid="data.original"
                    :matched="searchFocus?.side === 'original' ? searchFocus : undefined"
                    :text-mode="textMode" :text-context="data.text?.original"
                    :busy="loading" @page="page('original', $event)" />
                <ComparisonTableGrid class="table-preview__revised" label="新版" :name="comparison.revisedName" :grid="data.revised"
                    :matched="searchFocus?.side === 'revised' ? searchFocus : undefined"
                    :text-mode="textMode" :text-context="data.text?.revised"
                    :busy="loading" @page="page('revised', $event)" />
            </div>
        </div>
        <template #footer>
            <ElButton v-if="data?.original" :loading="exporting === 'original'" :disabled="loading || Boolean(exporting)"
                @click="downloadTable('original')">导出原稿表格 CSV</ElButton>
            <ElButton v-if="data?.revised" :loading="exporting === 'revised'" :disabled="loading || Boolean(exporting)"
                @click="downloadTable('revised')">导出新版表格 CSV</ElButton>
            <ElButton v-if="data?.original || data?.revised" :loading="exporting === 'workbook'" :disabled="loading || Boolean(exporting)"
                @click="downloadTable('workbook')">下载对照 XLSX</ElButton>
            <ElButton v-if="item" :disabled="!locateReady || loading" @click="locate">在 Word 中定位</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import ComparisonTableGrid from './ComparisonTableGrid.vue';
import ComparisonTableSearch from './ComparisonTableSearch.vue';

/** 打开某处表格差异才读取此处网格，翻页不改变两份 Word 的当前位置。@author WangYunL */
const props = defineProps({
    snapshotRequest: { type: Object, required: true },
    comparison: { type: Object, required: true },
    changes: { type: Array, required: true },
    locateReady: Boolean
});
const emit = defineEmits(['locate']);
const visible = ref(false);
const item = shallowRef(null);
const textMode = computed(() => item.value?.type === 'text');
const title = computed(() => textMode.value ? '单元格内容对照' : (item.value?.type === 'table-layout' ? '表格版式对照' : '表格结构对照'));
const data = shallowRef(null);
const searchFocus = shallowRef(null);
const searchSides = computed(() => ['original', 'revised'].filter(side => data.value?.[side]));
const navigation = shallowRef(null);
const highlightAll = ref(false);
const markCurrent = ref(true);
const currentIndex = computed(() => navigation.value?.ids.indexOf(item.value?.id) ?? -1);
const scopeLabel = computed(() => ({ both: '本表', original: '原稿本表', revised: '新版本表' })[navigation.value?.scope] || '本表');
const lastPage = shallowRef({});
const loading = ref(false);
const error = ref('');
const exporting = ref('');
const exportError = ref('');
let transfer;
let exportTransfer;
let scopeChangeId;

function stop() {
    transfer?.abort();
    transfer = null;
    loading.value = false;
}

function cancelExport() {
    exportTransfer?.abort();
    exportTransfer = null;
    exporting.value = '';
    exportError.value = '';
}

function closeTransfers() {
    stop();
    cancelExport();
}

async function load(offsets) {
    stop();
    const current = new AbortController();
    transfer = current;
    lastPage.value = offsets;
    loading.value = true;
    error.value = '';
    try {
        const answer = await request('onlyoffice/compare/table', {
            method: 'POST', signal: current.signal, json: { ...props.snapshotRequest, changeId: item.value.id, ...offsets,
                scopeChangeId: textMode.value ? scopeChangeId : undefined, highlightAll: highlightAll.value }
        });
        if (!current.signal.aborted) {
            data.value = answer;
            navigation.value = answer?.navigation || null;
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取对照表格。');
    } finally {
        if (transfer === current) loading.value = false;
    }
}

function currentPositions() {
    const positions = {};
    for (const key of ['original', 'revised']) {
        const grid = data.value?.[key];
        if (!grid) continue;
        positions[key + 'Row'] = grid.firstRow;
        positions[key + 'Column'] = grid.firstColumn;
    }
    return positions;
}

function page(side, offset) {
    const positions = currentPositions();
    if (offset.row) positions[side + 'Row'] = offset.row;
    if (offset.column) positions[side + 'Column'] = offset.column;
    if (offset.focus) {
        delete positions[side + 'Row'];
        delete positions[side + 'Column'];
    }
    void load(positions);
}

/** 保留另一侧窗口，只把命中的表格侧翻到对应单元格。@author WangYunL */
function findCell(hit) {
    searchFocus.value = hit;
    page(hit.side, hit);
}

function reloadPositions() {
    void load(currentPositions());
}

/** 切换后由真实单元格自动定位，两份 Word 在点击定位前保持原位置。@author WangYunL */
function step(direction) {
    if (loading.value) return;
    const id = navigation.value?.ids[currentIndex.value + direction];
    const target = props.changes.find(change => change.id === id);
    if (!target) return;
    cancelExport();
    item.value = target;
    data.value = null;
    searchFocus.value = null;
    void load({});
}

function show(change) {
    cancelExport();
    item.value = change;
    scopeChangeId = change.id;
    navigation.value = null;
    highlightAll.value = false;
    markCurrent.value = true;
    data.value = null;
    searchFocus.value = null;
    visible.value = true;
    void load({});
}

/** CSV 导出单侧网格文字，XLSX 导出两侧合并区域，均与窗口分页无关。@author WangYunL */
async function downloadTable(side) {
    const workbook = side === 'workbook';
    const grid = workbook ? data.value?.revised || data.value?.original : data.value?.[side];
    if (!grid || loading.value || exporting.value) return;
    const current = new AbortController();
    exportTransfer = current;
    exporting.value = side;
    exportError.value = '';
    const label = side === 'original' ? '原稿' : '新版';
    const name = workbook
        ? comparisonExportName(props.comparison.revisedName, '-表格对照.xlsx')
        : comparisonExportName(props.comparison[side + 'Name'], '-表格' + grid.number + '-' + label + '.csv');
    try {
        const payload = await request('onlyoffice/compare/table/' + (workbook ? 'export-xlsx' : 'export-rows'), {
            method: 'POST', signal: current.signal, binary: workbook,
            json: { ...props.snapshotRequest, changeId: item.value.id,
                side: workbook ? undefined : side, markCurrent: workbook ? markCurrent.value : undefined,
                highlightAll: workbook && textMode.value ? highlightAll.value : undefined,
                scopeChangeId: workbook && textMode.value ? scopeChangeId : undefined }
        });
        if (current.signal.aborted) return;
        if (!workbook && !Array.isArray(payload)) throw new Error('未取得完整表格，请重试。');
        const file = workbook ? payload : new Blob([encodeComparisonCsv(payload)], { type: 'text/csv;charset=utf-8' });
        downloadComparisonBlob(file, name);
    } catch (failure) {
        if (!current.signal.aborted) exportError.value = message(failure, '无法导出表格。');
    } finally {
        if (exportTransfer === current) exporting.value = '';
    }
}

function locate() {
    visible.value = false;
    emit('locate', item.value);
}

onBeforeUnmount(closeTransfers);
defineExpose({ show });
</script>

<style scoped>
/* 从原稿到新版保留固定顺序，较窄窗口下两张网格纵向排列。@author WangYunL */
.table-preview { display: grid; gap: 9px; }
.table-preview__export-option { display: flex; align-items: center; gap: 5px; }
.table-preview p { margin: 0; }
.table-preview__summary { display: flex; align-items: baseline; flex-wrap: wrap; justify-content: space-between; gap: 6px 12px; }
.table-preview__summary span { color: var(--office-muted); overflow-wrap: anywhere; }
.table-preview__navigation { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; padding-block: 4px; }
.table-preview__navigation label { display: inline-flex; align-items: center; gap: 5px; }
.table-preview__pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start; gap: 10px; }
.table-preview__original { --table-change-ink: #98374e; }
.table-preview__revised { --table-change-ink: #157044; }
:global(.dark) .table-preview__original { --table-change-ink: #ffadba; }
:global(.dark) .table-preview__revised { --table-change-ink: #92d9af; }
/* 版式窗口两侧使用同一标识色，适用于配对的行和单元格。@author WangYunL */
.table-preview__pair.is-layout :is(.table-preview__original, .table-preview__revised) {
    --table-change-ink: var(--el-color-warning-dark-2);
}
@media (max-width: 690px) { .table-preview__pair { grid-template-columns: minmax(0, 1fr); } }
</style>
