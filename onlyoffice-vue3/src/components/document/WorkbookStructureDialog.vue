<template>
    <ElDialog v-model="visible" title="工作簿结构检查" width="min(680px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <div v-if="file" class="document-dialog__stack structure-dialog">
            <strong>{{ file.name }}</strong>
            <p v-if="loading" role="status" class="form-help">正在读取工作表结构…</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <template v-if="sheet">
                <p class="form-help">共 {{ sheets.length }} 张工作表，其中 {{ hiddenSheets }} 张已隐藏。</p>
                <label class="structure-sheet">工作表
                    <select v-model.number="active" :disabled="exporting" @change="range = ''">
                        <option v-for="(entry, index) in sheets" :key="entry.name" :value="index">
                            {{ entry.name }} · {{ visibility(entry) }}
                        </option>
                    </select>
                </label>
                <dl class="structure-summary">
                    <div><dt>数据范围</dt><dd>{{ sheet.range || '空表' }}</dd></div>
                    <div><dt>有值或公式的单元格</dt><dd>{{ sheet.populated }}</dd></div>
                    <div><dt>公式</dt><dd>{{ sheet.formulas }}</dd></div>
                    <div><dt>合并区域</dt><dd>{{ sheet.mergedRegions }}</dd></div>
                    <div><dt>窗格</dt><dd>{{ sheet.pane }}</dd></div>
                </dl>
                <section v-for="entry in axes" :key="entry.label" class="structure-ranges">
                    <h3>{{ entry.label }} · {{ entry.value.count }}</h3>
                    <p>{{ describe(entry.value) || '无' }}</p>
                </section>
                <label class="structure-sheet">数据导出分隔符（单表及多表）
                    <select v-model="separator" aria-label="数据导出分隔符" :disabled="exporting || stale">
                        <option value="comma">逗号</option>
                        <option value="semicolon">分号</option>
                        <option value="tab">制表符</option>
                        <option value="pipe">竖线</option>
                    </select>
                </label>
                <fieldset class="structure-export" :disabled="exporting || stale">
                    <legend>当前工作表数据导出</legend>
                    <label>单元格范围 <input v-model.trim="range" v-bind:placeholder="sheet.range || 'A1:D50'" maxlength="20"></label>
                    <label><input v-model="includeHidden" type="checkbox"> 包含隐藏行列</label>
                    <p class="form-help">范围留空时使用上方的数据范围。公式使用文件中已保存的计算结果。</p>
                </fieldset>
                <div class="workspace-actions">
                    <ElButton :disabled="exporting || stale || !revision" @click="headerCheck.show(file, sheet, revision)">表头检查</ElButton>
                    <ElButton :disabled="exporting || stale || !revision" @click="duplicateCheck.show(file, sheet, revision)">数据查重</ElButton>
                    <ElButton :disabled="exporting || stale || !revision" @click="requiredCheck.show(file, sheet, revision)">必填列检查</ElButton>
                    <ElButton :disabled="exporting || stale || !revision" @click="columnProfile.show(file, sheet, revision)">列值分布</ElButton>
                    <!-- 文本空格清理绑定当前检查版本，用户逐项核对后下载独立副本。@author WangYunL 2026-12-20 -->
                    <ElButton :disabled="exporting || stale || !revision || !sheet.worksheet"
                        @click="trimSpaces.show(file, sheets, active, revision)">清理空格</ElButton>
                    <ElButton :disabled="exporting || stale || !revision || !hasOrdinarySheets"
                        @click="tabColors.show(file, sheets, revision)">标签颜色</ElButton>
                    <ElButton :disabled="exporting || stale || !revision || !sheet.worksheet"
                        @click="clearInput.show(file, sheets, active, revision)">清空录入区</ElButton>
                </div>
                <WorkbookSheetsExport :file="file" :sheets="sheets" :revision="revision || ''" :disabled="exporting || stale" :separator="separator"
                    @stale="markStale" />
                <!-- 可见性副本沿用当前结构快照。@author WangYunL -->
                <WorkbookVisibilityCopy :key="revision" :file="file" :sheets="sheets" :revision="revision || ''"
                    :disabled="exporting || stale" @stale="markStale" />
                <!-- 冻结设置复用结构检查的完整工作表清单和保存版本。@author WangYunL -->
                <WorkbookFreezeCopy :key="'freeze-' + revision" :file="file" :sheets="sheets" :revision="revision || ''"
                    :disabled="exporting || stale" @stale="markStale" />
            </template>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="error" :loading="loading" @click="load">重新读取</ElButton>
                <ElButton v-if="sheet" @click="openWorkbook">查看工作簿</ElButton>
                <ElButton v-if="sheet" @click="download">导出工作表清单 CSV</ElButton>
                <ElButton v-if="sheet" type="primary" :loading="exporting" :disabled="stale || (!range && !sheet.range)" @click="downloadData">导出本表数据 CSV</ElButton>
            </div>
        </div>
        <WorkbookHeaderCheckDialog ref="headerCheck" @stale="markStale" />
        <WorkbookDuplicateRowsDialog ref="duplicateCheck" @stale="markStale" />
        <WorkbookRequiredColumnsDialog ref="requiredCheck" @stale="markStale" />
        <WorkbookColumnProfileDialog ref="columnProfile" @stale="markStale" />
        <WorkbookTabColorDialog ref="tabColors" @stale="markStale" />
        <WorkbookClearInputDialog ref="clearInput" @stale="markStale" />
        <WorkbookTrimSpacesDialog ref="trimSpaces" @stale="markStale" />
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import WorkbookSheetsExport from './WorkbookSheetsExport.vue';
import WorkbookVisibilityCopy from './WorkbookVisibilityCopy.vue';
import WorkbookFreezeCopy from './WorkbookFreezeCopy.vue';
import WorkbookHeaderCheckDialog from './WorkbookHeaderCheckDialog.vue';
import WorkbookDuplicateRowsDialog from './WorkbookDuplicateRowsDialog.vue';
import WorkbookRequiredColumnsDialog from './WorkbookRequiredColumnsDialog.vue';
import WorkbookColumnProfileDialog from './WorkbookColumnProfileDialog.vue';
import WorkbookTabColorDialog from './WorkbookTabColorDialog.vue';
import WorkbookClearInputDialog from './WorkbookClearInputDialog.vue';
import WorkbookTrimSpacesDialog from './WorkbookTrimSpacesDialog.vue';

/** 文件库展示和 CSV 使用同一份已保存工作簿的检查结果。@author WangYunL */
const emit = defineEmits(['open']);
const visible = ref(false);
const loading = ref(false);
const error = ref('');
const file = shallowRef(null);
const sheets = shallowRef([]);
const active = ref(0);
const revision = ref('');
const range = ref('');
const includeHidden = ref(false);
const separator = ref('comma');
const exporting = ref(false);
const stale = ref(false);
const headerCheck = ref(null);
const duplicateCheck = ref(null);
const requiredCheck = ref(null);
const columnProfile = ref(null);
const tabColors = ref(null);
const clearInput = ref(null);
const trimSpaces = ref(null);
const hasOrdinarySheets = computed(() => sheets.value.some(item => item.worksheet));
const sheet = computed(() => sheets.value[active.value]);
const hiddenSheets = computed(() => sheets.value.filter(entry => entry.visibility !== 'VISIBLE').length);
const axes = computed(() => sheet.value ? [
    { label: '隐藏行', value: sheet.value.hiddenRows }, { label: '隐藏列', value: sheet.value.hiddenColumns }
] : []);
let operation;

function cancel() {
    operation?.abort();
    loading.value = false;
    exporting.value = false;
}

function markStale() {
    stale.value = true;
    error.value = '工作簿已变更，请重新读取后导出';
}

/**
 * 打开结构检查，直达清理时先读取当前文件的版本和表单清单。
 * @param {object} source 文件库工作簿。
 * @param {boolean} trim 是否在结构读取成功后进入空格清理。
 * @returns {void} 打开检查面板。
 * @author WangYunL 2026-12-20
 */
function show(source, trim = false) {
    file.value = source;
    separator.value = 'comma';
    visible.value = true;
    void load(trim);
}

/**
 * 获取最新结构后定位第一张普通工作表，取消或切换文件后不再打开子面板。
 * @param {boolean|Event} trim 仅显式传 true 时打开清理面板。
 * @returns {Promise<void>} 完成结构读取和可选的工具跳转。
 * @author WangYunL 2026-12-20
 */
async function load(trim = false) {
    cancel();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    error.value = '';
    sheets.value = [];
    active.value = 0;
    revision.value = '';
    range.value = '';
    includeHidden.value = false;
    stale.value = false;
    try {
        const response = await request('documents/' + encode(file.value.id) + '/workbook-structure', { signal: current.signal, includeHeaders: true });
        current.signal.throwIfAborted();
        sheets.value = response.result;
        revision.value = response.headers.get('X-Office-Workbook-Revision');
        if (trim === true && revision.value) {
            const index = sheets.value.findIndex(item => item.worksheet);
            if (index < 0) {
                error.value = '此工作簿没有可用于清理空格的普通工作表。';
                return;
            }
            active.value = index;
            await nextTick();
            if (visible.value && !current.signal.aborted) trimSpaces.value?.show(file.value, sheets.value, index, revision.value);
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法检查工作簿结构');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function downloadData() {
    if (exporting.value || stale.value || !sheet.value || !revision.value) return;
    const current = new AbortController();
    operation = current;
    exporting.value = true;
    error.value = '';
    const name = sheet.value.name;
    // 单表和多表共用同一个分隔符设置，结构清单继续使用固定逗号。@author WangYunL
    const query = new URLSearchParams({ sheet: active.value, revision: revision.value, range: range.value,
        includeHidden: includeHidden.value, separator: separator.value });
    try {
        const blob = await request('documents/' + encode(file.value.id) + '/workbook-structure/csv?' + query,
            { binary: true, signal: current.signal });
        current.signal.throwIfAborted();
        downloadComparisonBlob(blob, comparisonExportName(name, '.csv'));
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法导出工作表数据');
        }
    } finally {
        if (!current.signal.aborted) exporting.value = false;
    }
}

function visibility(entry) {
    return { VISIBLE: '可见', HIDDEN: '隐藏', VERY_HIDDEN: '深度隐藏' }[entry.visibility] || entry.visibility;
}

function describe(axis) {
    const ranges = axis.ranges.join('、');
    return axis.omittedRanges ? ranges + '（另有 ' + axis.omittedRanges + ' 个区段）' : ranges;
}

function openWorkbook() {
    visible.value = false;
    emit('open', file.value);
}

function download() {
    const columns = ['工作表', '可见性', '数据范围', '有值或公式', '公式', '合并区域', '窗格', '隐藏行数', '隐藏行范围', '隐藏列数', '隐藏列范围'];
    const rows = sheets.value.map(entry => [
        entry.name, visibility(entry), entry.range, entry.populated, entry.formulas, entry.mergedRegions, entry.pane,
        entry.hiddenRows.count, describe(entry.hiddenRows), entry.hiddenColumns.count, describe(entry.hiddenColumns)
    ]);
    const csv = new Blob([encodeComparisonCsv([columns, ...rows])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(file.value.name, '-工作表结构.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.structure-dialog { overflow-wrap: anywhere; }
.structure-sheet { display: grid; gap: 4px; }
.structure-sheet select { min-width: 0; padding: 6px; background: var(--office-surface); color: inherit; border: 1px solid var(--office-line); border-radius: 6px; }
.structure-summary { display: grid; grid-template-columns: repeat(auto-fit, minmax(135px, 1fr)); gap: 8px; margin: 0; }
.structure-summary div, .structure-ranges { padding: 8px; border: 1px solid var(--office-line); border-radius: 8px; }
.structure-summary dt { color: var(--office-muted); }
.structure-summary dd { margin: 4px 0 0; }
.structure-ranges h3 { margin: 0; font-size: 14px; }
.structure-ranges p { margin: 4px 0 0; max-height: 90px; overflow: auto; }
.structure-export { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; min-width: 0; margin: 0; border: 1px solid var(--office-line); border-radius: 8px; }
.structure-export label { display: flex; align-items: center; flex-wrap: wrap; gap: 5px; min-width: 0; }
.structure-export input[type="text"], .structure-export input:not([type]) { max-width: 115px; }
.structure-export p { margin: 0; width: 100%; }
</style>
