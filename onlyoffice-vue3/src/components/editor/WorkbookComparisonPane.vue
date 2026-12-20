<template>
    <section class="workbook-compare" aria-labelledby="workbook-compare-title">
        <header class="workbook-compare__bar">
            <ElButton @click="emit('closed', {})">{{ comparison.fromHistory ? '返回版本记录' : '返回列表' }}</ElButton>
            <h1 id="workbook-compare-title">Excel 工作簿对照</h1>
            <span v-if="result" class="workbook-compare__count" role="status">
                {{ result.recordSummary ? result.changes.length + ' 处记录差异' : sheetCount + ' 张工作表 · ' + result.changes.length + ' 处差异' }}
            </span>
            <ElButton :disabled="loading || exporting || (sameWorkbook && !lastSheetPairs.length)"
                title="按相反方向重新比较，清除原方向的筛选和勾选"
                @click="swapDirection">{{ sameWorkbook ? '交换左右工作表' : '交换原表与新版' }}</ElButton>
            <ElButton v-if="!sameWorkbook" :disabled="loading || exporting" @click="recordSettings.show(lastOptions)">{{ recordSummary ? '调整编号匹配' : '按编号匹配' }}</ElButton>
            <ElButton :disabled="loading || exporting"
                @click="sheetSettings.show(lastSheetPairs, selectedSheetsOnly)">{{ lastSheetPairs.length ? '工作表配对（' + lastSheetPairs.length + '）' : '工作表配对' }}</ElButton>
            <ElButton v-if="lastOptions" :disabled="loading || exporting" @click="load()">按地址比较</ElButton>
            <ElButton v-if="result?.revision" @click="printPreview.show()">打印页预览</ElButton>
            <ElButton v-if="result?.revision && sheetCount" :disabled="exportStale" @click="nativeDialog.showBrowse(browsePair)">查看原始工作簿</ElButton>
            <ElButton v-if="result?.changes.length" @click="overviewOpen = true">差异分布</ElButton>
            <ElButton v-if="result" class="workbook-compare__export" plain :disabled="!filtered.length" @click="exportRows()">
                导出筛选结果 CSV
            </ElButton>
            <ElButton v-if="result" :loading="exportScope === 'xlsx-filtered'"
                :disabled="!result.revision || !filtered.length || exportStale || exporting"
                @click="downloadDifferenceFile('filtered', 'xlsx')">导出筛选结果 XLSX</ElButton>
            <ElButton v-if="result" :disabled="!filtered.length" @click="exportHtml()">导出 HTML 报告</ElButton>
            <ElButton v-if="result" :disabled="!filtered.length" @click="exportHtml('filtered', true)">预览 HTML 报告</ElButton>
            <ElButton v-if="result" :disabled="!filtered.length" @click="copyRows(filtered, '当前筛选结果')">复制筛选结果</ElButton>
            <ElButton v-if="result" type="primary" :loading="exportScope === 'all'"
                :disabled="!result.revision || !result.changes.length || exportStale || exporting"
                @click="downloadDifferenceFile('all')">下载左右标记表</ElButton>
            <ElButton v-if="result && (filtered.length < result.changes.length || exportScope === 'filtered')"
                :loading="exportScope === 'filtered'" :disabled="!result.revision || !filtered.length || exportStale || exporting"
                @click="downloadDifferenceFile('filtered')">
                {{ exportScope === 'filtered' ? '正在生成筛选标记表…' : '下载筛选标记表（' + filtered.length + '）' }}
            </ElButton>
        </header>

        <div v-if="exportError" class="workbook-compare__export-error" role="alert">
            <span>{{ exportError }}</span>
            <ElButton v-if="exportStale" link type="primary" @click="recompare">重新比较</ElButton>
        </div>
        <p v-if="linkedNotice" class="workbook-compare__records" role="status">{{ linkedNotice }}</p>
        <p v-if="result && selectedSheetsOnly" class="workbook-compare__records">仅比较指定的 {{ lastSheetPairs.length }} 组工作表</p>

        <p v-if="loading" class="workbook-compare__message" role="status">正在读取两份已保存的工作簿…</p>
        <div v-else-if="error" class="workbook-compare__message" role="alert">
            <p>{{ error }}</p>
            <ElButton @click="recompare">重新比较</ElButton>
        </div>
        <p v-else-if="sameWorkbook && !result" class="workbook-compare__message" role="status">请选择同一工作簿中要比较的两张表。</p>

        <template v-else-if="result">
            <p v-if="recordSummary" class="workbook-compare__records" role="status">
                按 {{ recordSummary.fields.join('、') }} 匹配 {{ recordSummary.matched }} 条 ·
                {{ recordSummary.changed }} 条有修改 · 新增 {{ recordSummary.added }} 条 · 删除 {{ recordSummary.removed }} 条
                <span v-if="recordSummary.ignoreKeyCase"> · 编号忽略英文字母大小写</span>
                <span v-if="recordSummary.matchNumericText"> · 文本与数值编号按值匹配</span>
                <span v-if="recordSummary.compareFields?.length" :title="recordSummary.compareFields.join('、')">
                    · 仅比较 {{ recordSummary.compareFields.length }} 个指定字段
                </span>
            </p>
            <div class="workbook-compare__controls">
                <label for="workbook-sheet-filter">工作表
                    <select id="workbook-sheet-filter" v-model="sheetId" aria-label="工作表">
                        <option value="">全部工作表</option>
                        <option v-for="sheet in result.sheets" :key="sheet.id" :value="sheet.id">
                            {{ sheetName(sheet) }}（{{ sheet.count }}）
                        </option>
                    </select>
                </label>
                <label for="workbook-kind-filter">差异类型
                    <select id="workbook-kind-filter" v-model="kind" aria-label="差异类型">
                        <option value="">全部类型</option>
                        <option v-for="(label, key) in availableLabels" :key="key" :value="key">{{ label }}（{{ typeCounts[key] || 0 }}）</option>
                    </select>
                </label>
                <label class="workbook-compare__search">查找差异
                    <ElInput v-model="query" clearable maxlength="200" placeholder="工作表、地址、内容或公式" />
                </label>
                <label for="workbook-search-scope">查找范围
                    <select id="workbook-search-scope" v-model="searchScope" aria-label="查找范围">
                        <option v-for="(name, scope) in workbookSearchScopes" :key="scope" :value="scope"
                            :disabled="scope === 'record' && !recordSummary">{{ name }}</option>
                    </select>
                </label>
                <ElButton v-if="groupFilter" @click="groupFilter = null" :title="'移除分组筛选：' + groupFilter.label">
                    清除分组 · {{ groupFilter.label }}
                </ElButton>
                <ElButton :aria-expanded="pickMode" :aria-controls="pickMode ? pickToolbarId : undefined" @click="togglePickMode">
                    {{ pickMode ? '收起勾选' : '勾选差异' }}{{ checked.size ? '（' + checked.size + '）' : '' }}
                </ElButton>
                <ElButton :aria-expanded="areaOpen" aria-controls="workbook-area-filter" @click="toggleArea">
                    {{ areaFilter ? '区域 ' + areaFilter.label + ' · ' + areaSideLabels[areaFilter.side] : '区域筛选' }}
                </ElButton>
                <ElButton :aria-expanded="numericOpen" aria-controls="workbook-numeric-filter" @click="toggleNumeric">
                    {{ numericFilterLabel || '数值差额' }}
                </ElButton>
                <label for="workbook-difference-order">排序
                    <select id="workbook-difference-order" v-model="differenceOrder" aria-label="排序">
                        <option v-for="(label, value) in orderLabels" :key="value" :value="value">{{ label }}</option>
                    </select>
                </label>
                <ElDropdown trigger="click" @command="filterPresetAction">
                    <ElButton>筛选预设</ElButton>
                    <template #dropdown>
                        <ElDropdownMenu>
                            <!-- 用离线图标区分筛选管理和文件导入导出。@author WangYunL -->
                            <ElDropdownItem command="personal"><WorkspaceIcon name="filter" />管理个人筛选预设</ElDropdownItem>
                            <ElDropdownItem command="export"><WorkspaceIcon name="download" />下载筛选预设</ElDropdownItem>
                            <ElDropdownItem command="import"><WorkspaceIcon name="upload" />应用筛选预设文件</ElDropdownItem>
                        </ElDropdownMenu>
                    </template>
                </ElDropdown>
                <input ref="filterPresetFile" type="file" accept=".json,application/json" hidden @change="importFilterPreset" />
                <div v-if="displayedRows.length" class="workbook-compare__position" aria-label="差异定位">
                    <ElButton :disabled="selectedIndex === 0" @click="select(selectedIndex - 1)">上一处</ElButton>
                    <span aria-live="polite">第 {{ selectedIndex + 1 }} / {{ displayedRows.length }} 处</span>
                    <ElButton :disabled="selectedIndex >= displayedRows.length - 1" @click="select(selectedIndex + 1)">下一处</ElButton>
                    <ElButton :disabled="!canOpenNative"
                        :title="canLocate ? undefined : selectedRow?.kind === 'workbook-calculation'
                            ? '工作簿计算设置没有对应单元格。' : '该项没有可定位的工作表或固定区域。'"
                        @click="nativeDialog.show()">在工作簿中定位</ElButton>
                    <ElButton title="↑ / ↓ 浏览，Page Up / Down 翻页，Home / End 到首末，Enter 在原表定位，勾选模式下空格选中"
                        @click="focusGrid">聚焦差异明细</ElButton>
                    <ElButton @click="copyRows([selectedRow], '当前差异')">复制当前差异</ElButton>
                    <ElButton :disabled="!result.revision || exportStale" @click="showDifferenceLink">差异链接</ElButton>
                </div>
                <form v-show="areaOpen" id="workbook-area-filter" class="workbook-compare__area" aria-label="按单元格区域筛选"
                    @submit.prevent="applyArea">
                    <label for="workbook-area-address">单元格区域
                        <ElInput id="workbook-area-address" ref="areaField" v-model.trim="areaInput"
                            maxlength="40" placeholder="如 D5:H40、B:B、5:20" :aria-invalid="Boolean(areaError)"
                            @input="areaError = ''" />
                    </label>
                    <label for="workbook-area-side">匹配坐标
                        <select id="workbook-area-side" v-model="areaSide">
                            <option v-for="(label, side) in areaSideLabels" :key="side" :value="side">{{ label }}</option>
                        </select>
                    </label>
                    <ElButton native-type="submit" type="primary">应用区域</ElButton>
                    <ElButton :disabled="!areaFilter && !areaInput" @click="clearArea">清除区域</ElButton>
                    <span v-if="areaError" role="alert">{{ areaError }}</span>
                </form>
                <form v-show="numericOpen" id="workbook-numeric-filter" class="workbook-compare__area" aria-label="按数值差额筛选"
                    @submit.prevent="applyNumeric">
                    <label for="workbook-numeric-unit">计算方式
                        <select id="workbook-numeric-unit" v-model="numericUnit" aria-label="计算方式" @change="numericError = ''">
                            <option value="value">数值差额</option>
                            <option value="percent">百分比变化</option>
                        </select>
                    </label>
                    <label for="workbook-numeric-threshold">{{ numericUnit === 'percent' ? '最小变动率（%）' : '最小差额' }}
                        <ElInput id="workbook-numeric-threshold" ref="numericField" v-model.trim="numericInput"
                            maxlength="40" inputmode="decimal" :aria-invalid="Boolean(numericError)" @input="numericError = ''" />
                    </label>
                    <label for="workbook-numeric-direction">变化方向
                        <select id="workbook-numeric-direction" v-model="numericDirection">
                            <option v-for="(label, direction) in numericDirectionLabels" :key="direction" :value="direction">{{ label }}</option>
                        </select>
                    </label>
                    <ElButton native-type="submit" type="primary">应用差额</ElButton>
                    <ElButton :disabled="!numericFilter && numericInput === '0' && numericDirection === 'either' && numericUnit === 'value'"
                        @click="clearNumeric">清除差额</ElButton>
                    <span v-if="numericError" role="alert">{{ numericError }}</span>
                    <span v-else class="workbook-compare__numeric-help">{{ numericUnit === 'percent'
                        ? '按原值绝对值计算变动率，原值为 0 的条目不计入。'
                        : '按保存的原始数值计算，包含等于门槛的变化。' }}</span>
                </form>
            </div>
            <p v-if="filterPresetError" class="workbook-compare__export-error" role="alert">{{ filterPresetError }}</p>
            <p v-else-if="filterPresetNotice" class="workbook-compare__records" role="status">{{ filterPresetNotice }}</p>

            <div v-if="pickMode" :id="pickToolbarId" class="workbook-compare__pick" role="group" aria-label="勾选差异与导出">
                <span role="status">已勾选 {{ checked.size }} 处<span v-if="checkedOutside">，含筛选外 {{ checkedOutside }} 处</span></span>
                <ElButton :disabled="!checked.size && !checkedReview" :aria-pressed="checkedReview" @click="switchCheckedReview(!checkedReview)">
                    {{ checkedReview ? '返回筛选结果' : '查看已勾选' }}
                </ElButton>
                <ElButton v-if="!checkedReview" :disabled="!filtered.length || checkedVisible === filtered.length"
                    @click="setChecked(filtered, true)">勾选全部匹配</ElButton>
                <ElButton :disabled="!checked.size" @click="checked.clear()">清空勾选</ElButton>
                <ElButton :disabled="!checked.size" @click="exportRows('checked')">导出勾选 CSV</ElButton>
                <ElButton :loading="exportScope === 'xlsx-checked'"
                    :disabled="!result.revision || !checked.size || exporting || exportStale"
                    @click="downloadDifferenceFile('checked', 'xlsx')">导出勾选 XLSX</ElButton>
                <ElButton :disabled="!checked.size" @click="exportHtml('checked')">导出勾选 HTML 报告</ElButton>
                <ElButton :disabled="!checked.size" @click="exportHtml('checked', true)">预览勾选报告</ElButton>
                <ElButton :loading="exportScope === 'checked'" :disabled="!result.revision || !checked.size || exporting || exportStale"
                    @click="downloadDifferenceFile('checked')">下载勾选标记表</ElButton>
            </div>
            <div ref="grid" class="workbook-compare__grid" tabindex="0" role="region" aria-label="工作簿差异明细"
                aria-keyshortcuts="ArrowUp ArrowDown PageUp PageDown Home End Enter Space" @keydown.self="onGridKey">
                <table>
                    <colgroup><col v-if="pickMode" class="workbook-compare__pick-column" /><col class="workbook-compare__location" /><col /><col /></colgroup>
                    <thead>
                        <tr>
                            <th v-if="pickMode" scope="col" class="workbook-compare__pick-cell">
                                <input type="checkbox" aria-label="勾选本页差异" :disabled="!visibleRows.length"
                                    :checked="pageChecked" :indeterminate.prop="pageMixed" @change="setChecked(visibleRows, $event.target.checked)" />
                            </th>
                            <th scope="col">位置与类型</th>
                            <th scope="col"><span class="workbook-compare__before">原表</span> {{ comparison.originalRevisionId && comparison.originalName || result.originalName }}</th>
                            <th scope="col"><span class="workbook-compare__after">新版</span> {{ comparison.revisedRevisionId && comparison.revisedName || result.revisedName }}</th>
                        </tr>
                    </thead>
                    <tbody v-if="visibleRows.length">
                        <tr v-for="(row, index) in visibleRows" :key="start + index" :data-current="start + index === selectedIndex">
                            <td v-if="pickMode" class="workbook-compare__pick-cell">
                                <input type="checkbox" :aria-label="'勾选差异 #' + (changeIndexes.get(row) + 1)" :checked="checked.has(row)"
                                    @change="setChecked([row], $event.target.checked)" />
                            </td>
                            <th scope="row">
                                <button type="button" :aria-current="start + index === selectedIndex ? 'true' : undefined"
                                    @click="select(start + index)">
                                    <strong v-if="row.record?.field || row.address"><ComparisonKeywordMark
                                        :text="row.record?.field || row.address" :query="row.record?.field ? markQueries.all : markQueries.location" /></strong>
                                    <strong v-else>{{ row.range ? '适用范围' : row.record?.key ? '整条记录' :
                                        result.sheets[row.sheetId]?.workbookScope ? '工作簿' : '工作表' }}</strong>
                                    <span><ComparisonKeywordMark :text="row.record?.key || sheetName(result.sheets[row.sheetId])"
                                        :query="row.record?.key ? markQueries.record : markQueries.location" /></span>
                                    <small><ComparisonKeywordMark :text="differenceLabel(row)" :query="markQueries.all" /></small>
                                    <small v-if="row.record?.key && showsSheetHit(row)"><ComparisonKeywordMark
                                        :text="sheetName(result.sheets[row.sheetId])" :query="markQueries.location" /></small>
                                    <small v-if="displayDeltas && numericDeltas.get(row)" class="workbook-compare__delta">
                                        差额 {{ formatWorkbookDelta(numericDeltas.get(row)) }}
                                    </small>
                                    <small v-if="displayPercent" class="workbook-compare__delta">
                                        变动率 {{ formatWorkbookPercent(numericDeltas.get(row)) }}
                                    </small>
                                </button>
                            </th>
                            <td v-for="(side, column) in [row.before, row.after]" :key="column"
                                :class="side && (column === 0 ? 'workbook-compare__before' : 'workbook-compare__after')">
                                <small v-if="sideAddress(row, column)" class="workbook-compare__actual-address"><ComparisonKeywordMark
                                    :text="sideAddress(row, column)" :query="markQueries.location" /></small>
                                <span v-if="!side" class="workbook-compare__empty">—</span>
                                <template v-else>
                                    <code v-if="side.formula"><ComparisonKeywordMark :text="side.formula" :query="markQueries.formula" /></code>
                                    <span class="workbook-compare__value"><ComparisonKeywordMark
                                        :text="valueText(side)" :query="(side.display ?? side.value) ? markQueries.content : ''" /></span>
                                    <small v-if="side.display !== null && side.display !== side.value">
                                        存储值 <ComparisonKeywordMark :text="side.value" :query="markQueries.content" />
                                    </small>
                                    <small v-if="side.numberFormat && (row.kind === 'format' || row.kind === 'date-system'
                                        || searchMatches(side.numberFormat, markQueries.all))">
                                        格式 <ComparisonKeywordMark :text="side.numberFormat" :query="markQueries.all" />
                                    </small>
                                    <small v-else-if="side.type !== 'structure' && row.before?.type !== row.after?.type">
                                        {{ typeLabels[side.type] }}
                                    </small>
                                </template>
                            </td>
                        </tr>
                    </tbody>
                    <tbody v-else>
                        <tr><td :colspan="pickMode ? 4 : 3" class="workbook-compare__message">
                            {{ emptyMessage }}
                        </td></tr>
                    </tbody>
                </table>
            </div>
            <footer class="workbook-compare__footer">
                <p>{{ recordSummary ? '按编号匹配记录，按同名表头比较字段。左右保留各自位置。' : '按同名工作表和单元格地址对照。公式结果使用文件中保存的值。' }}</p>
                <ElPagination v-if="displayedRows.length > pageSize" :current-page="page" :page-size="pageSize" :total="displayedRows.length"
                    :pager-count="5" layout="prev, pager, next" @current-change="select(($event - 1) * pageSize)" />
            </footer>
        </template>
        <WorkbookRecordSettings :key="'records-' + reversed" ref="recordSettings" :comparison="comparison" @compare="load" />
        <WorkbookSheetPairSettings :key="'sheets-' + reversed" ref="sheetSettings" :comparison="comparison" :same-workbook="sameWorkbook" :original="result?.originalSheets"
            :revised="result?.revisedSheets" @compare="applySheetPairs" />
        <ComparisonSummaryCopyDialog ref="copyDialog" />
        <WorkbookPersonalFilterPresets ref="personalFilterPresets" :disabled="!result"
            :snapshot="filterPresetSnapshot" :apply-preset="applyPersonalFilterPreset" />
        <ComparisonReportPreview ref="reportPreview" title="Excel 差异报告预览" target-label="差异明细"
            locate-label="回到差异明细" :locate-ready="Boolean(result)" @locate="locateReportRow" />
        <ComparisonAddressDialog ref="linkDialog" title="Excel 差异直达链接" address-label="Excel 差异直达地址" copied="差异链接已复制。"
            description="有两份工作簿读取权限的用户可重建该次比较。保存版本变化后，链接会显示最新比较并提示原差异无法定位。" />
        <WorkbookDifferenceOverview v-model="overviewOpen" :rows="scopedRows" :labels="availableLabels"
            :sheet-label="overviewSheetName" :secondary-kind="additionalKind" :group-for="overviewGroup"
            :record-mode="Boolean(recordSummary)" @pick="applyOverview" @closed="focusOverviewResult" />
        <WorkbookNativeComparisonDialog ref="nativeDialog" :comparison="comparison" :revision="result?.revision" :records="lastOptions" :sheet-pairs="lastSheetPairs"
            :selected-sheets-only="selectedSheetsOnly"
            :change="selectedRow" :pair="selectedPair" :sheets="result?.sheets" :index="selectedIndex" :count="displayedRows.length"
            @step="select(selectedIndex + $event)" @recompare="recompare" />
        <WorkbookPrintPreviewDialog ref="printPreview" :comparison="comparison" :revision="result?.revision" :records="lastOptions" :sheet-pairs="lastSheetPairs"
            :selected-sheets-only="selectedSheetsOnly"
            :sheets="result?.sheets" :preferred="printPreference" @recompare="recompare" />
    </section>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, shallowRef, useId, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu, ElInput, ElPagination } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv, encodeComparisonTsv } from '@/utils/comparisonExportFiles.js';
import ComparisonSummaryCopyDialog from './ComparisonSummaryCopyDialog.vue';
import ComparisonKeywordMark from './ComparisonKeywordMark.vue';
import ComparisonReportPreview from './ComparisonReportPreview.vue';
import ComparisonAddressDialog from './ComparisonAddressDialog.vue';
import WorkbookRecordSettings from './WorkbookRecordSettings.vue';
import WorkbookSheetPairSettings from './WorkbookSheetPairSettings.vue';
import WorkbookNativeComparisonDialog from './WorkbookNativeComparisonDialog.vue';
import WorkbookPrintPreviewDialog from './WorkbookPrintPreviewDialog.vue';
import WorkbookDifferenceOverview from './WorkbookDifferenceOverview.vue';
import WorkbookPersonalFilterPresets from './WorkbookPersonalFilterPresets.vue';
import { usesOwnSheets } from '@/utils/workbookCellNavigation.js';
import { workbookComparisonAddress } from '@/utils/workbookComparisonLink.js';
import { downloadWorkbookComparisonReport, prepareWorkbookComparisonReport } from '@/utils/workbookComparisonReport.js';
import { workbookDifferenceGroup } from '@/utils/workbookComparisonGroups.js';
import { overlapsWorkbookChange, parseWorkbookArea } from '@/utils/workbookComparisonArea.js';
import { isSameWorkbookVersion, workbookComparisonSources } from '@/utils/workbookComparisonSources.js';
import { matchesWorkbookFilterSheet, normalizeWorkbookFilterPreset, parseWorkbookFilterPreset, workbookFilterPresetMaxBytes,
    workbookFilterSheet, workbookSearchScopes } from '@/utils/workbookFilterPreset.js';
import { compareWorkbookDeltas, formatWorkbookDelta, formatWorkbookPercent, matchesWorkbookDelta, readWorkbookThreshold,
    workbookNumericDelta } from '@/utils/workbookNumericChange.js';

/** 对照页共用一份筛选结果作为定位、分页和 CSV 的来源。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true } });
const sameWorkbook = computed(() => isSameWorkbookVersion(props.comparison));
/** 同一个方向供比较、原位查看、直达链接和附件请求共同使用。@author WangYunL */
const reversed = ref(false);
const comparison = computed(() => {
    const source = props.comparison;
    if (!reversed.value) return source;
    return {
        ...source,
        originalFileId: source.revisedFileId, revisedFileId: source.originalFileId,
        originalRevisionId: source.revisedRevisionId, revisedRevisionId: source.originalRevisionId,
        originalName: source.revisedName, revisedName: source.originalName
    };
});
const emit = defineEmits(['closed']);
const router = useRouter();
const labels = { added: '新增单元格', removed: '删除单元格', value: '值或数据类型', formula: '公式', cached: '公式保存结果',
    format: '数字格式', 'date-system': '日期基准影响', appearance: '单元格格式', comment: '批注与备注', hyperlink: '超链接', protection: '保护设置',
    // 外部工作簿依赖与超链接是两种独立的文件设置。@author WangYunL
    'external-workbook': '外部工作簿链接', structure: '工作表结构' };
/** 布局和工作表规则在地址模式按实际范围核对，分别提供筛选项。@author WangYunL */
const addressLabels = { ...labels, layout: '工作表布局', validation: '数据验证规则', 'conditional-formatting': '条件格式规则',
    'defined-name': '名称定义', 'formatted-table': '格式化表格', 'chart': '图表', 'pivot-table': '数据透视表',
    'print-settings': '打印设置', 'sheet-filter': '工作表筛选与排序', 'workbook-calculation': '工作簿计算设置' };
const printNameLabels = new Map([['_xlnm.print_area', '打印区域'], ['_xlnm.print_titles', '打印标题']]);
/** 识别保存的顶层链接公式，同一条差异仍可通过公式或单元格类型查找。@author WangYunL */
const hyperlinkFormula = /^=\s*(?:_xlfn\.)?HYPERLINK\s*\(/i;
const recordLabels = { ...labels, structure: '字段结构', 'record-added': '新增记录', 'record-removed': '删除记录' };
const typeLabels = { text: '文本', number: '数值', boolean: '布尔值', error: '错误值', uncached: '未保存结果', structure: '结构', appearance: '外观' };
const loading = ref(true);
const error = ref('');
const exportScope = ref('');
const exporting = computed(() => Boolean(exportScope.value));
const exportError = ref('');
const exportStale = ref(false);
const result = shallowRef(null);
const filterPresetFile = ref(null);
const personalFilterPresets = ref(null);
const filterPresetError = ref('');
const filterPresetNotice = ref('');
let filterPresetGeneration = 0;
const pickMode = ref(false);
const checkedReview = ref(false);
const pickToolbarId = useId();
const checked = reactive(new Set());
const changeIndexes = computed(() => new Map((result.value?.changes || []).map((row, index) => [row, index])));
const checkedRows = computed(() => (result.value?.changes || []).filter(row => checked.has(row)));
const sheetId = ref('');
const kind = ref('');
const query = ref('');
const searchScope = ref('all');
/** 高亮只使用当前可查找字段，浏览全部勾选项时隐藏搜索标记。@author WangYunL */
const markQueries = computed(() => {
    const term = checkedReview.value ? '' : query.value.trim();
    const scope = searchScope.value;
    return Object.fromEntries(Object.keys(workbookSearchScopes).map(key => [key, scope === 'all' || scope === key ? term : '']));
});
const areaOpen = ref(false);
const areaField = ref(null);
const areaInput = ref('');
const areaSide = ref('either');
const areaSideLabels = { either: '任一侧', original: '原表', revised: '新版' };
const areaFilter = shallowRef(null);
const groupFilter = shallowRef(null);
const areaError = ref('');
const numericOpen = ref(false);
const numericField = ref(null);
const numericInput = ref('0');
const numericUnit = ref('value');
const numericDirection = ref('either');
const numericDirectionLabels = { either: '绝对差额', increase: '增加', decrease: '减少' };
const numericFilter = shallowRef(null);
const displayPercent = computed(() => numericFilter.value?.unit === 'percent');
const numericFilterLabel = computed(() => {
    const filter = numericFilter.value;
    if (!filter) return '';
    const direction = filter.direction;
    if (filter.unit === 'percent') {
        const label = direction === 'either' ? '绝对变动率' : numericDirectionLabels[direction] + '率';
        return label + ' ≥ ' + filter.label + '%';
    }
    return numericDirectionLabels[direction] + ' ≥ ' + filter.label;
});
const numericError = ref('');
const differenceOrder = ref('source');
const orderLabels = { source: '原清单顺序', absolute: '绝对差额从大到小',
    descending: '带符号差额从大到小', ascending: '带符号差额从小到大' };
const displayDeltas = computed(() => Boolean(numericFilter.value) || differenceOrder.value !== 'source');
const grid = ref(null);
const copyDialog = ref(null);
const reportPreview = ref(null);
const linkDialog = ref(null);
const linkedNotice = ref('');
let pendingLink = props.comparison.linkedDifference;
const overviewOpen = ref(false);
let overviewPicked = false;
const recordSettings = ref(null);
const sheetSettings = ref(null);
const nativeDialog = ref(null);
const printPreview = ref(null);
const lastOptions = shallowRef(null);
const lastSheetPairs = shallowRef([]);
const selectedSheetsOnly = ref(false);
const selectedIndex = ref(0);
const pageSize = 40;
let operation;
let exportOperation;
const recordSummary = computed(() => result.value?.recordSummary);
const sheetCount = computed(() => result.value?.sheets.filter(sheet => !sheet.workbookScope).length || 0);
const availableLabels = computed(() => recordSummary.value ? recordLabels : addressLabels);

/** 明细、统计及导出沿用相同的区域和数值差额范围。@author WangYunL */
const numericDeltas = computed(() => new Map((result.value?.changes || []).map(row => [row, workbookNumericDelta(row)])));
const rowGroups = computed(() => new Map((result.value?.changes || []).map(row =>
    [row, workbookDifferenceGroup(row, result.value.sheets[row.sheetId], Boolean(recordSummary.value))])));
const baseRows = computed(() => (result.value?.changes || []).filter(row =>
    (!areaFilter.value || overlapsWorkbookChange(row, result.value.sheets[row.sheetId], areaFilter.value)) &&
    (!numericFilter.value || matchesWorkbookDelta(numericDeltas.value.get(row), numericFilter.value))));
const sheetRows = computed(() => baseRows.value.filter(row => (sheetId.value === '' || row.sheetId === sheetId.value) && matchesGroup(row)));
const typeCounts = computed(() => {
    const counts = {};
    for (const row of sheetRows.value) {
        counts[row.kind] = (counts[row.kind] || 0) + 1;
        const extra = additionalKind(row);
        if (extra) counts[extra] = (counts[extra] || 0) + 1;
    }
    return counts;
});
/** 总览只跨越工作表和类型条件，仍沿用区域、关键词和差额筛选。@author WangYunL */
const scopedRows = computed(() => {
    const keyword = query.value.trim().toLocaleLowerCase();
    if (!keyword) return baseRows.value;
    return baseRows.value.filter(row => workbookSearchValues(row, searchScope.value)
        .some(value => value?.toLocaleLowerCase().includes(keyword)));
});

function searchMatches(value, keyword) {
    return Boolean(keyword && value?.toLocaleLowerCase().includes(keyword.toLocaleLowerCase()));
}

function showsSheetHit(row) {
    return searchMatches(sheetName(result.value.sheets[row.sheetId]), markQueries.value.location);
}

/** 按用户选择的范围匹配，默认仍包含原有的类型、字段、格式和值。@author WangYunL */
function workbookSearchValues(row, scope) {
    if (scope === 'record') return [row.record?.key];
    const sides = [row.before, row.after];
    if (scope === 'content') return sides.flatMap(side => [side?.value, side?.display]);
    if (scope === 'formula') return sides.map(side => side?.formula);
    const sheet = result.value.sheets[row.sheetId];
    const location = [sheetName(sheet), sheet.originalName, sheet.revisedName, row.address, sideAddress(row, 0), sideAddress(row, 1)];
    if (scope === 'location') return location;
    return [...location, differenceLabel(row), availableLabels.value[row.kind], row.record?.key, row.record?.field,
        ...sides.flatMap(side => [side?.value, side?.display, side?.formula, side?.numberFormat])];
}
/** 导航、分页及导出共用相同的明细顺序，排序不改变各类计数。@author WangYunL */
const filtered = computed(() => {
    const rows = scopedRows.value.filter(row => (sheetId.value === '' || row.sheetId === sheetId.value)
        && (!kind.value || row.kind === kind.value || additionalKind(row) === kind.value) && matchesGroup(row));
    const order = differenceOrder.value;
    if (order !== 'source') {
        const deltas = numericDeltas.value;
        rows.sort((left, right) => compareWorkbookDeltas(deltas.get(left), deltas.get(right), order));
    }
    return rows;
});
const displayedRows = computed(() => checkedReview.value ? checkedRows.value : filtered.value);
const emptyMessage = computed(() => {
    if (checkedReview.value) return '当前没有已勾选的差异。';
    return result.value?.changes.length ? '没有匹配当前筛选条件的差异。' : '在已比较的项目中未发现差异。';
});
const page = computed(() => Math.floor(selectedIndex.value / pageSize) + 1);
const start = computed(() => (page.value - 1) * pageSize);
const visibleRows = computed(() => displayedRows.value.slice(start.value, start.value + pageSize));
const checkedVisible = computed(() => filtered.value.filter(row => checked.has(row)).length);
const checkedOutside = computed(() => checked.size - checkedVisible.value);
const pageChecked = computed(() => visibleRows.value.length > 0 && visibleRows.value.every(row => checked.has(row)));
const pageMixed = computed(() => !pageChecked.value && visibleRows.value.some(row => checked.has(row)));
/** 原生表格查看器与筛选后的差异清单使用同一选择。@author WangYunL */
const selectedRow = computed(() => displayedRows.value[selectedIndex.value]);
const selectedPair = computed(() => result.value?.sheets[selectedRow.value?.sheetId]);
/** 无差异或筛选无命中时仍能打开当前选定的工作表。@author WangYunL */
const browsePair = computed(() => checkedReview.value ? selectedPair.value
    : result.value?.sheets.find(sheet => sheet.id === sheetId.value) || selectedPair.value);
/** 打印预览优先使用当前差异的双侧实际目标表，打开后仍可分别选择。@author WangYunL */
const printPreference = computed(() => {
    const row = selectedRow.value;
    if (usesOwnSheets(row) && (row.range?.originalSheet || row.range?.revisedSheet)) {
        return { originalName: row.range.originalSheet, revisedName: row.range.revisedSheet };
    }
    return selectedPair.value?.workbookScope ? null : selectedPair.value;
});
/** 全局保护与无目标的全局表达式保留文字对照，范围差异使用实际定位位置。@author WangYunL */
const canLocate = computed(() => {
    const row = selectedRow.value;
    return row && (row.kind === 'defined-name' || selectedPair.value?.workbookScope
        ? Boolean(row.range?.originalSheet || row.range?.revisedSheet) : true);
});
const canOpenNative = computed(() => Boolean(result.value?.revision && !exportStale.value && canLocate.value));

watch([sheetId, kind, query, searchScope, areaFilter, groupFilter, numericFilter, differenceOrder], () => {
    checkedReview.value = false;
    selectedIndex.value = 0;
    if (grid.value) grid.value.scrollTop = 0;
});
watch(() => displayedRows.value.length, count => {
    selectedIndex.value = Math.min(selectedIndex.value, Math.max(0, count - 1));
});

async function toggleArea() {
    areaOpen.value = !areaOpen.value;
    if (!areaOpen.value) return;
    await nextTick();
    areaField.value?.focus();
}

/** 先验证再替换区域，沿用清单与导出的同一筛选结果。@author WangYunL */
function applyArea() {
    const area = parseWorkbookArea(areaInput.value);
    if (!area) {
        areaError.value = '请输入有效的单元格、区域、行段或列段。';
        return;
    }
    const label = areaInput.value.toUpperCase().replace(/\s*:\s*/g, ':');
    areaFilter.value = { area, side: areaSide.value, label };
    areaError.value = '';
}

function clearArea() {
    areaFilter.value = null;
    areaInput.value = '';
    areaSide.value = 'either';
    areaError.value = '';
}

async function toggleNumeric() {
    numericOpen.value = !numericOpen.value;
    if (!numericOpen.value) return;
    await nextTick();
    numericField.value?.focus();
}

/** 只在确认通过后替换已应用的门槛。@author WangYunL */
function applyNumeric() {
    const unit = numericUnit.value;
    const label = unit === 'percent' ? numericInput.value.replace(/%$/, '').trim() : numericInput.value;
    const threshold = readWorkbookThreshold(label);
    if (!threshold) {
        numericError.value = '请输入大于或等于 0 的数值。';
        return;
    }
    numericFilter.value = { threshold, direction: numericDirection.value, label, unit };
    numericError.value = '';
}

function clearNumeric() {
    numericFilter.value = null;
    numericInput.value = '0';
    numericUnit.value = 'value';
    numericDirection.value = 'either';
    numericError.value = '';
}

function overviewSheetName(id) {
    return sheetName(result.value.sheets[id]);
}

function overviewGroup(row) { return rowGroups.value.get(row); }

function matchesGroup(row) { return !groupFilter.value || overviewGroup(row)?.key === groupFilter.value.key; }

/** 预设只带筛选和排序，坐标与数值以用户已应用的条件为准。@author WangYunL */
function filterPresetAction(command) {
    filterPresetError.value = '';
    filterPresetNotice.value = '';
    if (command === 'import') {
        filterPresetFile.value?.click();
        return;
    }
    if (command === 'personal') {
        personalFilterPresets.value?.show();
        return;
    }
    const report = result.value;
    if (!report) return;
    const blob = new Blob([JSON.stringify(filterPresetSnapshot(), null, 2)], { type: 'application/json;charset=utf-8' });
    if (blob.size > workbookFilterPresetMaxBytes) {
        filterPresetError.value = '筛选预设超过 64 KB，请缩小条件后重试。';
        return;
    }
    downloadComparisonBlob(blob, comparisonExportName(report.revisedName, '-筛选预设.json'));
}

/** 下载与账号保存共用快照，后端仅保存已应用的条件。@author WangYunL */
function filterPresetSnapshot() {
    const report = result.value;
    if (!report) return null;
    const area = areaFilter.value;
    const numeric = numericFilter.value;
    const filters = {
        sheet: workbookFilterSheet(report.sheets.find(sheet => sheet.id === sheetId.value)),
        kind: kind.value, order: differenceOrder.value, query: query.value,
        ...(searchScope.value !== 'all' ? { searchScope: searchScope.value } : {}),
        area: area && { label: area.label, side: area.side },
        numeric: numeric && { label: numeric.label, direction: numeric.direction, unit: numeric.unit },
        group: groupFilter.value ? { key: groupFilter.value.key, recordMode: Boolean(recordSummary.value) } : null
    };
    return { version: 1, filters };
}

/** 在当前结果中解析工作表和分组后一次性应用，避免导入失败时覆盖正在使用的条件。@author WangYunL */
async function importFilterPreset(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    const report = result.value;
    if (!file || !report) return;
    const generation = ++filterPresetGeneration;
    filterPresetError.value = '';
    filterPresetNotice.value = '';
    try {
        if (file.size > workbookFilterPresetMaxBytes) throw new Error('请选择不超过 64 KB 的筛选预设。');
        const text = await file.text();
        if (result.value !== report || generation !== filterPresetGeneration) return;
        applyFilterCriteria(report, parseWorkbookFilterPreset(text));
        await select(0);
        if (result.value === report && generation === filterPresetGeneration) filterPresetNotice.value = '已应用筛选预设。';
    } catch (failure) {
        if (result.value === report && generation === filterPresetGeneration) {
            filterPresetError.value = failure instanceof SyntaxError ? '筛选预设文件不是有效的 JSON。' : message(failure, '无法读取筛选预设。');
        }
    }
}

async function applyPersonalFilterPreset(preset) {
    const report = result.value;
    if (!report) throw new Error('请先完成工作簿对照。');
    const generation = ++filterPresetGeneration;
    filterPresetError.value = '';
    filterPresetNotice.value = '';
    applyFilterCriteria(report, normalizeWorkbookFilterPreset(preset));
    await select(0);
    if (result.value === report && generation === filterPresetGeneration) filterPresetNotice.value = '已应用筛选预设。';
}

/** 验证完成后再一并替换当前条件，保留已勾选条目。@author WangYunL */
function applyFilterCriteria(report, criteria) {
    const sheet = criteria.sheet && report.sheets.find(item => matchesWorkbookFilterSheet(criteria.sheet, item));
    if (criteria.sheet && !sheet) throw new Error('当前对照中找不到预设的工作表配对。');
    if (criteria.kind && !Object.hasOwn(availableLabels.value, criteria.kind)) {
        throw new Error('当前比较方式不支持预设中的差异类型。');
    }
    if (criteria.searchScope === 'record' && !recordSummary.value) {
        throw new Error('记录编号查找需要先按编号比较。');
    }
    let group = null;
    if (criteria.group) {
        const row = report.changes.find(item => (!sheet || item.sheetId === sheet.id) && overviewGroup(item)?.key === criteria.group.key);
        if (!row || criteria.group.recordMode !== Boolean(recordSummary.value)) {
            throw new Error('当前对照中找不到预设的列或字段分组。');
        }
        group = overviewGroup(row);
    }
    sheetId.value = sheet?.id ?? '';
    kind.value = criteria.kind;
    query.value = criteria.query;
    searchScope.value = criteria.searchScope;
    groupFilter.value = group;
    differenceOrder.value = criteria.order;
    clearArea();
    clearNumeric();
    if (criteria.area) {
        areaInput.value = criteria.area.label;
        areaSide.value = criteria.area.side;
        areaFilter.value = criteria.area;
    }
    if (criteria.numeric) {
        numericInput.value = criteria.numeric.label;
        numericDirection.value = criteria.numeric.direction;
        numericUnit.value = criteria.numeric.unit;
        numericFilter.value = criteria.numeric;
    }
    checkedReview.value = false;
}

/** 点击统计数量后使用明细现有的定位、分页与导出。@author WangYunL */
function applyOverview(selection) {
    overviewPicked = true;
    checkedReview.value = false;
    sheetId.value = selection.sheet;
    kind.value = selection.kind;
    groupFilter.value = selection.group;
    void select(0);
}

function focusOverviewResult() {
    if (overviewPicked) grid.value?.focus({ preventScroll: true });
    overviewPicked = false;
}

/** 新请求重置筛选状态，失败时保留匹配设置供重试或调整。@author WangYunL */
async function load(records = null, sheetPairs = [], restricted = false) {
    operation?.abort();
    exportOperation?.abort();
    const controller = new AbortController();
    operation = controller;
    error.value = '';
    exportScope.value = '';
    exportError.value = '';
    filterPresetError.value = '';
    filterPresetNotice.value = '';
    linkedNotice.value = '';
    exportStale.value = false;
    loading.value = true;
    lastOptions.value = records;
    lastSheetPairs.value = sheetPairs;
    selectedSheetsOnly.value = restricted;
    result.value = null;
    checked.clear();
    pickMode.value = false;
    checkedReview.value = false;
    overviewOpen.value = false;
    sheetId.value = '';
    kind.value = '';
    query.value = '';
    searchScope.value = 'all';
    groupFilter.value = null;
    areaOpen.value = false;
    clearArea();
    numericOpen.value = false;
    clearNumeric();
    differenceOrder.value = 'source';
    selectedIndex.value = 0;
    try {
        const json = workbookComparisonSources(comparison.value);
        if (records) json.records = records;
        if (sheetPairs.length) json.sheetPairs = sheetPairs;
        if (restricted) json.selectedSheetsOnly = true;
        const value = await request('documents/compare-workbooks', { method: 'POST', json, signal: controller.signal });
        if (controller.signal.aborted) return;
        if (restricted && value?.selectedSheetsOnly !== true) {
            throw new Error('后端尚未应用指定工作表范围，请更新工作台后端后重试。');
        }
        result.value = value;
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '读取工作簿差异失败，请重试。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
    if (!controller.signal.aborted && result.value && pendingLink) {
        const target = pendingLink;
        pendingLink = undefined;
        await nextTick();
        if (controller.signal.aborted) return;
        const row = result.value.changes[target.index];
        if (target.revision !== result.value.revision) {
            linkedNotice.value = '工作簿保存版本已变化。下方显示最新差异，原链接位置需要重新核对。';
        } else if (row?.sheetId === target.sheetId && row.kind === target.kind) {
            await select(target.index);
            if (!controller.signal.aborted) linkedNotice.value = '已定位链接指向的差异。';
        } else {
            linkedNotice.value = '当前比较中无法找到链接指向的差异。';
        }
    }
}

/** 重试保持当前编号或工作表配对范围。@author WangYunL */
function recompare() { return load(lastOptions.value, lastSheetPairs.value, selectedSheetsOnly.value); }

function applySheetPairs(pairs, restricted) { return load(null, pairs, restricted); }

/** 反向比较交换两侧范围并重算结果，丢弃原方向的差异定位。@author WangYunL */
function swapDirection() {
    const records = lastOptions.value;
    const pairs = lastSheetPairs.value.map(({ original, revised }) => ({ original: revised, revised: original }));
    pendingLink = undefined;
    reversed.value = !reversed.value;
    return load(records && { ...records, original: records.revised, revised: records.original }, pairs, selectedSheetsOnly.value);
}

/** 记录和工作表规则均可有独立的两侧位置。@author WangYunL */
function sideAddress(row, side) {
    const location = row.record || row.range;
    const prefix = side === 0 ? 'original' : 'revised';
    const address = location?.[prefix + 'Address'];
    const sheet = row.range?.[prefix + 'Sheet'];
    return sheet && address ? `${sheet}!${address}` : address;
}

/** 打印区域和标题使用同一条已有名称差异，打印筛选同时展示它们。@author WangYunL */
function printNameLabel(row) {
    return row.kind === 'defined-name' ? printNameLabels.get(row.address?.toLowerCase()) : undefined;
}

/** 保存的公式自身发生变化时，才将它加入超链接筛选。@author WangYunL */
function additionalKind(row) {
    const before = row.before?.formula;
    const after = row.after?.formula;
    if (before !== after && (hyperlinkFormula.test(before || '') || hyperlinkFormula.test(after || ''))) return 'hyperlink';
    if (printNameLabel(row)) return 'print-settings';
    return undefined;
}

function differenceLabel(row) {
    const label = row.label || availableLabels.value[row.kind];
    if (additionalKind(row) === 'hyperlink') {
        return row.kind === 'formula' ? '超链接公式变更' : `超链接公式 · ${label}`;
    }
    const printName = printNameLabel(row);
    return printName ? `${printName} · ${label}` : label;
}

function csvAddress(row) {
    if (!row.range) return row.address;
    const originalAddress = sideAddress(row, 0);
    const revisedAddress = sideAddress(row, 1);
    const address = originalAddress === revisedAddress ? originalAddress
        : [originalAddress && `原表 ${originalAddress}`, revisedAddress && `新版 ${revisedAddress}`].filter(Boolean).join(' → ');
    return usesOwnSheets(row) ? [row.address, address].filter(Boolean).join(' · ') : address;
}

/** 勾选范围独立于当前定位和筛选，比较快照重建时统一清空。@author WangYunL */
function setChecked(rows, value) {
    for (const row of rows) {
        if (value) checked.add(row);
        else checked.delete(row);
    }
}

/** 复核汇集跨筛选勾选的行，切回后继续使用原筛选条件。@author WangYunL */
function switchCheckedReview(enabled) {
    const current = selectedRow.value;
    checkedReview.value = enabled;
    selectedIndex.value = Math.max(0, displayedRows.value.indexOf(current));
    if (grid.value) grid.value.scrollTop = 0;
    void select(selectedIndex.value);
}

function togglePickMode() {
    pickMode.value = !pickMode.value;
    if (!pickMode.value && checkedReview.value) switchCheckedReview(false);
}

/** 标记包和 XLSX 核对表共用当前比较版本及有序选区。@author WangYunL */
async function downloadDifferenceFile(scope, format = 'zip') {
    const selected = scope === 'filtered' ? filtered.value : scope === 'checked' ? checkedRows.value : null;
    if (!result.value?.revision || exporting.value || exportStale.value || (selected && !selected.length)) return;
    const controller = new AbortController();
    exportOperation = controller;
    const xlsx = format === 'xlsx';
    exportScope.value = xlsx ? 'xlsx-' + scope : scope;
    exportError.value = '';
    try {
        const json = { ...workbookComparisonSources(comparison.value), revision: result.value.revision };
        if (lastOptions.value) json.records = lastOptions.value;
        if (lastSheetPairs.value.length) json.sheetPairs = lastSheetPairs.value;
        if (selectedSheetsOnly.value) json.selectedSheetsOnly = true;
        if (selected) json.changeIndexes = selected.map(row => changeIndexes.value.get(row));
        if (xlsx) json.exportScope = workbookExportScope(scope, result.value);
        const endpoint = xlsx ? 'difference-workbook' : 'marked-pair';
        const blob = await request('documents/compare-workbooks/' + endpoint, { method: 'POST', json, binary: true, signal: controller.signal });
        const prefix = scope === 'checked' ? '勾选差异-' : scope === 'filtered' ? '筛选差异-' : '';
        const name = xlsx
            ? comparisonExportName(result.value.revisedName, '-' + prefix + '核对表.xlsx')
            : prefix + '左右标记工作簿.zip';
        if (!controller.signal.aborted) downloadComparisonBlob(blob, name);
    } catch (failure) {
        if (!controller.signal.aborted) {
            exportStale.value = failure?.status === 409;
            exportError.value = message(failure, xlsx ? '暂时无法下载 XLSX 核对表，请重试。' : '暂时无法下载左右标记表，请重试。');
        }
    } finally {
        if (!controller.signal.aborted) exportScope.value = '';
    }
}

function sheetName(sheet) {
    if (sheet.workbookScope) return '工作簿级与跨作用域';
    if (sheet.originalName && sheet.revisedName && sheet.originalName !== sheet.revisedName) {
        return `${sheet.originalName} → ${sheet.revisedName}`;
    }
    return sheet.originalName || sheet.revisedName;
}

function valueText(side) {
    if (side.type === 'uncached') return '未保存结果';
    if (side.display === '') return '按格式显示为空';
    return (side.display ?? side.value) || '空字符串';
}

/** 跨页定位时先渲染行，再将当前位置滚入对照表。@author WangYunL */
async function select(index) {
    if (index < 0 || index >= displayedRows.value.length) return;
    selectedIndex.value = index;
    await nextTick();
    grid.value?.querySelector('tr[data-current="true"]')?.scrollIntoView({ block: 'nearest' });
}

function focusGrid() { grid.value?.focus({ preventScroll: true }); }

/** 快捷键只在明细滚动区域聚焦时生效，保留表单及原生复选框按键。@author WangYunL */
function onGridKey(event) {
    if (!displayedRows.value.length || event.defaultPrevented || event.isComposing || event.altKey
        || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const last = displayedRows.value.length - 1;
    const positions = {
        ArrowUp: selectedIndex.value - 1, ArrowDown: selectedIndex.value + 1,
        PageUp: selectedIndex.value - pageSize, PageDown: selectedIndex.value + pageSize, Home: 0, End: last
    };
    if (Object.hasOwn(positions, event.key)) {
        event.preventDefault();
        void select(Math.min(last, Math.max(0, positions[event.key])));
    } else if (event.key === 'Enter' && canOpenNative.value) {
        event.preventDefault();
        if (!event.repeat) nativeDialog.value?.show();
    } else if (event.key === ' ' && pickMode.value && selectedRow.value) {
        event.preventDefault();
        if (!event.repeat) setChecked([selectedRow.value], !checked.has(selectedRow.value));
    }
}

/** 剪贴板与 CSV 共用同一份列和真实位置映射。@author WangYunL */
function comparisonRows(changes) {
    const locations = recordSummary.value ? ['匹配编号', '字段', '原位置', '新版位置'] : ['位置'];
    const header = ['原表文件', '新版文件', '原工作表', '新版工作表', ...locations, '差异类型', '原值类型', '原值', '原显示值',
        '原公式', '原数字格式', '新版值类型', '新版值', '新版显示值', '新版公式', '新版数字格式'];
    const includeDelta = displayDeltas.value;
    if (includeDelta) header.push('差额（新版减原表）');
    if (displayPercent.value) header.push('变动率（基于原值绝对值）');
    const rows = [header];
    for (const row of changes) {
        const sheet = result.value.sheets[row.sheetId];
        const record = row.record;
        const location = record ? [record.key, record.field, record.originalAddress, record.revisedAddress] : [csvAddress(row)];
        const values = [row.before, row.after].flatMap(side => [typeLabels[side?.type], side?.value, side?.display, side?.formula, side?.numberFormat]);
        const ownSheets = usesOwnSheets(row);
        const originalSheet = ownSheets ? row.range?.originalSheet : sheet.originalName;
        const revisedSheet = ownSheets ? row.range?.revisedSheet : sheet.revisedName;
        const data = [result.value.originalName, result.value.revisedName, originalSheet, revisedSheet,
            ...location, differenceLabel(row), ...values];
        if (includeDelta) {
            const delta = numericDeltas.value.get(row);
            data.push(delta ? formatWorkbookDelta(delta) : '');
            if (displayPercent.value) data.push(delta ? formatWorkbookPercent(delta) : '');
        }
        rows.push(data);
    }
    return rows;
}

function exportRows(scope = 'filtered') {
    const rows = scope === 'checked' ? checkedRows.value : filtered.value;
    const blob = new Blob([encodeComparisonCsv(comparisonRows(rows))], { type: 'text/csv;charset=utf-8' });
    const suffix = scope === 'checked' ? '-勾选工作簿差异.csv' : '-工作簿差异.csv';
    downloadComparisonBlob(blob, comparisonExportName(result.value.originalName, suffix));
}

function reportSide(row, sheet, key, index) {
    const value = index === 0 ? row.before : row.after;
    if (!value) return null;
    const sheetName = usesOwnSheets(row) ? row.range?.[key + 'Sheet'] : sheet[key + 'Name'];
    return { sheet: sheetName, address: row.range?.[key + 'Address'] || sideAddress(row, index) || row.address,
        type: typeLabels[value.type], display: valueText(value), raw: value.value,
        formula: value.formula, numberFormat: value.numberFormat };
}

/** HTML 和 XLSX 共用筛选文案；勾选导出与当前页面筛选独立。@author WangYunL */
function describeReportFilters(report) {
    const criteria = [
        ['工作表', sheetId.value === '' ? '全部工作表' : sheetName(report.sheets[sheetId.value])],
        ['差异类型', availableLabels.value[kind.value] || '全部类型'],
        ['排序', orderLabels[differenceOrder.value]]
    ];
    if (query.value.trim()) {
        criteria.push(['查找差异', query.value.trim()]);
        if (searchScope.value !== 'all') criteria.push(['查找范围', workbookSearchScopes[searchScope.value]]);
    }
    if (areaFilter.value) criteria.push(['区域筛选', areaFilter.value.label + ' · ' + areaSideLabels[areaFilter.value.side]]);
    if (groupFilter.value) criteria.push([recordSummary.value ? '字段分组' : '列分组', groupFilter.value.label]);
    if (numericFilterLabel.value) criteria.push(['数值差额', numericFilterLabel.value]);
    return criteria;
}

function workbookExportScope(scope, report) {
    if (scope === 'checked') return { type: 'checked' };
    const filters = Object.fromEntries(describeReportFilters(report).map(([label, value]) =>
        [label, value.length <= 512 ? value : value.slice(0, 511).replace(/[\uD800-\uDBFF]$/u, '') + '…']));
    return { type: 'filtered', filters };
}

/** 筛选和勾选报告分别使用各自的明细范围及说明。@author WangYunL */
function exportHtml(scope = 'filtered', preview = false) {
    const picked = scope === 'checked';
    const items = picked ? checkedRows.value : filtered.value;
    const report = result.value;
    if (!items.length || !report) return;
    const criteria = [
        ['比较方式', recordSummary.value ? '按编号匹配：' + recordSummary.value.fields.join('、') : '按工作表与地址'],
        ...(picked ? [['报告范围', '已勾选差异'], ['排序', '原清单顺序']] : describeReportFilters(report))
    ];
    if (recordSummary.value?.ignoreKeyCase) criteria.push(['编号规则', '忽略英文字母大小写']);
    if (recordSummary.value?.matchNumericText) criteria.push(['编号类型规则', '文本与数值编号按值匹配']);
    if (recordSummary.value?.compareFields?.length) criteria.push(['比较字段', recordSummary.value.compareFields.join('、')]);
    if (lastSheetPairs.value.length) criteria.push(['工作表配对', lastSheetPairs.value.map(pair => pair.original + ' → ' + pair.revised).join('、')]);
    if (selectedSheetsOnly.value) criteria.push(['比较范围', '仅指定工作表']);
    const rows = items.map(row => {
        const sheet = report.sheets[row.sheetId];
        const delta = numericDeltas.value.get(row);
        return {
            sheet: sheetName(sheet), location: row.record?.field || row.address || (row.range ? '适用范围' : row.record ? '整条记录' : '工作表'),
            recordKey: row.record?.key, kind: differenceLabel(row),
            delta: (picked || displayDeltas.value) && delta ? '差额 ' + formatWorkbookDelta(delta) : '',
            percent: !picked && displayPercent.value ? '变动率 ' + formatWorkbookPercent(delta) : '',
            before: reportSide(row, sheet, 'original', 0), after: reportSide(row, sheet, 'revised', 1)
        };
    });
    const data = { original: report.originalName, revised: report.revisedName, rows, total: report.changes.length, criteria };
    const suffix = picked ? '-Excel勾选差异报告.html' : undefined;
    if (preview) {
        const targets = new Map(items.map((item, index) => [index + 1, { item, picked, report }]));
        reportPreview.value?.show(prepareWorkbookComparisonReport(data, suffix), targets);
    } else {
        downloadWorkbookComparisonReport(data, suffix);
    }
}

/** 用报告快照中的实际差异对象定位，避免筛选或分页后的序号错位。@author WangYunL */
function locateReportRow({ item, picked, report }) {
    if (result.value !== report || !(picked ? checkedRows.value : filtered.value).includes(item)) return;
    if (picked) pickMode.value = true;
    if (checkedReview.value !== picked) switchCheckedReview(picked);
    void select(displayedRows.value.indexOf(item));
}

function copyRows(changes, label) {
    if (!changes.length || !changes[0]) return;
    copyDialog.value?.showText(encodeComparisonTsv(comparisonRows(changes)), label, changes.length, true);
}

/** 链接使用完整原清单的位置，接收者无需重设差额筛选和排序。@author WangYunL */
function showDifferenceLink() {
    const address = workbookComparisonAddress(router, comparison.value, result.value, selectedRow.value,
        lastOptions.value, lastSheetPairs.value, selectedSheetsOnly.value);
    if (address) linkDialog.value?.show(address);
    else linkedNotice.value = '暂时无法为当前差异生成链接。';
}

onMounted(() => {
    if (sameWorkbook.value && !pendingLink) {
        loading.value = false;
        sheetSettings.value?.show([], true);
        return;
    }
    void load(pendingLink?.records, pendingLink?.sheetPairs, pendingLink?.selectedSheetsOnly);
});
onUnmounted(() => {
    filterPresetGeneration++;
    operation?.abort();
    exportOperation?.abort();
});
</script>

<style scoped>
/* 同一行的左右值始终相邻，按工作台主题色呈现。@author WangYunL */
.workbook-compare { display: flex; flex-direction: column; height: 100dvh; min-width: 0; color: var(--office-ink); background: var(--office-surface); }
.workbook-compare__bar, .workbook-compare__controls, .workbook-compare__footer {
    display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; padding: 10px 16px; border-bottom: 1px solid var(--office-line);
}
.workbook-compare__bar h1 { margin: 0; font-size: 18px; }
.workbook-compare__export, .workbook-compare__position { margin-inline-start: auto; }
.workbook-compare__count, .workbook-compare__position, .workbook-compare__footer { color: var(--office-muted); font-size: 13px; }
.workbook-compare__records { margin: 0; padding: 8px 16px; border-bottom: 1px solid var(--office-line); color: var(--office-muted); font-size: 13px; overflow-wrap: anywhere; }
.workbook-compare__export-error { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; padding: 8px 16px; color: var(--el-color-danger-dark-2); }
.workbook-compare__controls label { display: grid; gap: 5px; min-width: 0; font-size: 13px; }
.workbook-compare__controls select { min-height: 32px; max-width: min(260px, 82vw); padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.workbook-compare__search { flex: 1 1 190px; max-width: 340px; }
.workbook-compare__position { display: flex; gap: 8px; align-items: center; }
.workbook-compare__position :deep(.el-button + .el-button) { margin: 0; }
.workbook-compare__area { flex: 0 0 100%; display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: end; min-width: 0; }
.workbook-compare__area :deep(.el-button + .el-button) { margin: 0; }
.workbook-compare__area [role="alert"] { flex-basis: 100%; color: var(--office-error); }
.workbook-compare__numeric-help { flex-basis: 100%; color: var(--office-muted); font-size: 12px; }
.workbook-compare__delta { font-variant-numeric: tabular-nums; }
.workbook-compare__message { padding: 20px; text-align: center; }
.workbook-compare__grid { flex: 1; min-height: 0; overflow: auto; scroll-padding-top: 85px; }
.workbook-compare__grid:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.workbook-compare__pick { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; padding: 8px 16px; border-bottom: 1px solid var(--office-line); }
.workbook-compare__pick :deep(.el-button + .el-button) { margin: 0; }
.workbook-compare__pick-column { width: 38px; }
.workbook-compare .workbook-compare__pick-cell { text-align: center; padding-inline: 4px; }
.workbook-compare__pick-cell input { accent-color: var(--office-accent); margin: 0; }
.workbook-compare table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; font-size: 14px; }
.workbook-compare table :is(th, td) { padding: 10px 12px; vertical-align: top; text-align: start; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.workbook-compare table th + th, .workbook-compare table td { border-inline-start: 1px solid var(--office-line); }
.workbook-compare thead th { position: sticky; top: 0; z-index: 1; background: var(--office-surface); }
.workbook-compare thead th span { display: block; padding-bottom: 4px; }
.workbook-compare__location { width: clamp(95px, 21vw, 205px); }
.workbook-compare tbody th { padding: 0; }
.workbook-compare tbody th button { display: grid; gap: 4px; width: 100%; min-height: 56px; padding: 10px 12px; text-align: start; color: inherit; background: none; border: 0; cursor: pointer; overflow-wrap: anywhere; }
.workbook-compare tbody th button:focus-visible { outline-offset: -2px; }
.workbook-compare tr[data-current="true"] > * { background: var(--el-color-primary-light-9); }
.workbook-compare tr[data-current="true"] th { box-shadow: inset 3px 0 var(--el-color-primary); }
.workbook-compare :is(small, code, td span) { display: block; }
.workbook-compare :is(code, .workbook-compare__value) { white-space: pre-wrap; }
.workbook-compare small, .workbook-compare__empty { margin-top: 3px; color: var(--office-muted); }
.workbook-compare__actual-address { margin: 0 0 4px; font-variant-numeric: tabular-nums; }
.workbook-compare__before { color: color-mix(in srgb, var(--el-color-danger) 55%, var(--office-ink)); }
.workbook-compare__after { color: color-mix(in srgb, var(--office-success) 55%, var(--office-ink)); }
.workbook-compare__footer { justify-content: space-between; border-top: 1px solid var(--office-line); border-bottom: 0; }
.workbook-compare__footer p { margin: 0; }
@media (max-width: 580px) {
    .workbook-compare__bar, .workbook-compare__controls, .workbook-compare__footer { padding: 7px 8px; }
    .workbook-compare__bar { gap: 6px; }
    .workbook-compare__bar :deep(.el-button + .el-button), .workbook-compare__export { margin-inline-start: 0; }
    .workbook-compare__controls select { max-width: min(43vw, 220px); }
    .workbook-compare__position { margin-inline-start: 0; flex-wrap: wrap; }
    .workbook-compare__grid { scroll-padding-top: 0; }
    .workbook-compare thead th { position: static; }
    .workbook-compare table :is(th, td), .workbook-compare tbody th button { padding-inline: 6px; }
}
</style>
