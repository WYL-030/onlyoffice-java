<template>
    <section class="marked-space" aria-label="原位标记与差异导航">
        <div class="marked-tools">
            <button type="button" :aria-expanded="showList" :disabled="!manifest" @click="showList = !showList">
                差异清单<span v-if="manifest">（{{ changes.length }}）</span>
            </button>
            <div class="marked-tools__step" role="group" aria-label="差异定位">
                <button type="button" :disabled="!canNavigate || !previousChange" title="上一处（Alt+↑）" aria-keyshortcuts="Alt+ArrowUp" @click="locate(previousChange)">上一处</button>
                <span aria-live="polite">{{ positionLabel }}</span>
                <button type="button" :disabled="!canNavigate || !nextChange" title="下一处（Alt+↓）" aria-keyshortcuts="Alt+ArrowDown" @click="locate(nextChange)">下一处</button>
                <button ref="jumpToggle" type="button" :disabled="!changes.length" :aria-expanded="jumpOpen"
                    :aria-controls="jumpId" @click="toggleJump">跳到序号</button>
                <button v-if="reviewReady && (currentPending || markingAndContinuing)" type="button"
                    :disabled="!canMarkAndContinue" :title="'核对原序号 #' + ordinals.get(selected)"
                    @click="markAndContinue">{{ markingAndContinuing ? '正在保存核对…' : '核对并继续' }}</button>
                <button v-if="changes.length" ref="reviewKeys" type="button" :aria-expanded="showReviewKeys"
                    :aria-controls="reviewKeysId" aria-keyshortcuts="Alt+ArrowUp Alt+ArrowDown Control+Enter Meta+Enter"
                    @click="showReviewKeys = !showReviewKeys">键盘核对</button>
            </div>
            <WordPairPageActions v-if="canJumpPage" :stepper="pageStepper" :disabled="busy || zoomBusy || finding > 0"
                label="标记稿快速翻页" @navigate="navigatePages($event, true)" @move-history="moveThroughPageHistory">
                <button ref="pageToggle" type="button" :aria-expanded="pageOpen"
                    :aria-controls="pageId" @click="togglePage">跳到页码</button>
            </WordPairPageActions>
            <div v-if="visitedChanges.length > 1" class="marked-tools__step" role="group" aria-label="差异浏览历史">
                <button type="button" aria-label="返回已访问差异" :title="previousVisit ? '返回原序号 #' + ordinals.get(previousVisit.id) : undefined"
                    :disabled="!canNavigate || !previousVisit" @click="goToVisit(-1)">返回</button>
                <button type="button" aria-label="前进到已访问差异" :title="nextVisit ? '前进到原序号 #' + ordinals.get(nextVisit.id) : undefined"
                    :disabled="!canNavigate || !nextVisit" @click="goToVisit(1)">前进</button>
            </div>
            <label class="marked-tools__link"><input v-model="linked" type="checkbox"
                :disabled="!ready || (!bookmarks.original.length && !(pageLimits.original && pageLimits.revised))">滚动联动</label>
            <label class="marked-tools__mode">对齐方式
                <select v-model="syncMode" :disabled="busy" aria-label="滚动联动对齐方式">
                    <option value="scroll">同步滚动</option>
                    <option value="page">按页同步</option>
                    <option value="content">按内容联动</option>
                </select>
            </label>
            <label class="marked-tools__mode" :title="ready && !zoomReady ? '可在两侧 Word 状态栏分别缩放' : undefined">双栏缩放
                <select :value="zoomMode" :disabled="!zoomReady || busy || zoomBusy || finding > 0" aria-label="双栏缩放" @change="applyZoom($event.target.value)">
                    <option value="independent">各侧独立</option>
                    <option value="width">适合页宽</option>
                    <option value="page">适合整页</option>
                    <option v-for="preset in displayedZoomPresets" :key="preset" :value="preset">{{ preset }}%</option>
                </select>
            </label>
            <button ref="findToggle" type="button" :aria-expanded="showFind" :aria-controls="findId"
                :disabled="!findReady && !showFind" :title="ready && !findReady ? '也可以在两侧 Word 中分别使用 Ctrl+F' : undefined"
                @click="toggleFind">查找两栏</button>
            <button v-if="hasOutline || changes.length" type="button" @click="outlineDialog.show()">{{ hasOutline ? '章节大纲' : '核对进度' }}</button>
            <button v-if="repeatedGroups.length" type="button" @click="showRepeated = true">重复文字改动（{{ repeatedGroups.length }}）</button>
            <span v-if="linked" class="marked-tools__hint">{{ scrollHint }}</span>
            <span v-if="hasFormatting" class="marked-tools__format">黄色底纹 · 格式</span>
            <span v-if="info" class="marked-tools__info" role="status">{{ info }}</span>
            <span v-if="pageNotice" class="marked-jump__notice" role="status">{{ pageNotice }}</span>
            <p v-show="showReviewKeys" :id="reviewKeysId" class="marked-tools__shortcut">
                焦点停在“键盘核对”时，Alt + ↑ / ↓ 定位差异，Ctrl + Enter（Mac 上用 ⌘ + Enter）核对并继续。
            </p>
            <button v-if="linkedChange && triedLink === linkedChange && !busy" type="button" :disabled="!canNavigate"
                @click="locateLinkedChange(linkedChange, true, true)">重试链接定位</button>
            <button v-if="bridgeIssue" type="button" @click="emit('refresh')">重试定位</button>
            <form v-show="jumpOpen && changes.length" :id="jumpId" class="marked-jump" aria-label="按原序号定位"
                @submit.prevent="jumpToOrdinal()" @keydown.esc="onJumpEscape">
                <label :for="jumpId + '-number'">原序号</label>
                <input :id="jumpId + '-number'" ref="jumpInput" v-model.trim="jumpValue" type="text" inputmode="numeric"
                    maxlength="12" :aria-invalid="jumpAttempted && !jumpTarget ? 'true' : undefined"
                    :aria-describedby="jumpId + '-range'" @input="jumpAttempted = false" />
                <span :id="jumpId + '-range'" class="marked-tools__hint">1–{{ changes.length }}</span>
                <button type="submit" :disabled="!canNavigate">定位</button>
                <button v-if="jumpAttempted && jumpFilteredOut" type="button" :disabled="!canNavigate" @click="jumpToOrdinal(true)">
                    清除筛选并定位
                </button>
                <span v-if="jumpNotice" class="marked-jump__notice" role="status">{{ jumpNotice }}</span>
            </form>
            <form v-if="pageOpen && canJumpPage" :id="pageId" class="marked-jump" aria-label="按页码跳转"
                @submit.prevent="jumpPages" @keydown.esc.stop="closePage">
                <label v-for="side in sides" :key="side.key" class="marked-page-field">
                    {{ side.label }}页码
                    <input v-model.trim="pageValues[side.key]" type="text" inputmode="numeric" maxlength="8"
                        :disabled="!pageLimits[side.key] || busy" :placeholder="pageLimits[side.key] ? '1–' + pageLimits[side.key] : '暂不可用'"
                        :aria-invalid="pageAttempted && invalidPage(side.key) ? 'true' : undefined"
                        :aria-describedby="pageId + '-help'" @input="pageNotice = ''" />
                </label>
                <button type="submit" :disabled="busy || zoomBusy || finding > 0">跳转</button>
                <span :id="pageId + '-help'" class="marked-tools__hint">留空的一侧保持当前位置</span>
                <WordSamePageJump v-if="!focusSide && sharedPageLimit" :max-page="sharedPageLimit" :disabled="busy || zoomBusy || finding > 0"
                    @jump="navigatePages(pageStepper.pairTargets({ originalPage: $event, revisedPage: $event }), true)" />
            </form>
            <ComparisonFindBar v-if="showFind" :id="findId" ref="findBar" :ready="findReady && !busy && !zoomBusy"
                :find="findText" :clear="clearFind" @close="closeFind" />
        </div>
        <div class="marked-layout" :class="{ 'with-list': showList, 'list-dragging': draggingList }" :style="listColumns">
            <ComparisonChangeList v-if="showList" :id="listId" ref="changeList" v-model:category="category" v-model:query="query" v-model:scope="scope"
                :changes="changes" :searched="searchedByScope" :scope-options="searchedByType" :filtered="filtered" :ordinals="ordinals" :selected="selected"
                v-model:operation="operationFilter" :operation-options="operationOptions"
                v-model:search-side="searchSide" :search-hits="searchHits" :search-pending="searchPending" :search-error="searchError" @retry-search="retrySearch"
                v-model:review-state="reviewState" :reviewed="reviewed" :review-pending="reviewPending" :review-ready="reviewReady"
                :review-loading="reviewLoading" :review-error="reviewError" :review-batch-pending="reviewBatchPending"
                v-model:include-notes="includeNotes" :notes="notes" :can-export-notes="canExportNotes"
                v-model:hide-whitespace="hideWhitespace" v-model:numbers-only="numbersOnly"
                v-model:number-direction="numberDirection"
                v-model:minimum-delta="minimumDelta" v-model:delta-unit="deltaUnit"
                :chapter-title="chapterSelection?.title" :chapter-key="chapterSelection?.key" @clear-chapter="chapterSelection = null"
                :repeated-count="activeRepeatedCount" @clear-repeated="repeatedGroup = ''"
                :export-busy="exportBusy" @cancel-report="cancelReport"
                :can-continue="canNavigate && Boolean(nextPending)"
                :ready="ready" :busy="busy || zoomBusy || finding > 0" @close="showList = false" @select="locate" @export="exportChanges" @clear-filters="clearFilters"
                @export-report="exportReport" @preview-report="exportReport($event, 'preview')"
                @export-workbook="exportReport($event, 'workbook')" @import-workbook="workbookImport.show()"
                @copy-summary="openSummaryCopy"
                @review="reviewChange" @review-batch="emit('review-batch', $event)" @reload-review="emit('reload-review')" @continue="continueReview"
                @image="openImageContext" @table="tableDialog.show($event)" @note="openNote"
                @difference-link="linkDialog.show($event, ordinals.get($event.id))"
                @text-context="openTextContext" />
            <ComparisonListWidthHandle v-if="showList" v-model="listWidth" :controls="listId" @dragging="draggingList = $event" />
            <WordComparisonSplit v-model="splitRatio" :sides="sides" :focus-side="focusSide" label="原稿与新版的原位差异标记">
                <template #heading="{ side }">
                    <h2 class="marked-heading"><strong>{{ side.label }}</strong><WordComparisonFileName class="marked-name" :label="side.label" :name="side.name" />
                        <small v-if="pageStates[side.key]" class="marked-pages">{{ pageLabel(pageStates[side.key]) }}</small>
                        <button v-if="pageStates.original && pageStates.revised" type="button" class="marked-align"
                            :aria-label="'以' + side.label + '为基准对齐'"
                            :disabled="!ready || busy || zoomBusy || finding > 0"
                            @click="alignFrom(side.key)">对齐到此侧</button>
                        <span class="marked-legend" :class="side.key">{{ side.legend }}</span>
                    </h2>
                </template>
                <template #pane="{ side }">
                    <ComparisonDocumentViewer :ref="el => viewers[side.key] = el" :server="server" :config="side.config"
                        :label="side.label" refresh-on-retry :anchors="bookmarks[side.key]" :linked="linked" :sync-mode="effectiveMode"
                        @navigation-ready="setReady(side.key, $event)" @navigation-error="setIssue(side.key, $event)"
                        @scroll-ready="scrollSupport[side.key] = $event" @viewport-change="followScroll(side.key, $event)"
                        @page-limit="pageLimits[side.key] = $event"
                        @page-state="pageStates[side.key] = $event"
                        @content-layout="contentLayout[side.key] = $event"
                        @zoom-ready="setZoomReady(side.key, $event)" @zoom-change="followZoom(side.key, $event)"
                        @find-ready="findSupport[side.key] = $event" @find-reset="findBar?.resetSide(side.key)"
                        @anchor-change="(name, page, count) => follow(side.key, name, page, count)" @refresh="emit('refresh')" @close="emit('close')" />
                </template>
            </WordComparisonSplit>
        </div>
        <ComparisonImageDialog ref="imageDialog" :snapshot-request="snapshotRequest" :comparison="comparison"
            :locate-ready="canNavigate" @locate="locate" />
        <ComparisonTableDialog ref="tableDialog" :snapshot-request="snapshotRequest" :comparison="comparison"
            :changes="changes" :locate-ready="canNavigate" @locate="locate" />
        <ComparisonReviewNoteDialog ref="noteDialog" :notes="notes" :ready="notesReady" :loading="notesLoading"
            :error="notesError" :save="saveNote" :load="loadNotes" />
        <ComparisonTextContextDialog ref="textContextDialog" :snapshot-request="snapshotRequest" :comparison="comparison"
            :locate-ready="canNavigate" :reviewed="reviewed" :review-pending="reviewPending"
            :review-ready="reviewReady" :review-loading="reviewLoading" :review-error="reviewError"
            :review-batch-pending="reviewBatchPending" :review-change="reviewChange"
            @locate="locate" @reload-review="emit('reload-review')" />
        <ComparisonOutlineDialog ref="outlineDialog" :outline="outline" :chapter-index="chapterIndex" :changes="changes"
            :reviewed="reviewed" :ready="canLocate" :review-ready="reviewReady" :review-loading="reviewLoading" :review-error="reviewError"
            @locate="locateHeading" @filter-chapter="filterChapter" @review-chapter="reviewChapter"
            @filter-differences="filterDifferenceGroup" @reload-review="emit('reload-review')" />
        <ComparisonDifferenceLinkDialog ref="linkDialog" :snapshot-request="snapshotRequest" />
        <ComparisonReportPreview ref="reportPreview" :locate-ready="canNavigate" @locate="locate" />
        <ComparisonSummaryCopyDialog ref="summaryCopy" />
        <WordRepeatedTextDialog v-model="showRepeated" :groups="repeatedGroups" @choose="filterRepeatedGroup" />
        <ComparisonWorkbookImportDialog ref="workbookImport" :snapshot-request="snapshotRequest" @applied="refreshImportedReview" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, toRef, useId, watch } from 'vue';
import { message, request } from '@/api/http.js';
import { readComparisonPosition } from '@/hooks/useComparisonPosition.js';
import { useComparisonChangedSearch } from '@/hooks/useComparisonChangedSearch.js';
import { useWordPairZoom } from '@/hooks/useWordPairZoom.js';
import { captureWordPairReadingPosition, useWordPairReadingPosition } from '@/hooks/useWordPairReadingPosition.js';
import { useWordPairPageStepper } from '@/hooks/useWordPairPageStepper.js';
import { parseWordComparisonPage, wordComparisonPageLabel as pageLabel } from '@/utils/wordComparisonPages.js';
import { buildContentScrollMap, contentScrollProgress } from '@/utils/compareContentScroll.js';
import { comparisonSummaryTerms, normalizeComparisonSearchWidth } from '@/utils/comparisonChangeSearch.js';
import { comparisonDeltaThreshold, comparisonNumberDirection, matchesComparisonDelta } from '@/utils/comparisonNumberDirection.js';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';
import ComparisonChangeList from './ComparisonChangeList.vue';
import ComparisonFindBar from './ComparisonFindBar.vue';
import ComparisonImageDialog from './ComparisonImageDialog.vue';
import ComparisonTableDialog from './ComparisonTableDialog.vue';
import ComparisonReviewNoteDialog from './ComparisonReviewNoteDialog.vue';
import ComparisonTextContextDialog from './ComparisonTextContextDialog.vue';
import ComparisonOutlineDialog from './ComparisonOutlineDialog.vue';
import ComparisonDifferenceLinkDialog from './ComparisonDifferenceLinkDialog.vue';
import ComparisonReportPreview from './ComparisonReportPreview.vue';
import ComparisonSummaryCopyDialog from './ComparisonSummaryCopyDialog.vue';
import WordRepeatedTextDialog from './WordRepeatedTextDialog.vue';
import ComparisonWorkbookImportDialog from './ComparisonWorkbookImportDialog.vue';
import WordComparisonSplit from './WordComparisonSplit.vue';
import WordComparisonFileName from './WordComparisonFileName.vue';
import WordPairPageActions from './WordPairPageActions.vue';
import WordSamePageJump from './WordSamePageJump.vue';
import ComparisonListWidthHandle from './ComparisonListWidthHandle.vue';
import { wordListSizing } from '@/utils/wordComparePreferences.js';
import { comparisonChangeOrdinals, comparisonOperation, downloadComparisonChanges, filterComparisonChanges, hasNumberChange,
    isLocatableChange } from '@/utils/comparisonChanges.js';
import { comparisonChapterKey, comparisonChapterProgress, indexComparisonChapters } from '@/utils/comparisonChapterProgress.js';
import { describeWordComparisonFilters, downloadWordComparisonReport, prepareWordComparisonReport } from '@/utils/wordComparisonReport.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { comparisonExportName } from '@/utils/comparisonExportFiles.js';

/** 只对已确认可定位的 Word 画布下发书签，左右映射使用同一份标记副本的清单。@author WangYunL */
const props = defineProps({
    data: { type: Object, required: true }, comparison: { type: Object, required: true },
    server: { type: String, required: true }, active: { type: Boolean, default: true }, focusSide: String,
    snapshotRequest: { type: Object, required: true },
    reviewed: { type: Set, default: () => new Set() },
    reviewPending: { type: Set, default: () => new Set() },
    reviewReady: Boolean, reviewLoading: Boolean, reviewError: String, reviewBatchPending: Boolean,
    reviewChange: { type: Function, required: true },
    notes: { type: Map, required: true }, notesReady: Boolean, notesLoading: Boolean, notesError: String,
    saveNote: { type: Function, required: true }, loadNotes: { type: Function, required: true },
    resumePosition: Boolean, positionError: String, linkedChange: String,
    chapterTarget: { type: Object, default: null }, readingPosition: Object
});
const emit = defineEmits(['close', 'refresh', 'review-batch', 'reload-review', 'located', 'resume-handled', 'link-handled',
    'chapter-handled', 'reading-restored']);
const splitRatio = defineModel('splitRatio', { type: Number, default: 50 });
const listWidth = defineModel('listWidth', { type: Number, default: 0 });
const listId = useId();
const draggingList = ref(false);
const listColumns = computed(() => ({
    '--marked-list-min': wordListSizing.minimum + 'px',
    '--marked-list-limit': wordListSizing.maximum + 'px',
    '--marked-list-gap': wordListSizing.divider + 'px',
    '--marked-canvas-min': (wordListSizing.canvas + wordListSizing.divider) + 'px',
    '--marked-list-width': listWidth.value ? listWidth.value + 'px' : 'clamp(210px, 20vw, 306px)'
}));
const sides = computed(() => [
    { key: 'original', label: '原稿', legend: '删除', name: props.comparison.originalName, config: props.data.originalConfig },
    { key: 'revised', label: '新版', legend: '新增', name: props.comparison.revisedName, config: props.data.revisedConfig }
]);
const manifest = computed(() => props.data.manifest);
const outline = computed(() => manifest.value?.outline || { original: [], revised: [] });
const hasOutline = computed(() => Boolean(outline.value.original?.length || outline.value.revised?.length));
const imageDialog = ref(null);
const tableDialog = ref(null);
const noteDialog = ref(null);
const textContextDialog = ref(null);
const outlineDialog = ref(null);
const linkDialog = ref(null);
const reportPreview = ref(null);
const summaryCopy = ref(null);
const workbookImport = ref(null);
const triedLink = ref('');
const includeNotes = ref(false);
const exportBusy = ref(false);
let reportTransfer;
const changes = computed(() => manifest.value?.changes || []);
const showRepeated = ref(false);
const repeatedGroup = ref('');
/** 使用服务器提供的完整片段分组，旧比较快照仍可正常打开。@author WangYunL */
const repeatedIndex = computed(() => {
    const groups = new Map();
    for (const item of changes.value) {
        const id = item.repeatedTextGroup;
        if (!id) continue;
        if (!groups.has(id)) groups.set(id, { id, before: item.before, after: item.after, count: 0 });
        groups.get(id).count++;
    }
    return groups;
});
const repeatedGroups = computed(() => [...repeatedIndex.value.values()].sort((a, b) => b.count - a.count));
const activeRepeatedCount = computed(() => repeatedIndex.value.get(repeatedGroup.value)?.count || 0);
const chapterIndex = computed(() => indexComparisonChapters(outline.value, changes.value));
const viewers = { original: null, revised: null };
const available = reactive({ original: false, revised: false });
const issues = reactive({ original: '', revised: '' });
const ready = computed(() => available.original && available.revised);
const showList = ref(false);
const linked = defineModel('linked', { type: Boolean, default: true });
const syncMode = defineModel('syncMode', { type: String, default: 'scroll' });
const zoomPreference = defineModel('zoomPreference', { type: String, default: 'independent' });
const scrollSupport = reactive({ original: false, revised: false });
const continuous = computed(() => scrollSupport.original && scrollSupport.revised);
const contentLayout = reactive({ original: [], revised: [] });
const contentScrollMap = computed(() => buildContentScrollMap(manifest.value?.anchors || [], contentLayout.original, contentLayout.revised));
/** 没有同序锚点时先沿阅读进度连续跟随，坐标就绪后自动转回按内容对齐。@author WangYunL */
const effectiveMode = computed(() => {
    if (syncMode.value === 'scroll' && !continuous.value) return 'page';
    if (syncMode.value === 'content' && continuous.value) return contentScrollMap.value ? 'anchored' : 'scroll';
    return syncMode.value;
});
const continuousMode = computed(() => ['scroll', 'anchored'].includes(effectiveMode.value));
const scrollHint = computed(() => {
    if (syncMode.value === 'page') return '跨页跟随，页内位置独立';
    if (syncMode.value === 'scroll') {
        return continuous.value ? '两侧按阅读进度同步' : (ready.value ? '当前文档服务暂用按页跟随' : '正在准备同步滚动…');
    }
    if (effectiveMode.value === 'anchored') return '按对应内容连续滚动';
    if (effectiveMode.value === 'scroll') return '暂无内容锚点，按阅读进度同步';
    return '按对应内容定位';
});
const busy = ref(false);
const finding = ref(0);
const { zoomBusy, zoomMode, zoomNotice, zoomReady, displayedZoomPresets, setZoomReady, zoomPair } =
    useWordPairZoom(viewers, ready, {
        preference: zoomPreference, active: () => props.active, blocked: () => busy.value || Boolean(finding.value),
        beforeApply: cancelFollow,
        afterApply: source => {
            if (linked.value && !props.readingPosition && !busy.value && continuousMode.value) viewers[source]?.reportCurrentPosition();
        }
    });
const findSupport = reactive({ original: false, revised: false });
const findReady = computed(() => ready.value && findSupport.original && findSupport.revised);
const showFind = ref(false);
const findBar = ref(null);
const findToggle = ref(null);
const findId = 'word-compare-find-' + useId();
const selected = ref('');
const markingAndContinuing = ref(false);
/** 使用固定焦点承接连续核对，保存期间和最后一处完成后也保留入口。@author WangYunL */
const reviewKeys = ref(null);
const reviewKeysId = useId();
const showReviewKeys = ref(false);
/** 差异访问顺序仅保留在当前的原位标记工作区。@author WangYunL */
const visitLimit = 100;
const visitedChanges = shallowRef([]);
const visitIndex = ref(-1);
const previousVisit = computed(() => visitedChanges.value[visitIndex.value - 1]);
const nextVisit = computed(() => visitedChanges.value[visitIndex.value + 1]);
const category = ref('all');
const operationFilter = ref('all');
const scope = ref('all');
const hideWhitespace = ref(false);
const numbersOnly = ref(false);
const numberDirection = ref('all');
const minimumDelta = ref('');
const deltaUnit = ref('plain');
const chapterSelection = shallowRef(null);
const query = ref('');
const searchSide = ref('summary');
const { hits: searchHits, busy: changedSearchPending, error: changedSearchError, retry: retryChangedSearch } =
    useComparisonChangedSearch(toRef(props, 'snapshotRequest'), query, searchSide);
/** 备注搜索直接使用当前比较已取得权限的个人备注。@author WangYunL */
const searchPending = computed(() => searchSide.value === 'notes' ? props.notesLoading : changedSearchPending.value);
const searchError = computed(() => searchSide.value === 'notes' ? props.notesError : changedSearchError.value);
function retrySearch() {
    if (searchSide.value === 'notes') void props.loadNotes();
    else retryChangedSearch();
}
const reviewState = ref('all');
const feedback = ref('');
const delayed = ref(false);
const changeList = ref(null);
const jumpId = 'word-change-jump-' + useId();
const jumpToggle = ref(null);
const jumpInput = ref(null);
const jumpOpen = ref(false);
const jumpValue = ref('');
const jumpAttempted = ref(false);
const pageId = useId();
const pageLimits = reactive({ original: 0, revised: 0 });
const pageStates = reactive({ original: null, revised: null });
const pageValues = reactive({ original: '', revised: '' });
const pageOpen = ref(false);
const pageToggle = ref(null);
const pageAttempted = ref(false);
const pageNotice = ref('');
const canJumpPage = computed(() => Boolean(pageLimits.original || pageLimits.revised));
const pageStepper = useWordPairPageStepper(viewers, pageStates, pageLimits, () => sides.value, () => props.focusSide);
const sharedPageLimit = computed(() => Math.min(pageLimits.original, pageLimits.revised));
const ordinals = computed(() => comparisonChangeOrdinals(changes.value));
const chapterChanges = computed(() => chapterSelection.value ? new Set(chapterIndex.value.get(chapterSelection.value.key)) : null);
const searched = computed(() => {
    const chapter = chapterChanges.value;
    const minimum = numbersOnly.value ? comparisonDeltaThreshold(minimumDelta.value) : null;
    const direction = numberDirection.value;
    // 保持原清单顺序，数值条件与正文搜索及章节使用交集。@author WangYunL
    const visibleChanges = changes.value.filter(item => (!hideWhitespace.value || item.whitespaceOnly !== 'true') &&
        (!numbersOnly.value || (hasNumberChange(item) && (direction === 'all' || comparisonNumberDirection(item) === direction)
            && (!minimum || matchesComparisonDelta(item, minimum, deltaUnit.value))))
        && (!chapter || chapter.has(item)) && (!repeatedGroup.value || item.repeatedTextGroup === repeatedGroup.value));
    if (searchSide.value === 'summary') return filterComparisonChanges(visibleChanges, 'all', query.value);
    if (searchSide.value === 'notes') {
        if (!props.notesReady) return [];
        const terms = comparisonSummaryTerms(query.value);
        return visibleChanges.filter(item => {
            const text = props.notes.get(item.id)?.text;
            if (!text) return false;
            const folded = normalizeComparisonSearchWidth(text).toLocaleLowerCase();
            return terms.every(term => folded.includes(term));
        });
    }
    return query.value.trim() ? visibleChanges.filter(item => searchHits.value?.has(item.id)) : visibleChanges;
});
const searchedWithState = computed(() => filterComparisonChanges(searched.value, 'all', '', reviewState.value, props.reviewed));
/** 类型、部位和变更方式的选项计数均保留另外两个条件。@author WangYunL */
const matchesOperation = item => operationFilter.value === 'all' || comparisonOperation(item) === operationFilter.value;
const searchedWithOperation = computed(() => searchedWithState.value.filter(matchesOperation));
const operationOptions = computed(() => filterComparisonChanges(searchedWithState.value, category.value, '', 'all', undefined, scope.value));
const searchedByScope = computed(() => filterComparisonChanges(searchedWithOperation.value, 'all', '', 'all', undefined, scope.value));
const searchedByType = computed(() => filterComparisonChanges(searchedWithOperation.value, category.value));
const searchScope = computed(() => filterComparisonChanges(searched.value, category.value, '', 'all', undefined, scope.value).filter(matchesOperation));
const filtered = computed(() => filterComparisonChanges(searchedByScope.value, category.value));

/** 批量复制沿用清单已有的筛选与勾选范围，不移动两侧 Word。@author WangYunL */
function openSummaryCopy({ items, selectedOnly }) {
    summaryCopy.value?.show(items, props.comparison, ordinals.value, selectedOnly, searchHits.value);
}

/** 保存打开瞬间的筛选顺序，前后文窗口只遍历有文字片段的差异。@author WangYunL */
function openTextContext(change) {
    const entries = filtered.value.filter(item => item.textContext === 'available')
        .map(item => ({ change: item, ordinal: ordinals.value.get(item.id) }));
    textContextDialog.value?.show(change.id, entries);
}

/** 图片窗口按当前筛选结果浏览，保留完整差异清单原序号。@author WangYunL */
function openImageContext(change) {
    const entries = filtered.value.filter(item => item.originalImageKind || item.revisedImageKind)
        .map(item => ({ change: item, ordinal: ordinals.value.get(item.id) }));
    imageDialog.value?.show(change.id, entries);
}
const canExportNotes = computed(() => props.notesReady && filtered.value.some(item => props.notes.has(item.id)));
const activeIndex = computed(() => filtered.value.findIndex(item => item.id === selected.value));
const scopePositions = computed(() => new Map(searchScope.value.map((change, index) => [change.id, index])));
const activePosition = computed(() => scopePositions.value.get(selected.value) ?? -1);
/** 只因核对状态而隐藏当前项时，继续按文档顺序向前或向后定位。@author WangYunL */
const previousChange = computed(() => [...filtered.value].reverse().find(change =>
    scopePositions.value.get(change.id) < activePosition.value && isLocatableChange(change)));
const nextChange = computed(() => filtered.value.find(change =>
    scopePositions.value.get(change.id) > activePosition.value && isLocatableChange(change)));
const pendingChanges = computed(() => searchScope.value.filter(change => !props.reviewed.has(change.id) && isLocatableChange(change)));
const nextPending = computed(() => pendingChanges.value.find(change =>
    scopePositions.value.get(change.id) > activePosition.value) || pendingChanges.value[0]);
const currentPending = computed(() => pendingChanges.value.find(change => change.id === selected.value));
const hasFormatting = computed(() => changes.value.some(change => change.type === 'format'));
const canLocate = computed(() => Boolean(manifest.value && ready.value && !busy.value && !zoomBusy.value && !finding.value));
const canNavigate = computed(() => canLocate.value && changes.value.length > 0);
const canMarkAndContinue = computed(() => props.active && props.reviewReady && !props.reviewLoading && !props.reviewBatchPending
    && canNavigate.value && activeIndex.value >= 0 && Boolean(currentPending.value) && !markingAndContinuing.value
    && !props.reviewPending.has(selected.value));
const jumpTarget = computed(() => {
    const digits = jumpValue.value.replace(/[０-９]/g, character => String(character.charCodeAt(0) - '０'.charCodeAt(0)));
    return /^[0-9]+$/.test(digits) ? changes.value[Number(digits) - 1] : undefined;
});
const jumpFilteredOut = computed(() => isLocatableChange(jumpTarget.value) && !filtered.value.includes(jumpTarget.value));
const jumpNotice = computed(() => {
    if (!jumpAttempted.value) return '';
    if (!jumpTarget.value) return `请输入 1 至 ${changes.value.length} 之间的原序号。`;
    if (!isLocatableChange(jumpTarget.value)) return '该条差异没有可用的 Word 定位位置。';
    if (jumpFilteredOut.value) return '该条差异被当前筛选隐藏。';
    return '';
});
const bridgeIssue = computed(() => changes.value.length && !ready.value && (delayed.value || issues.original || issues.revised));
const positionLabel = computed(() => {
    if (activeIndex.value >= 0) return `第 ${activeIndex.value + 1} / ${filtered.value.length} 处`;
    if (ordinals.value.has(selected.value)) return `原序号 #${ordinals.value.get(selected.value)} · 当前筛选隐藏`;
    return manifest.value ? `共 ${filtered.value.length} 处` : '—';
});
const info = computed(() => {
    if (!manifest.value) return '本次预览未返回差异清单，请重新打开比较。';
    if (issues.original || issues.revised) return issues.original || issues.revised;
    if (bridgeIssue.value) return '定位组件尚未就绪，可重试或手动浏览。';
    if (zoomNotice.value) return zoomNotice.value;
    if (props.positionError) return props.positionError;
    if (feedback.value) return feedback.value;
    if (!changes.value.length) return '未发现可显示的差异。';
    if (!ready.value) return '正在准备双栏定位…';
    return '';
});

const targets = computed(() => {
    const result = { original: new Map(), revised: new Map() };
    const add = pair => {
        if (pair.originalBookmark && !result.original.get(pair.originalBookmark)) result.original.set(pair.originalBookmark, pair.revisedBookmark);
        if (pair.revisedBookmark && !result.revised.get(pair.revisedBookmark)) result.revised.set(pair.revisedBookmark, pair.originalBookmark);
    };
    for (const pair of manifest.value?.anchors || []) add(pair);
    for (const pair of changes.value) {
        add(pair);
        if (pair.originalFallbackBookmark || pair.revisedFallbackBookmark) {
            add({
                originalBookmark: pair.originalFallbackBookmark || pair.originalBookmark,
                revisedBookmark: pair.revisedFallbackBookmark || pair.revisedBookmark
            });
        }
    }
    for (const heading of outline.value.original || []) add(heading);
    for (const heading of outline.value.revised || []) add(heading);
    return result;
});
const bookmarks = computed(() => ({
    original: [...targets.value.original.keys()], revised: [...targets.value.revised.keys()]
}));

let readinessTimer;
let followTimer;
let resizeTimer;
let resizing = false;
let operation = 0;
let disposed = false;
let lastActiveSide = 'original';
let manuallyLocated = false;
let restoring = false;
const resumeAbort = new AbortController();
/** 暂停联动或重新加载时，撤销延迟派发及旧联动的状态回执；明确点击的定位独立完成。@author WangYunL */
function cancelFollow() {
    window.clearTimeout(followTimer);
    if (!busy.value) operation++;
}

/** 清单或分栏改变后，短暂忽略 Word 画布重排造成的滚动事件。@author WangYunL */
watch([splitRatio, listWidth], () => {
    cancelFollow();
    window.clearTimeout(resizeTimer);
    resizing = true;
    resizeTimer = window.setTimeout(() => { resizing = false; }, 280);
}, { flush: 'sync' });
function setReady(side, value) {
    if (disposed) return;
    available[side] = value !== false;
    issues[side] = '';
    if (!available[side]) cancelFollow();
    if (ready.value) delayed.value = false;
}
function setIssue(side, detail) {
    if (disposed) return;
    available[side] = false;
    issues[side] = typeof detail === 'string' && detail ? detail : '文档定位未就绪，可重试或手动浏览。';
}
async function move(side, bookmark, automatic = false) {
    if (!bookmark) return true;
    try {
        return await viewers[side]?.navigateToBookmark(bookmark, automatic) === true;
    } catch {
        return false;
    }
}
async function moveToChange(side, change) {
    const bookmark = change[side + 'Bookmark'];
    const fallback = change[side + 'FallbackBookmark'];
    if (bookmark && await move(side, bookmark)) return 'exact';
    if (fallback && await move(side, fallback)) return 'nearby';
    return bookmark || fallback ? 'failed' : 'missing';
}

/** 等待双栏定位回执后更新历史、当前位置和差异清单。@author WangYunL */
async function locate(change, remember = true, historyIndex = null) {
    if (!canNavigate.value || !isLocatableChange(change)) return false;
    if (remember) manuallyLocated = true;
    const currentManifest = manifest.value;
    if (!await locatePair(change) || currentManifest !== manifest.value) return false;
    selected.value = change.id;
    if (historyIndex === null) recordVisit(change);
    else visitIndex.value = historyIndex;
    if (remember) emit('located', change.id);
    if (window.matchMedia('(max-width: 760px)').matches) {
        showList.value = false;
    } else if (showList.value) {
        await nextTick();
        await changeList.value?.revealSelected();
    }
    return true;
}

/** 新的有效定位可从历史中的任意位置继续，旧的前进分支随之移除。@author WangYunL */
function recordVisit(change) {
    if (visitedChanges.value[visitIndex.value]?.id === change.id) return;
    const start = Math.max(0, visitIndex.value - visitLimit + 2);
    visitedChanges.value = [...visitedChanges.value.slice(start, visitIndex.value + 1), change];
    visitIndex.value = visitedChanges.value.length - 1;
}

function goToVisit(step) {
    const target = visitIndex.value + step;
    const change = visitedChanges.value[target];
    if (change) void locate(change, true, target);
}

function locateHeading(heading) {
    if (!canLocate.value) return;
    manuallyLocated = true;
    return locatePair(heading);
}

/** 两侧各使用所选标题自己的书签，手工配对也保留两侧独立的落点。@author WangYunL */
async function locateStatisticsChapters(target) {
    const bookmarks = {};
    for (const { key } of sides.value) {
        const chapter = target[key];
        if (!chapter) continue;
        const heading = outline.value[key]?.[chapter.number - 1];
        const bookmark = heading?.[key + 'Bookmark'];
        if (!bookmark || heading.title !== chapter.title || heading.level !== chapter.level) {
            feedback.value = '未找到所选章节的原位书签，请回到正文统计重选。';
            return;
        }
        bookmarks[key + 'Bookmark'] = bookmark;
    }
    if (await locateHeading(bookmarks) && bookmarks.originalBookmark && bookmarks.revisedBookmark) {
        feedback.value = '已定位到两侧所选章节。';
    }
}

/** 筛选与大纲统计使用同一组去重后的章节条目。@author WangYunL */
function filterChapter(heading) {
    chapterSelection.value = { key: comparisonChapterKey(heading), title: heading.title };
    showList.value = true;
}

/** 明确进入本章核对时展示该章全部未核对项，并定位原序号最靠前的一处。@author WangYunL */
function reviewChapter(heading) {
    if (!props.reviewReady || !canNavigate.value) return;
    const items = chapterIndex.value.get(comparisonChapterKey(heading)) || [];
    const target = comparisonChapterProgress(items, props.reviewed).firstPending;
    if (!target) return;
    clearFilters();
    filterChapter(heading);
    reviewState.value = 'pending';
    void locate(target);
}

/** 从全篇分组概览进入时清理其他筛选，使清单数量与概览一致。@author WangYunL */
function filterDifferenceGroup({ type, part, target }) {
    clearFilters();
    category.value = type;
    scope.value = part;
    showList.value = true;
    if (target) {
        reviewState.value = 'pending';
        if (canNavigate.value) void locate(target);
    }
}

/** 从全篇分组进入时展示整组，用户仍可继续叠加清单筛选。@author WangYunL */
function filterRepeatedGroup(id) {
    if (!repeatedIndex.value.has(id)) return;
    clearFilters();
    repeatedGroup.value = id;
    showList.value = true;
}

/** 章节与差异共享两栏书签回执，差异进度仅由差异条目更新。@author WangYunL */
async function locatePair(change) {
    cancelFollow();
    const current = ++operation;
    busy.value = true;
    feedback.value = '正在定位…';
    const [oldPosition, newPosition] = await Promise.all([moveToChange('original', change), moveToChange('revised', change)]);
    if (disposed || current !== operation) return false;
    busy.value = false;
    if (oldPosition === 'failed' || newPosition === 'failed') {
        feedback.value = '未能定位到对应内容，请重试。';
        return false;
    }
    if (oldPosition === 'missing' || newPosition === 'missing') {
        feedback.value = oldPosition === 'missing' ? '原稿无对应位置，已定位新版。' : '新版无对应位置，已定位原稿。';
    } else {
        feedback.value = oldPosition === 'nearby' || newPosition === 'nearby' ? '已定位至对应章节附近。' : '';
    }
    return true;
}

/** 仅对所选的最近比较应用续看位置，用户已发起定位时保留其选择。@author WangYunL */
async function restorePosition() {
    if (!props.resumePosition || !ready.value || restoring) return;
    restoring = true;
    try {
        const saved = await readComparisonPosition(props.snapshotRequest, resumeAbort.signal);
        if (disposed || manuallyLocated) return;
        if (saved?.status === 'stale') {
            feedback.value = '文档或差异清单已变化，上次位置已失效。';
            return;
        }
        const change = changes.value.find(item => item.id === saved?.changeId);
        if (change && !filtered.value.includes(change)) {
            feedback.value = '上次位置被当前筛选隐藏。';
        } else if (change && canNavigate.value) {
            showList.value = true;
            if (await locate(change, false)) feedback.value = '已定位到上次查看的差异。';
        } else if (!change) {
            feedback.value = '当前没有可恢复的续看位置。';
        }
    } catch {
        if (!disposed && !manuallyLocated) feedback.value = '无法读取续看位置，可继续浏览差异。';
    } finally {
        restoring = false;
        if (!disposed) emit('resume-handled');
    }
}

/** 直接跳转使用 CSV 的原序号，筛选只在明确授权清除时调整。@author WangYunL */
async function jumpToOrdinal(clear = false) {
    if (!canNavigate.value) return;
    jumpAttempted.value = true;
    const target = jumpTarget.value;
    if (!isLocatableChange(target)) return;
    if (jumpFilteredOut.value) {
        if (!clear) return;
        clearFilters();
    }
    if (await locate(target)) closeJump();
}

/** 链接目标由服务端核验，等待两栏就绪后使用同一书签导航。@author WangYunL */
async function locateLinkedChange(id, canOpen, retry = false) {
    if (!id || !canOpen || (!retry && triedLink.value === id)) return;
    triedLink.value = id;
    const change = changes.value.find(item => item.id === id);
    if (!change) return;
    showList.value = true;
    if (await locate(change, false)) {
        feedback.value = '已定位到链接中的差异。';
        emit('link-handled');
    }
}
function clearFilters() {
    repeatedGroup.value = '';
    hideWhitespace.value = false;
    numbersOnly.value = false;
    numberDirection.value = 'all';
    minimumDelta.value = '';
    deltaUnit.value = 'plain';
    chapterSelection.value = null;
    category.value = 'all';
    operationFilter.value = 'all';
    scope.value = 'all';
    query.value = '';
    searchSide.value = 'summary';
    reviewState.value = 'all';
}
async function toggleJump() {
    if (jumpOpen.value) {
        closeJump();
        return;
    }
    jumpValue.value = '';
    jumpAttempted.value = false;
    jumpOpen.value = true;
    await nextTick();
    jumpInput.value?.focus();
}
function closeJump() {
    if (!jumpOpen.value) return;
    jumpOpen.value = false;
    jumpToggle.value?.focus();
}
function onJumpEscape(event) {
    if (event.isComposing) return;
    event.stopPropagation();
    event.preventDefault();
    closeJump();
}

/** 主动跳页期间暂停滚动跟随，两侧分别按实际页码校验与定位。@author WangYunL */
async function togglePage() {
    if (pageOpen.value) return closePage();
    pageOpen.value = true;
    await nextTick();
    pageToggle.value?.closest('.marked-tools')?.querySelector('.marked-page-field input:not(:disabled)')?.focus();
}

function closePage() {
    pageOpen.value = false;
    pageToggle.value?.focus();
}

function invalidPage(side) {
    const value = pageValues[side];
    return value && !parseWordComparisonPage(value, pageLimits[side]);
}

/** 单次对齐沿用当前方式，保留联动开关和基准侧位置。@author WangYunL */
async function alignFrom(side) {
    if (!ready.value || busy.value || zoomBusy.value || finding.value) return;
    cancelFollow();
    lastActiveSide = side;
    const current = ++operation;
    busy.value = true;
    feedback.value = '正在对齐另一侧…';
    const position = await viewers[side]?.readVisiblePages();
    if (disposed || current !== operation) return;
    const aligned = position && await alignTarget(side, position);
    if (disposed || current !== operation) return;
    busy.value = false;
    feedback.value = aligned ? '已' + aligned + '对齐另一侧。' : '未能对齐，请重试或手动跳页。';
}

async function alignTarget(side, position) {
    const target = side === 'original' ? 'revised' : 'original';
    const mode = effectiveMode.value;
    if (Number.isFinite(position.progress) && continuousMode.value) {
        const progress = mode === 'anchored' ? contentScrollProgress(contentScrollMap.value, position.progress, side) : position.progress;
        if (await viewers[target]?.alignScroll(progress)) return mode === 'anchored' ? '按内容' : '按阅读进度';
    }
    const bookmark = syncMode.value === 'content' && targets.value[side].get(position.anchor);
    if (bookmark && await move(target, bookmark)) return '按内容';
    return await viewers[target]?.navigateToPage(position.first - 1, position.count) ? '按页' : '';
}

async function jumpPages() {
    if (busy.value || zoomBusy.value || finding.value > 0) return;
    const targets = sides.value.filter(side => pageValues[side.key]);
    pageAttempted.value = true;
    const invalid = targets.find(side => invalidPage(side.key));
    if (invalid || !targets.length) {
        pageNotice.value = invalid
            ? (pageLimits[invalid.key] ? invalid.label + '页码须在 1–' + pageLimits[invalid.key] + ' 之间' : invalid.label + '暂不可跳页')
            : '请输入至少一侧页码';
        return;
    }
    return navigatePages(targets.map(side => ({ ...side, page: parseWordComparisonPage(pageValues[side.key], pageLimits[side.key]) })));
}

/** 显式跳页与逐页浏览共用回执和联动暂停，按每侧实际页号操作。@author WangYunL */
async function navigatePages(targets, stepping = false) {
    if (!targets.length || busy.value || zoomBusy.value || finding.value) return;
    cancelFollow();
    const current = ++operation;
    busy.value = true;
    pageNotice.value = '正在跳转页码…';
    const results = await pageStepper.jumpWithReturn(targets);
    if (disposed || current !== operation) return;
    busy.value = false;
    const failed = targets.filter((side, index) => !results[index]);
    pageNotice.value = failed.length ? failed.map(side => side.label).join('、') + '未能确认目标页，请重试。'
        : stepping ? targets.map(side => side.label + '第 ' + side.page + ' 页').join(' · ') : '已跳转到指定页';
    return failed.length === 0;
}

/** 返回最近跳页前的视口，维持已有联动开关和缩放设置。@author WangYunL */
async function moveThroughPageHistory(forward) {
    if (busy.value || zoomBusy.value || finding.value) return;
    cancelFollow();
    const current = ++operation;
    busy.value = true;
    const destination = forward ? '跳页后的位置' : '跳页前的位置';
    pageNotice.value = '正在前往' + destination + '…';
    try {
        const returned = await pageStepper.moveThroughJumpHistory(forward);
        if (!disposed && current === operation) {
            pageNotice.value = returned ? '已' + (forward ? '前往' : '返回') + destination + '。' : '未能完全恢复位置，可重试或手动跳页。';
        }
    } finally {
        if (!disposed && current === operation) busy.value = false;
    }
}

function continueReview() {
    if (!props.reviewReady || !canNavigate.value || !nextPending.value) return;
    reviewState.value = 'pending';
    void locate(nextPending.value);
}

/** 仅在个人核对写入成功时继续定位，并尊重保存期间的新导航和筛选。@author WangYunL */
async function markAndContinue() {
    if (!canMarkAndContinue.value) return;
    const id = selected.value;
    const source = manifest.value;
    const filter = searchScope.value;
    const current = operation;
    markingAndContinuing.value = true;
    try {
        const saved = await props.reviewChange(id);
        await nextTick();
        if (disposed || source !== manifest.value || !props.active || current !== operation
            || id !== selected.value || filter !== searchScope.value) return;
        if (!saved) {
            feedback.value = props.reviewError || '个人核对未保存，请重试。';
            return;
        }
        if (!nextPending.value) {
            feedback.value = '已标为核对，当前范围内没有可定位的待核对差异。';
            return;
        }
        if (!canNavigate.value) {
            feedback.value = '已标为核对，可在定位就绪后继续。';
            return;
        }
        const locating = locate(nextPending.value);
        const navigation = operation;
        const moved = await locating;
        if (!disposed && source === manifest.value && navigation === operation) {
            const result = feedback.value || (moved ? '已定位下一处未核对差异。' : '请重试差异定位。');
            feedback.value = '已标为核对。' + result;
        }
    } finally {
        markingAndContinuing.value = false;
    }
}

function toggleFind() {
    if (showFind.value) closeFind();
    else showFind.value = true;
}

function closeFind() {
    showFind.value = false;
    findToggle.value?.focus();
}

/** 查找期间每侧独立跳到自己的命中，程序滚动不会抢走对侧结果。@author WangYunL */
async function findText(side, query, matchCase, forward) {
    if (!findReady.value || busy.value || zoomBusy.value) return null;
    finding.value++;
    cancelFollow();
    try {
        return await viewers[side]?.findText(query, matchCase, forward);
    } finally { finding.value--; }
}

function clearFind(side) {
    viewers[side]?.clearFind();
}

function applyZoom(value, source = lastActiveSide) {
    return zoomPair(value, source);
}

function followZoom(side, value) {
    if (!resizing) lastActiveSide = side;
    if (zoomMode.value !== 'independent' && value !== zoomMode.value) void applyZoom(value, side);
}

/** 按页同步跨页位置，或按书签定位同一内容；程序跳转不会反向触发联动。@author WangYunL */
function follow(side, bookmark, page, pageCount) {
    if (resizing || zoomBusy.value || finding.value) return;
    lastActiveSide = side;
    if (!linked.value || !ready.value || busy.value || disposed || props.readingPosition) return;
    window.clearTimeout(followTimer);
    const destination = targets.value[side].get(bookmark);
    if (continuousMode.value) return;
    if (effectiveMode.value === 'page' ? (!Number.isInteger(page) || !Number.isInteger(pageCount) || pageCount < 1) : !destination) return;
    const current = ++operation;
    followTimer = window.setTimeout(async () => {
        if (current !== operation || !linked.value || disposed) return;
        const targetSide = side === 'original' ? 'revised' : 'original';
        const ok = effectiveMode.value === 'page'
            ? await viewers[targetSide]?.navigateToPage(page, pageCount, true)
            : await move(targetSide, destination, true);
        if (!disposed && linked.value && current === operation && !ok) feedback.value = '未能对齐此处，可手动浏览。';
    }, 120);
}
/** 原生滚动回报已按帧合并；同步对侧时不再等待跨页或移动两侧光标。@author WangYunL */
function followScroll(side, progress) {
    if (resizing || zoomBusy.value || finding.value) return;
    lastActiveSide = side;
    if (!linked.value || !ready.value || busy.value || disposed || props.readingPosition || !continuousMode.value) return;
    const mapped = effectiveMode.value === 'anchored' ? contentScrollProgress(contentScrollMap.value, progress, side) : progress;
    viewers[side === 'original' ? 'revised' : 'original']?.syncScroll(mapped);
}
/** 导出匹配的全部摘要，与清单分页和两个 Word 下载入口分开。@author WangYunL */
function openNote(change) {
    noteDialog.value?.show(change, ordinals.value.get(change.id));
}

/** 导入结束后重新读取在线状态和个人备注。@author WangYunL */
function refreshImportedReview() {
    emit('reload-review');
    void props.loadNotes();
}

function exportChanges({ items, selectedOnly, notes }) {
    if (!items.length) return;
    try {
        downloadComparisonChanges(items, props.comparison, changes.value, props.reviewReady ? props.reviewed : undefined,
            notes ? props.notes : undefined, selectedOnly, searchHits.value);
        feedback.value = `已发起 ${items.length} 处差异的 CSV 下载。`;
    } catch {
        feedback.value = '清单导出失败，请重试。';
    }
}

function cancelReport() {
    reportTransfer?.abort();
}

/** 保存点击时的范围，Excel 从当前快照生成，HTML 按需载入文字前后文。@author WangYunL */
async function exportReport({ items, selectedOnly, notes, context }, target = 'html') {
    if (!items.length || exportBusy.value) return;
    const operation = new AbortController();
    reportTransfer = operation;
    exportBusy.value = true;
    const options = {
        items, allChanges: changes.value, comparison: props.comparison, selectedOnly,
        reviewed: props.reviewReady ? props.reviewed : undefined, notes: notes ? props.notes : undefined,
        category: category.value, scope: scope.value, query: query.value, reviewState: reviewState.value, hideWhitespace: hideWhitespace.value,
        operation: operationFilter.value, searchSide: searchSide.value, searchHits: searchHits.value, numbersOnly: numbersOnly.value,
        numberDirection: numberDirection.value, minimumDelta: minimumDelta.value, deltaUnit: deltaUnit.value,
        chapterTitle: chapterSelection.value?.title
    };
    // 与报告一起保存当时的原序号与书签，筛选后的序号不会重新编号。@author WangYunL
    const previewTargets = target === 'preview'
        ? new Map(items.filter(isLocatableChange).map(item => [ordinals.value.get(item.id), item]))
        : undefined;
    try {
        if (target === 'workbook') {
            const suffix = selectedOnly ? '-已选差异核对表.xlsx' : '-差异核对表.xlsx';
            const name = comparisonExportName(props.comparison.outputName || props.comparison.revisedName, suffix);
            await downloadAttachment('onlyoffice/compare/export-xlsx', name, operation.signal, {
                method: 'POST', json: { ...props.snapshotRequest, changeIds: items.map(item => item.id), selectedOnly,
                    includeReview: props.reviewReady, includeNotes: notes, filters: describeWordComparisonFilters(options),
                    search: options.searchHits ? { query: options.query, side: options.searchSide, matchTerms: true } : undefined }
            });
        } else {
            if (context) {
                const ids = items.filter(item => item.textContext === 'available').map(item => item.id);
                options.contexts = await loadReportContexts(ids, { ...props.snapshotRequest }, operation.signal);
            }
            if (operation.signal.aborted) return;
            const report = prepareWordComparisonReport(options);
            if (target === 'preview') {
                reportPreview.value?.show(report, previewTargets);
                return;
            }
            downloadWordComparisonReport(report);
        }
        if (!operation.signal.aborted) feedback.value = `已发起 ${items.length} 处差异的${target === 'workbook' ? ' Excel 核对表' : '报告'}下载。`;
    } catch (failure) {
        if (!operation.signal.aborted) feedback.value = message(failure, target === 'workbook' ? 'Excel 核对表导出失败，请重试。' : '无法生成差异报告，请重试。');
    } finally {
        if (reportTransfer === operation) {
            reportTransfer = undefined;
            exportBusy.value = false;
        }
    }
}

async function loadReportContexts(ids, snapshot, signal) {
    const batchSize = 100;
    const contexts = new Map();
    for (let offset = 0; offset < ids.length; offset += batchSize) {
        const changeIds = ids.slice(offset, offset + batchSize);
        const windows = await request('onlyoffice/compare/text-context/batch', { method: 'POST', json: { ...snapshot, changeIds }, signal });
        for (const id of changeIds) {
            const entry = windows?.[id];
            if (!entry || !Object.hasOwn(entry, 'original') || !Object.hasOwn(entry, 'revised')) {
                throw new Error('报告前后文未读取完整。');
            }
            contexts.set(id, entry);
        }
    }
    return contexts;
}

/** 核对写入只从明确的键盘入口触发，原有导航按键仍可定位差异。@author WangYunL */
function onNavigationKey(event) {
    if (!props.active || event.defaultPrevented || event.isComposing || event.shiftKey) return;
    if (event.target === reviewKeys.value && event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.altKey) {
        event.preventDefault();
        if (!event.repeat && canMarkAndContinue.value) void markAndContinue();
        return;
    }
    if (!event.altKey || event.ctrlKey || event.metaKey || !canNavigate.value) return;
    if (event.target instanceof Element && event.target.closest('input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="dialog"], [role="combobox"]')) return;
    const change = event.key === 'ArrowUp' ? previousChange.value : event.key === 'ArrowDown' ? nextChange.value : null;
    if (!change) return;
    event.preventDefault();
    void locate(change);
}
/** 恢复联动后仅由最近阅读侧发起一次对齐，避免两个画布同时抢占位置。@author WangYunL */
watch([linked, effectiveMode], async ([enabled]) => {
    cancelFollow();
    if (enabled && !props.readingPosition) {
        await nextTick();
        if (!disposed && ready.value) viewers[lastActiveSide]?.reportCurrentPosition();
    }
});
useWordPairReadingPosition(viewers, {
    saved: () => props.active ? props.readingPosition : null, ready: () => ready.value,
    blocked: () => busy.value || zoomBusy.value || Boolean(finding.value),
    independentZoom: () => zoomPreference.value === 'independent',
    begin: () => { cancelFollow(); busy.value = true; },
    end: (positions, success) => { busy.value = false; emit('reading-restored', positions, success); }
});
defineExpose({
    captureReadingPosition: () => captureWordPairReadingPosition(viewers, props.focusSide),
    locatePagePair: pair => navigatePages(pageStepper.pairTargets(pair))
});
watch([() => props.resumePosition, ready], restorePosition);
watch(manifest, () => {
    repeatedGroup.value = '';
    showRepeated.value = false;
    visitedChanges.value = [];
    visitIndex.value = -1;
});
watch([() => props.linkedChange, canNavigate], ([id, canOpen]) => { void locateLinkedChange(id, canOpen); });
watch([() => props.chapterTarget, canLocate], ([target, readyToLocate]) => {
    if (!target || !readyToLocate) return;
    emit('chapter-handled');
    void locateStatisticsChapters(target);
}, { flush: 'post' });
onMounted(() => {
    readinessTimer = window.setTimeout(() => { delayed.value = !ready.value; }, 25000);
    window.addEventListener('keydown', onNavigationKey);
});
onBeforeUnmount(() => {
    disposed = true;
    cancelReport();
    resumeAbort.abort();
    operation++;
    window.clearTimeout(readinessTimer);
    window.clearTimeout(followTimer);
    window.clearTimeout(resizeTimer);
    window.removeEventListener('keydown', onNavigationKey);
});
</script>

<style scoped>
/* 两侧始终保留各自的 Word 画布，清单只占自身区域，窄屏可横向查看。@author WangYunL */
.marked-space { display: grid; grid-template-rows: auto minmax(0,1fr); min-height: 0; min-width: 0; }
.marked-tools { display: flex; align-items: center; flex-wrap: wrap; gap: 7px 16px; padding: 7px 16px; background: var(--office-table-head); border-bottom: 1px solid var(--office-line); font-size: 13px; }
.marked-tools__format { padding: 2px 5px; border-radius: 4px; background: var(--el-color-warning-light-9); color: var(--el-color-warning-dark-2); }
.marked-tools button { padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); font: inherit; cursor: pointer; }
.marked-tools button[aria-expanded="true"] { color: var(--office-accent); border-color: var(--office-accent); }
.marked-tools button:disabled { opacity: .5; cursor: default; }
.marked-tools button:focus-visible, .marked-tools input:focus-visible { outline: 2px solid var(--office-accent); }
.marked-tools__step, .marked-tools__link { display: flex; align-items: center; gap: 8px; white-space: nowrap; }
.marked-tools__step span { min-width: 4em; text-align: center; font-variant-numeric: tabular-nums; }
.marked-tools__link { margin-inline-start: auto; }
.marked-tools__link input { width: 16px; height: 16px; accent-color: var(--office-accent); }
.marked-tools__mode { display: flex; align-items: center; gap: 6px; white-space: nowrap; }
.marked-tools__mode select { max-width: 170px; padding: 4px 7px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); font: inherit; }
.marked-tools__mode select:disabled { opacity: .6; }
.marked-tools__mode select:focus-visible { outline: 2px solid var(--office-accent); }
.marked-tools__hint { color: var(--office-muted); font-size: 12px; }
.marked-jump { flex: 0 0 100%; display: flex; flex-wrap: wrap; align-items: center; gap: 6px 9px; padding-block: 6px 2px; border-top: 1px solid var(--office-line); }
.marked-jump input { width: 6em; border: 1px solid var(--office-line); border-radius: 4px; padding: 4px 8px; background: var(--office-surface); color: var(--office-ink); font: inherit; }
.marked-jump input[aria-invalid=true] { border-color: var(--office-error); }
.marked-jump__notice { color: var(--office-muted); font-size: 12px; }
.marked-tools__shortcut { flex: 0 0 100%; margin: 0; color: var(--office-muted); font-size: 12px; overflow-wrap: anywhere; }
.marked-tools__info { color: var(--office-muted); }
.marked-layout { display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); min-height: 0; min-width: 0; }
.marked-layout.with-list {
    grid-template-columns: clamp(var(--marked-list-min), var(--marked-list-width),
        max(var(--marked-list-min), min(var(--marked-list-limit), calc(100% - var(--marked-canvas-min)))))
        var(--marked-list-gap) minmax(0, 1fr);
}
.marked-layout.list-dragging { cursor: col-resize; user-select: none; }
.marked-layout.list-dragging :deep(.word-split-scroll) { pointer-events: none; }
.marked-heading { display: flex; align-items: baseline; gap: 8px; margin: 0; padding: 8px 14px; border-bottom: 1px solid var(--office-line); font-size: 14px; font-weight: 500; line-height: 1.5; max-height: 25dvh; overflow: auto; }
.marked-name { flex: 1; min-width: 0; overflow-wrap: anywhere; }
/* 按实际栏宽换行，页码和定位操作不会挤掉长文件名。@author WangYunL */
@container word-compare-pane (max-width: 32rem) {
    .marked-heading { flex-wrap: wrap; }
    .marked-name { order: 1; flex: 0 0 100%; }
}
.marked-pages { flex: none; color: var(--office-muted); font-size: 12px; }
.marked-align { flex: none; background: transparent; color: var(--office-accent); border: 0; padding: 3px; font: inherit; font-size: 12px; cursor: pointer; }
.marked-align:disabled { opacity: .6; cursor: default; }
.marked-heading strong, .marked-legend { flex: none; }
.marked-legend { padding: 0 6px; border-radius: 3px; font-size: 13px; }
.marked-legend.original { background: #fff0f1; color: #963446; text-decoration: line-through; }
.marked-legend.revised { background: #e6f6ec; color: #106443; text-decoration: underline; }
:global(.dark) .marked-legend.original { background: #532e39; color: #ffb7c1; }
:global(.dark) .marked-legend.revised { background: #204638; color: #a6e7c0; }
@media (max-width: 760px) {
    .marked-tools { gap: 5px 8px; padding: 5px 10px; }
    .marked-tools__step { flex-wrap: wrap; }
    .marked-layout.with-list { grid-template: minmax(0, min(34dvh, 260px)) minmax(0,1fr) / minmax(0,1fr); }
}
</style>
