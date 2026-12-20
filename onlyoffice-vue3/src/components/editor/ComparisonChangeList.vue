<template>
    <aside class="change-list" aria-label="差异清单">
        <div class="change-list__heading">
            <strong>差异清单</strong>
            <button type="button" :disabled="!navigable.length" title="聚焦后用 ↑ / ↓、Home / End 浏览，Enter 定位"
                @click="focusCurrent">聚焦差异</button>
            <button type="button" aria-label="收起差异清单" @click="emit('close')">收起</button>
        </div>
        <div class="change-list__actions">
            <button type="button" :aria-expanded="openPanel === 'filters'" :aria-controls="filtersId" @click="togglePanel('filters')">
                筛选条件<span v-if="hasFilters">（已启用）</span>
            </button>
            <button type="button" :aria-expanded="openPanel === 'export'" :aria-controls="exportId" @click="togglePanel('export')">导出与导入</button>
            <button v-if="exportBusy && openPanel !== 'export'" type="button" @click="emit('cancel-report')">取消生成</button>
        </div>
        <div class="change-list__controls">
            <div v-if="chapterTitle" class="change-list__chapter">
                <span>章节：{{ chapterTitle }}</span>
                <button type="button" aria-label="移除章节筛选" @click="emit('clear-chapter')">移除</button>
            </div>
            <div v-if="repeatedCount" class="change-list__chapter">
                <span>重复改动组 · 共 {{ repeatedCount }} 处</span>
                <button type="button" aria-label="移除重复改动筛选" @click="emit('clear-repeated')">移除</button>
            </div>
            <div v-show="openPanel === 'filters'" :id="filtersId" class="change-list__filters" role="group" aria-label="差异筛选条件">
                <div class="change-list__search">
                    <label :for="searchId">搜索差异</label>
                    <div class="change-list__search-row">
                        <input :id="searchId" v-model="search" type="search" maxlength="200"
                            :placeholder="searchPlaceholder" />
                        <select v-model="searchSide" aria-label="差异搜索范围">
                            <option v-for="(label, key) in searchLabels" :key="key" :value="key">{{ label }}</option>
                        </select>
                    </div>
                </div>
                <div class="change-list__classification">
                    <label class="change-list__filter">类型
                        <select v-model="filter" aria-label="差异类型">
                            <option value="all">全部（{{ searched.length }}）</option>
                            <option v-for="type in types" :key="type.key" :value="type.key">
                                {{ type.label }}（{{ counts[type.key] }}）
                            </option>
                        </select>
                    </label>
                    <label class="change-list__filter">变更方式
                        <select v-model="operation" aria-label="变更方式">
                            <option value="all">全部（{{ operationOptions.length }}）</option>
                            <option v-for="key in operationKeys" :key="key" :value="key">
                                {{ operationLabels[key] }}（{{ operationCounts[key] }}）
                            </option>
                        </select>
                    </label>
                </div>
                <label class="change-list__filter">部位
                    <select v-model="scope" aria-label="差异部位">
                        <option value="all">全部（{{ scopeOptions.length }}）</option>
                        <option v-for="key in scopeKeys" :key="key" :value="key">
                            {{ scopeLabels[key] }}（{{ scopeCounts[key] }}）
                        </option>
                    </select>
                </label>
                <label v-if="hasWhitespace || hideWhitespace" class="change-list__whitespace">
                    <input v-model="hideWhitespace" type="checkbox" />隐藏纯空白差异
                </label>
                <label v-if="hasNumbers || numbersOnly" class="change-list__whitespace">
                    <input v-model="numbersOnly" type="checkbox" />只看数字改动
                </label>
                <label v-if="numbersOnly" class="change-list__filter">数值变化
                    <select v-model="numberDirection" aria-label="数值变化">
                        <option value="all">全部数字改动</option>
                        <option v-for="(label, direction) in comparisonNumberDirectionLabels" :key="direction" :value="direction">{{ label }}</option>
                    </select>
                </label>
                <div v-if="numbersOnly" class="change-list__classification">
                    <label class="change-list__filter">最小变化量
                        <input v-model.trim="minimumDelta" type="text" inputmode="decimal" maxlength="32" placeholder="按绝对值"
                            aria-label="最小变化量" :aria-invalid="invalidDelta ? 'true' : undefined">
                    </label>
                    <label class="change-list__filter">单位
                        <select v-model="deltaUnit" aria-label="变化量单位">
                            <option v-for="(label, value) in comparisonDeltaUnitLabels" :key="value" :value="value">{{ label }}</option>
                        </select>
                    </label>
                    <span v-if="invalidDelta" class="change-list__error" role="alert">请输入非负数；当前未应用变化量条件。</span>
                </div>
                <label v-if="changes.length" class="change-list__filter">核对状态
                    <select v-model="reviewState" aria-label="核对状态" :disabled="!reviewReady">
                        <option value="all">全部状态</option>
                        <option value="pending">未核对</option>
                        <option value="reviewed">已核对</option>
                    </select>
                </label>
                <WordComparisonFilterPresets :criteria="presetCriteria" :review-ready="reviewReady" @apply="applyPreset" />
            </div>
            <template v-if="changes.length">
                <div class="change-list__summary">
                    <span v-if="reviewLoading" role="status">正在读取核对记录…</span>
                    <span v-else-if="reviewBatchPending" role="status">正在保存批量核对…</span>
                    <span v-else-if="reviewReady" role="status">已核对 {{ reviewed.size }} / {{ changes.length }} 处</span>
                    <button v-if="reviewReady && !batchMode" type="button" :disabled="!canContinue" @click="emit('continue')">下一处未核对</button>
                    <button type="button" :aria-expanded="batchMode" :aria-controls="batchId"
                        :disabled="reviewBatchPending || (!batchMode && !filtered.length)" @click="toggleBatch">{{ batchMode ? '退出多选' : (reviewReady ? '批量核对' : '多选导出') }}</button>
                </div>
                <div v-if="reviewError" class="change-list__review-error">
                    <p role="alert">{{ reviewError }}</p>
                    <button type="button" :disabled="reviewLoading || reviewBatchPending || reviewPending.size > 0" @click="emit('reload-review')">重新读取记录</button>
                </div>
            </template>
            <div class="change-list__summary">
                <span aria-live="polite">匹配 {{ filtered.length }} / {{ changes.length }} 处</span>
                <button v-if="hasFilters"
                    type="button" @click="emit('clear-filters')">清除筛选</button>
            </div>
            <div v-show="openPanel === 'export'" :id="exportId" class="change-list__export" role="group" aria-label="差异导出与导入">
                <button type="button" :disabled="!exportItems.length" title="导出为 CSV"
                    @click="submitExport('export')">导出清单（{{ exportItems.length }}）</button>
                <button type="button" :disabled="!exportItems.length" @click="submitExport('copy-summary')">复制摘要</button>
                <button v-if="exportBusy" type="button" @click="emit('cancel-report')">取消生成</button>
                <template v-else>
                    <button type="button" :disabled="!exportItems.length" title="导出为离线 HTML 报告" @click="submitExport('export-report')">离线报告</button>
                    <button type="button" :disabled="!exportItems.length" @click="submitExport('preview-report')">预览报告</button>
                    <button type="button" :disabled="!exportItems.length" title="导出带筛选和离线结论的 XLSX" @click="submitExport('export-workbook')">Excel 核对表</button>
                </template>
                <button type="button" :disabled="!changes.length" @click="emit('import-workbook')">导入核对表</button>
                <label v-if="batchMode" class="change-list__note-choice"><input v-model="selectedOnly" type="checkbox" />仅导出勾选项</label>
                <label v-if="hasExportNotes" class="change-list__note-choice"><input v-model="includeNotes" type="checkbox" />导出时包含个人备注</label>
                <label v-if="hasTextContext" class="change-list__note-choice"><input v-model="includeContext" type="checkbox" />HTML 报告包含文字前后文</label>
            </div>
            <div v-show="batchMode" :id="batchId" class="change-list__batch" role="group" aria-label="批量核对选项">
                <div class="change-list__batch-row">
                    <label class="change-list__batch-label">
                        <input type="checkbox" :checked="pageSelected" :indeterminate.prop="pageMixed" :disabled="reviewBatchPending || !visible.length"
                            @change="selectEntries(visible, $event.target.checked)" />
                        选中本页
                    </label>
                    <span aria-live="polite">已选 {{ selectedIds.length }} 处</span>
                    <button v-if="pages > 1" type="button" :disabled="reviewBatchPending || selectedIds.length === filtered.length"
                        @click="selectEntries(filtered, true)">全选匹配</button>
                </div>
                <div class="change-list__batch-row">
                    <button type="button" aria-label="批量标为已核对" :disabled="batchBlocked || !canBatchReview" @click="submitBatch(true)">标为已核对</button>
                    <button type="button" aria-label="批量取消核对" :disabled="batchBlocked || !canBatchUnreview" @click="submitBatch(false)">取消核对</button>
                    <button type="button" :disabled="reviewBatchPending || !selectedIds.length" @click="batchSelection.clear()">清空勾选</button>
                </div>
            </div>
        </div>
        <ol v-if="filtered.length" ref="results" class="change-list__items" aria-label="差异项">
            <li v-for="item in visible" :key="item.id">
                <div class="change-list__item-line">
                    <label v-if="batchMode" class="change-list__batch-item">
                        <input type="checkbox" :aria-label="`勾选差异 #${ordinals.get(item.id)}`" :checked="batchSelection.has(item.id)"
                            :disabled="reviewBatchPending" @change="selectEntries([item], $event.target.checked)" />
                    </label>
                    <button type="button" class="change-list__item" :class="{ 'is-selected': item.id === selected }"
                        :data-change-key="item.id" :tabindex="tabEntry?.id === item.id ? 0 : -1"
                        :aria-keyshortcuts="isLocatableChange(item) ? 'ArrowUp ArrowDown Home End' : undefined"
                        :aria-current="item.id === selected ? 'true' : undefined" :aria-disabled="!ready || busy || !isLocatableChange(item)"
                        @focus="focusKey = item.id" @click="choose(item)" @keydown="onItemKey($event, item)">
                        <span class="change-list__location" :title="comparisonScopeText(item)"><span class="change-list__ordinal">#{{ ordinals.get(item.id) }}</span>
                            <ComparisonKeywordMark :text="labels[item.type]" :summary-terms="summaryTerms" />
                            <span v-if="comparisonOperation(item) !== 'unknown'" class="change-list__operation">{{ operationLabels[comparisonOperation(item)] }}</span>
                            <span v-if="hasNumberChange(item)" class="change-list__operation">{{ comparisonNumberDirectionLabel(item) }}</span>
                            <span v-if="item.numberDelta" class="change-list__operation">变化量 {{ item.numberDelta }}</span>
                            · <ComparisonKeywordMark :text="item.label" :summary-terms="summaryTerms" /></span>
                        <span v-if="expandedNumbers(item)" class="change-list__numbers" aria-label="完整数字改动">
                            <span>数字</span>
                            <del v-if="item.originalNumbers"><ComparisonKeywordMark :text="item.originalNumbers" :summary-terms="summaryTerms" /></del>
                            <span v-if="item.originalNumbers && item.revisedNumbers" aria-label="改为">→</span>
                            <ins v-if="item.revisedNumbers"><ComparisonKeywordMark :text="item.revisedNumbers" :summary-terms="summaryTerms" /></ins>
                        </span>
                        <span v-if="describeSettings(item)" class="change-list__excerpt change-list__format">
                            <span v-if="item.before || originalHit(item)">原稿 <ComparisonKeywordMark :text="item.before" :summary-terms="summaryTerms" :hit-terms="hitTerms" :hit="originalHit(item)" /></span>
                            <span v-if="item.after || revisedHit(item)">新版 <ComparisonKeywordMark :text="item.after" :summary-terms="summaryTerms" :hit-terms="hitTerms" :hit="revisedHit(item)" /></span>
                        </span>
                        <span v-else-if="item.before || item.after || originalHit(item) || revisedHit(item)" class="change-list__excerpt">
                            <del v-if="item.before || originalHit(item)"><ComparisonKeywordMark :text="item.before" :summary-terms="summaryTerms" :hit-terms="hitTerms" :hit="originalHit(item)" /></del>
                            <span v-if="(item.before || originalHit(item)) && (item.after || revisedHit(item))" aria-label="改为"> → </span>
                            <ins v-if="item.after || revisedHit(item)"><ComparisonKeywordMark :text="item.after" :summary-terms="summaryTerms" :hit-terms="hitTerms" :hit="revisedHit(item)" /></ins>
                        </span>
                    </button>
                </div>
                <p v-if="searchSide === 'notes'" class="change-list__note-hit">
                    <strong>个人备注</strong>
                    <ComparisonKeywordMark :text="comparisonNoteExcerpt(notes.get(item.id)?.text, hitTerms)" :summary-terms="hitTerms" />
                </p>
                <div class="change-list__review-action">
                    <button v-if="item.textContext === 'available'" type="button" :aria-label="`查看前后文 #${ordinals.get(item.id)}`"
                        @click="emit('text-context', item)">前后文</button>
                    <button type="button" :aria-label="`个人备注 #${ordinals.get(item.id)}`"
                        @click="emit('note', item)">{{ notes.has(item.id) ? '查看备注' : '备注' }}</button>
                    <button v-if="isLocatableChange(item)" type="button" :aria-label="`差异链接 #${ordinals.get(item.id)}`"
                        @click="emit('difference-link', item)">链接</button>
                    <button v-if="item.originalImageKind || item.revisedImageKind" type="button"
                        :aria-label="`图片对照 ${item.label}`" @click="emit('image', item)">图片对照</button>
                    <button v-if="item.tablePreview" type="button"
                        :aria-label="`${tablePreviewLabel(item)} ${item.label}`" @click="emit('table', item)">{{ tablePreviewLabel(item) }}</button>
                    <button v-if="reviewReady && !batchMode" type="button" :aria-pressed="reviewed.has(item.id)" :disabled="reviewLoading || reviewBatchPending || reviewPending.has(item.id)"
                        :aria-label="`${reviewed.has(item.id) ? '取消核对' : '标为已核对'} ${item.label}`" @click="emit('review', item.id)">
                        {{ reviewPending.has(item.id) ? '保存中…' : (reviewed.has(item.id) ? '✓ 已核对' : '标为已核对') }}
                    </button>
                </div>
            </li>
        </ol>
        <div v-else-if="searchError" class="change-list__review-error">
            <p role="alert">{{ searchError }}</p>
            <button type="button" @click="emit('retry-search')">重新搜索</button>
        </div>
        <p v-else class="change-list__empty" role="status">{{ searchPending ? '正在搜索改动…' : emptyMessage }}</p>
        <nav v-if="pages > 1" class="change-list__pages" aria-label="差异清单分页">
            <button type="button" :disabled="page === 0" @click="displayPage(page - 1)">上一页</button>
            <span>{{ page + 1 }} / {{ pages }}</span>
            <button type="button" :disabled="page + 1 >= pages" @click="displayPage(page + 1)">下一页</button>
        </nav>
    </aside>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, useId, watch } from 'vue';
import { comparisonChangeLabels, comparisonChangeScopes, comparisonOperation, comparisonOperationLabels, comparisonScopeLabels,
    comparisonScopeText, hasNumberChange, isLocatableChange } from '@/utils/comparisonChanges.js';
import { comparisonNoteExcerpt, comparisonSearchLabels, comparisonSummaryTerms } from '@/utils/comparisonChangeSearch.js';
import { comparisonDeltaThreshold, comparisonDeltaUnitLabels, comparisonNumberDirectionLabel,
    comparisonNumberDirectionLabels } from '@/utils/comparisonNumberDirection.js';
import ComparisonKeywordMark from './ComparisonKeywordMark.vue';
import WordComparisonFilterPresets from './WordComparisonFilterPresets.vue';

/** 清单按变化类型筛选，分页限制一次挂载的按钮数。@author WangYunL */
const props = defineProps({
    changes: { type: Array, required: true }, searched: { type: Array, required: true }, filtered: { type: Array, required: true },
    scopeOptions: { type: Array, required: true }, operationOptions: { type: Array, required: true },
    notes: { type: Map, required: true }, canExportNotes: Boolean, exportBusy: Boolean,
    chapterTitle: String, chapterKey: String, repeatedCount: Number,
    searchHits: Map, searchError: String, searchPending: Boolean,
    ordinals: { type: Map, required: true }, selected: String, ready: Boolean, busy: Boolean,
    reviewed: { type: Set, required: true }, reviewPending: { type: Set, required: true },
    reviewReady: Boolean, reviewLoading: Boolean, reviewError: String, canContinue: Boolean, reviewBatchPending: Boolean
});
const emit = defineEmits(['select', 'close', 'export', 'export-report', 'preview-report', 'review', 'review-batch', 'reload-review', 'continue', 'image',
    'table', 'clear-filters', 'note', 'text-context', 'cancel-report', 'clear-chapter', 'clear-repeated', 'difference-link', 'retry-search', 'export-workbook', 'import-workbook',
    'copy-summary']);
const filter = defineModel('category', { type: String, default: 'all' });
const operation = defineModel('operation', { type: String, default: 'all' });
const scope = defineModel('scope', { type: String, default: 'all' });
const search = defineModel('query', { type: String, default: '' });
const searchSide = defineModel('searchSide', { type: String, default: 'summary' });
const reviewState = defineModel('reviewState', { type: String, default: 'all' });
const includeNotes = defineModel('includeNotes', { type: Boolean, default: false });
const hideWhitespace = defineModel('hideWhitespace', { type: Boolean, default: false });
const numbersOnly = defineModel('numbersOnly', { type: Boolean, default: false });
const numberDirection = defineModel('numberDirection', { type: String, default: 'all' });
const minimumDelta = defineModel('minimumDelta', { type: String, default: '' });
const deltaUnit = defineModel('deltaUnit', { type: String, default: 'plain' });
const invalidDelta = computed(() => Boolean(minimumDelta.value && !comparisonDeltaThreshold(minimumDelta.value)));
const presetCriteria = computed(() => ({ category: filter.value, operation: operation.value, scope: scope.value,
    reviewState: reviewState.value, hideWhitespace: hideWhitespace.value, numbersOnly: numbersOnly.value, numberDirection: numberDirection.value,
    minimumDelta: minimumDelta.value, deltaUnit: deltaUnit.value }));
const page = ref(0);
const results = ref(null);
const focusKey = ref('');
const pageSize = 40;
const hasWhitespace = computed(() => props.changes.some(item => item.whitespaceOnly === 'true'));
const hasNumbers = computed(() => props.changes.some(hasNumberChange));
/** 仅在能补全数字时另起一行，完整数字已在原摘要中时直接阅读摘要。@author WangYunL */
const expandedNumbers = item => hasNumberChange(item)
    && ((item.originalNumbers || '') !== (item.before || '') || (item.revisedNumbers || '') !== (item.after || ''));
const batchMode = ref(false);
const selectedOnly = ref(false);
const includeContext = ref(false);
const batchId = 'change-batch-' + useId();
const searchId = 'change-search-' + useId();
const filtersId = useId();
const exportId = useId();
const openPanel = ref('');
const searchLabels = comparisonSearchLabels;
/** 备注搜索的空关键词列出所有已备注条目。@author WangYunL */
const searchPlaceholder = computed(() => ({
    summary: '关键词用空格分隔，词组加双引号', notes: '多词用空格分隔，留空显示所有备注'
})[searchSide.value] || '关键词用空格分隔，词组加双引号');
const hitTerms = computed(() => comparisonSummaryTerms(search.value));
const summaryTerms = computed(() => searchSide.value === 'summary' ? hitTerms.value : undefined);
const originalHit = item => props.searchHits?.get(item.id)?.original;
const revisedHit = item => props.searchHits?.get(item.id)?.revised;
const batchSelection = reactive(new Set());
const labels = comparisonChangeLabels;
const types = Object.entries(labels).map(([key, label]) => ({ key, label }));
const scopeLabels = comparisonScopeLabels;
const operationLabels = comparisonOperationLabels;
/** 统计当前其他筛选下可切换的各类条目数。@author WangYunL */
const operationCounts = computed(() => {
    const result = Object.fromEntries(Object.keys(operationLabels).map(key => [key, 0]));
    for (const item of props.operationOptions) result[comparisonOperation(item)]++;
    return result;
});
const operationKeys = computed(() => Object.keys(operationLabels).filter(key => key !== 'unknown'
    || operation.value === key || operationCounts.value[key]));
const scopeCounts = computed(() => {
    const result = Object.fromEntries(Object.keys(scopeLabels).map(key => [key, 0]));
    for (const item of props.scopeOptions) {
        for (const key of comparisonChangeScopes(item)) result[key]++;
    }
    return result;
});
const scopeKeys = computed(() => Object.keys(scopeLabels).filter(key => key !== 'unknown' || scope.value === key || scopeCounts.value[key]));
const counts = computed(() => {
    const result = Object.fromEntries(types.map(type => [type.key, 0]));
    for (const change of props.searched) if (Object.hasOwn(result, change.type)) result[change.type]++;
    return result;
});
const pages = computed(() => Math.ceil(props.filtered.length / pageSize));
const visible = computed(() => props.filtered.slice(page.value * pageSize, (page.value + 1) * pageSize));
const navigable = computed(() => props.filtered.filter(isLocatableChange));
const tabEntry = computed(() => {
    const candidates = visible.value.filter(isLocatableChange);
    return candidates.find(item => item.id === focusKey.value) || candidates.find(item => item.id === props.selected) || candidates[0];
});
const selectedItems = computed(() => props.filtered.filter(item => batchSelection.has(item.id)));
const selectedIds = computed(() => selectedItems.value.map(item => item.id));
const exportItems = computed(() => selectedOnly.value ? selectedItems.value : props.filtered);
const hasExportNotes = computed(() => props.canExportNotes && exportItems.value.some(item => props.notes.has(item.id)));
const hasTextContext = computed(() => exportItems.value.some(item => item.textContext === 'available'));
const pageSelected = computed(() => Boolean(visible.value.length && visible.value.every(item => batchSelection.has(item.id))));
const pageMixed = computed(() => !pageSelected.value && visible.value.some(item => batchSelection.has(item.id)));
const batchBlocked = computed(() => !props.reviewReady || props.reviewLoading || props.reviewBatchPending || props.reviewPending.size > 0);
const canBatchReview = computed(() => selectedIds.value.some(id => !props.reviewed.has(id)));
const canBatchUnreview = computed(() => selectedIds.value.some(id => props.reviewed.has(id)));
const hasFilters = computed(() => Boolean(search.value || searchSide.value !== 'summary' || filter.value !== 'all' || operation.value !== 'all'
    || scope.value !== 'all' || reviewState.value !== 'all' || hideWhitespace.value || numbersOnly.value || props.chapterTitle || props.repeatedCount));
const emptyMessage = computed(() => hasFilters.value ? '没有匹配的差异，可调整条件或清除筛选。' : '未发现可显示的差异。');
/** 表格内的文字继续保留原差异类型，同时提供单元格对照。@author WangYunL */
function tablePreviewLabel(item) {
    if (item.type === 'text') return '单元格对照';
    return item.type === 'table-layout' ? '版式对照' : '结构对照';
}
// 设置、批注和段落移动显示两侧的实际情况，使用说明样式。@author WangYunL
/** 域代码、内容控件与其他设置差异沿用两侧属性说明。@author WangYunL */
const describeSettings = item => ['format', 'table-layout', 'page-layout', 'hyperlink', 'numbering', 'comment',
    'paragraph-move', 'field-code', 'content-control'].includes(item.type);

/** 展开操作区不改变当前筛选、导出选项和勾选结果。@author WangYunL */
function togglePanel(panel) {
    openPanel.value = openPanel.value === panel ? '' : panel;
}

/** 只替换可复用的筛选维度，当前搜索与章节继续生效。@author WangYunL */
function applyPreset(criteria) {
    filter.value = criteria.category;
    operation.value = criteria.operation;
    scope.value = criteria.scope;
    reviewState.value = criteria.reviewState;
    hideWhitespace.value = criteria.hideWhitespace;
    numbersOnly.value = criteria.numbersOnly;
    numberDirection.value = criteria.numberDirection;
    minimumDelta.value = criteria.minimumDelta;
    deltaUnit.value = criteria.deltaUnit;
}

/** 选择范围独立于定位条目，翻页保留勾选，改变筛选条件时重新选择。@author WangYunL */
function toggleBatch() {
    batchMode.value = !batchMode.value;
    selectedOnly.value = false;
    batchSelection.clear();
}

/** 以当前勾选和附带选项作为本次导出范围。@author WangYunL */
function submitExport(event) {
    if (!exportItems.value.length) return;
    emit(event, {
        items: exportItems.value, selectedOnly: selectedOnly.value,
        notes: hasExportNotes.value && includeNotes.value,
        context: hasTextContext.value && includeContext.value
    });
}

function selectEntries(entries, checked) {
    for (const entry of entries) {
        if (checked) batchSelection.add(entry.id);
        else batchSelection.delete(entry.id);
    }
}

function submitBatch(checked) {
    if (!batchBlocked.value && selectedIds.value.length) {
        emit('review-batch', { changeIds: selectedIds.value, reviewed: checked });
    }
}

/** 搜索与分类改变只重置清单页码，不移动 Word 画布。@author WangYunL */
function displayPage(index) {
    page.value = index;
    if (results.value) results.value.scrollTop = 0;
}

function choose(item) {
    if (props.ready && !props.busy && isLocatableChange(item)) emit('select', item);
}

/** 焦点可跨页浏览筛选结果，只有激活差异按钮时才定位两侧 Word。@author WangYunL */
async function focusDifference(item) {
    if (!item) return;
    const position = props.filtered.findIndex(change => change.id === item.id);
    if (position < 0) return;
    const origin = document.activeElement;
    focusKey.value = item.id;
    const targetPage = Math.floor(position / pageSize);
    if (page.value !== targetPage) displayPage(targetPage);
    await nextTick();
    if (focusKey.value !== item.id || (document.activeElement !== origin && document.activeElement !== document.body)) return;
    const container = results.value;
    const button = Array.from(container?.querySelectorAll('.change-list__item') || []).find(el => el.dataset.changeKey === item.id);
    if (!button) return;
    button.focus({ preventScroll: true });
    keepVisible(container, button);
}

function focusCurrent() {
    const target = navigable.value.find(item => item.id === props.selected) || tabEntry.value || navigable.value[0];
    void focusDifference(target);
}

function onItemKey(event, item) {
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.isComposing) return;
    if (!['ArrowUp', 'ArrowDown', 'Home', 'End'].includes(event.key)) return;
    event.preventDefault();
    if (props.busy) return;
    const items = navigable.value;
    const index = items.indexOf(item);
    if (index < 0) return;
    const positions = { ArrowUp: index - 1, ArrowDown: index + 1, Home: 0, End: items.length - 1 };
    void focusDifference(items[positions[event.key]]);
}
watch([filter, operation, scope, search, searchSide, reviewState, hideWhitespace, numbersOnly, numberDirection, minimumDelta,
    deltaUnit, () => props.chapterKey, () => props.changes], () => {
    batchSelection.clear();
    focusKey.value = '';
    displayPage(0);
});
watch(() => props.filtered, entries => {
    if (!batchSelection.size) return;
    const matched = new Set(entries.map(item => item.id));
    for (const id of batchSelection) if (!matched.has(id)) batchSelection.delete(id);
});
watch(pages, value => {
    const last = Math.max(0, value - 1);
    if (page.value > last) displayPage(last);
});

/** 仅滚动差异清单，让当前行可见并保留两份 Word 画布的定位。@author WangYunL */
async function revealSelected() {
    const selected = props.selected;
    if (!selected) return;
    const index = props.filtered.findIndex(change => change.id === selected);
    if (index < 0) return;
    if (results.value?.contains(document.activeElement) && document.activeElement?.matches('.change-list__item')) {
        await focusDifference(props.filtered[index]);
        return;
    }
    const targetPage = Math.floor(index / pageSize);
    if (page.value !== targetPage) displayPage(targetPage);
    await nextTick();
    const container = results.value;
    const current = container?.querySelector('[aria-current="true"]');
    if (!current || !container.clientHeight || selected !== props.selected) return;
    keepVisible(container, current);
}

function keepVisible(container, current) {
    if (!container.clientHeight) return;
    const above = current.getBoundingClientRect().top - container.getBoundingClientRect().top;
    const below = above + current.offsetHeight - container.clientHeight;
    if (above < 0) container.scrollTop += above;
    else if (below > 0) container.scrollTop += Math.min(below, above);
}
onMounted(revealSelected);
defineExpose({ revealSelected });
</script>

<style scoped>
.change-list__note-hit { margin: 4px 0; color: var(--office-muted); font-size: 12px; overflow-wrap: anywhere; white-space: pre-wrap; }
.change-list__note-hit strong { margin-inline-end: 7px; color: var(--office-ink); }
/* 清单自身滚动，展开或翻页不会改变两个 Word 当前的位置。@author WangYunL */
.change-list { display: flex; flex-direction: column; min-width: 0; min-height: 0; overflow: hidden; border-inline-end: 1px solid var(--office-line); background: var(--office-surface); }
.change-list__heading, .change-list__filter, .change-list__pages, .change-list__summary, .change-list__export { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 12px; flex-shrink: 0; }
.change-list__heading { font-size: 14px; flex-wrap: wrap; }
.change-list__actions { display: flex; flex-wrap: wrap; gap: 4px 6px; padding: 0 12px 4px; flex-shrink: 0; font-size: 12px; }
.change-list__actions button[aria-expanded=true] { color: var(--office-accent); border-color: var(--office-accent); }
.change-list__controls { min-height: 0; max-height: 45%; overflow-y: auto; overscroll-behavior: contain; }
.change-list__item[aria-disabled=true] { opacity: .55; cursor: default; }
.change-list__item:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.change-list__filter, .change-list__pages { color: var(--office-muted); font-size: 12px; }
.change-list__filter :is(select, input) { flex: 1; min-width: 0; }
.change-list__classification { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; padding: 4px 12px; flex-shrink: 0; }
.change-list__classification .change-list__filter { display: grid; grid-template-columns: minmax(0, 1fr); gap: 4px; padding: 0; }
.change-list__error { grid-column: 1 / -1; color: var(--el-color-danger); font-size: 12px; }
.change-list__search { display: grid; gap: 5px; padding: 4px 12px; color: var(--office-muted); font-size: 12px; flex-shrink: 0; }
.change-list__search-row { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 6px; }
.change-list__search input { width: 100%; min-width: 0; }
.change-list__summary, .change-list__export { color: var(--office-muted); font-size: 12px; padding-block: 4px; }
.change-list__export { border-bottom: 1px solid var(--office-line); padding-bottom: 9px; flex-wrap: wrap; }
.change-list__note-choice { display: flex; flex-basis: 100%; align-items: center; gap: 4px; }
.change-list__whitespace { display: flex; align-items: center; gap: 5px; padding: 4px 12px; color: var(--office-muted); font-size: 12px; }
.change-list__chapter { display: flex; align-items: baseline; justify-content: space-between; gap: 6px; padding: 4px 12px; color: var(--office-accent); overflow-wrap: anywhere; }
.change-list__chapter button { flex: none; }
.change-list__summary { flex-wrap: wrap; }
.change-list__batch { flex-shrink: 0; padding: 6px 12px; border-bottom: 1px solid var(--office-line); }
.change-list__batch-row, .change-list__batch-label { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
.change-list__batch-row + .change-list__batch-row { margin-top: 5px; }
.change-list__batch-label { white-space: nowrap; }
.change-list__batch-row { color: var(--office-muted); font-size: 12px; }
.change-list__item-line { display: flex; border-top: 1px solid var(--office-line); }
.change-list__batch-item { padding: 10px 0 0 8px; }
.change-list input[type="checkbox"] { accent-color: var(--office-accent); margin: 2px; }
.change-list button, .change-list select, .change-list input { border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: inherit; padding: 5px 8px; font: inherit; }
.change-list .change-list__export button { color: var(--office-accent); border-color: var(--office-accent); }
.change-list__export button:hover:not(:disabled) { background: var(--office-accent-soft); }
.change-list button:not(:disabled) { cursor: pointer; }
.change-list button:disabled { opacity: .5; }
.change-list button:focus-visible, .change-list select:focus-visible, .change-list input:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.change-list__items { flex: 1 1 0; list-style: none; margin: 0; padding: 0; overflow-y: auto; overscroll-behavior: contain; min-height: 0; }
.change-list .change-list__item { display: grid; flex: 1; min-width: 0; gap: 4px; padding: 10px 12px; border: 0; border-radius: 0; line-height: 1.5; text-align: start; overflow-wrap: anywhere; }
.change-list__item:hover:not(:disabled), .change-list__item.is-selected { background: var(--office-accent-soft); }
.change-list__item.is-selected { box-shadow: inset 3px 0 var(--office-accent); }
.change-list__location { color: var(--office-ink); font-size: 13px; font-weight: 600; }
.change-list__operation { margin-inline-start: 5px; color: var(--office-muted); font-size: 12px; font-weight: 400; }
.change-list__numbers { display: flex; flex-wrap: wrap; align-items: baseline; gap: 5px; color: var(--office-muted); font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.change-list__numbers del { color: var(--office-error); }
.change-list__numbers ins { color: var(--office-success); }
.change-list__ordinal { color: var(--office-muted); margin-inline-end: 4px; font-variant-numeric: tabular-nums; }
.change-list__excerpt, .change-list__empty { color: var(--office-muted); font-size: 13px; }
.change-list__excerpt del, .change-list__excerpt ins { unicode-bidi: isolate; }
.change-list__format { display: grid; gap: 2px; }
.change-list__empty { margin: 12px; }
.change-list__pages { margin-top: auto; border-top: 1px solid var(--office-line); }
.change-list__review-action { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 5px; padding: 0 12px 8px; color: var(--office-muted); font-size: 12px; }
.change-list__review-action button[aria-pressed=true] { color: var(--office-success); }
.change-list__review-error { padding: 6px 12px; color: var(--office-error); font-size: 12px; flex-shrink: 0; }
.change-list__review-error p { margin: 0 0 6px; }
@media (max-width: 760px) {
    .change-list { border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
    /* 竖排清单较矮，限制选项区高度以保留条目阅读空间。@author WangYunL */
    .change-list__controls { max-height: 32%; }
    .change-list__heading, .change-list__filter, .change-list__pages { padding-block: 4px; }
}
</style>
