<template>
    <section id="editor-page" class="editor-page compare-page"
        :class="{ 'editor-page--inline': inline, 'compare-page--fullscreen': fullscreen }">
        <header class="editor-toolbar compare-toolbar">
            <button id="back-button" type="button" class="button button--quiet" @click="close">{{ backLabel }}</button>
            <h1 id="editor-mode" ref="title" tabindex="-1">文档比较</h1>
            <label class="compare-modes">比较视图
                <select :value="mode" aria-label="比较视图" :disabled="changingView || reversing" @change="changeView($event.target.value)">
                    <option v-for="choice in modes" :key="choice.key" :value="choice.key">{{ choice.label }}</option>
                </select>
            </label>
            <label v-if="hasWordPair" class="compare-display">阅读布局
                <select v-model="focusSide" aria-label="阅读布局" :disabled="!session || reversing">
                    <option value="">左右并排</option>
                    <option value="original">只看原稿</option>
                    <option value="revised">只看新版</option>
                </select>
            </label>
            <button type="button" class="button button--quiet" :disabled="!session || reversing || pinBusy || changingView"
                @click="reverseComparison">{{ reversing ? '正在交换…' : '交换原稿和新版' }}</button>
            <button v-if="canChangeFiles" type="button" class="button button--quiet" :disabled="reversing"
                title="更换文件或归档版本" @click="emit('change-files', orderedComparison)">更换比较文件</button>
            <button v-if="hasWordPair" type="button" class="button button--quiet"
                :disabled="defaultLayout" title="恢复左右并排、均分宽度、自动清单宽度与同步滚动" @click="resetLayout">恢复双栏布局</button>
            <button v-if="hasWordPair" type="button" class="button button--quiet"
                :disabled="!session || Boolean(focusSide) || reversing || sharingPagePair" @click="sharePagePair">
                {{ mode === 'marked' ? '标记稿页对链接' : '原文页对链接' }}
            </button>
            <button v-if="hasWordPair" type="button" class="button button--quiet"
                :disabled="!session || Boolean(focusSide) || reversing || sharingPagePair" @click="sharePagePair('pdf')">
                下载当前页对 PDF
            </button>
            <button v-if="hasWordPair" type="button" class="button button--quiet"
                :disabled="!session || Boolean(focusSide) || reversing || changingView || sharingPagePair"
                @click="sharePagePair('collect')">收集当前页对</button>
            <button v-if="hasWordPair" type="button" class="button button--quiet"
                :disabled="!session || reversing || changingView || sharingPagePair"
                @click="pagePdfDialog.show(snapshotRequest, mode, collectedPagePairs[mode])">
                批量导出页对 PDF{{ collectedPagePairs[mode].length ? '（' + collectedPagePairs[mode].length + '）' : '' }}
            </button>
            <button v-if="fullscreenSupported" type="button" class="button button--quiet"
                :disabled="fullscreenBusy || anotherFullscreen" @click="toggleFullscreen">{{ fullscreen ? '退出全屏' : '全屏比较' }}</button>
            <button v-if="pinState" type="button" class="button button--quiet" :disabled="pinBusy || reversing"
                @click="togglePin">{{ pinBusy ? '保存中…' : (pinState.pinned ? '取消置顶' : '置顶此比较') }}</button>
            <ComparisonDownloadMenu class="compare-downloads" :comparison="downloadPair" :clean-pair="cleanPair"
                @error="downloadError = $event" @reopen="openSession" />
            <p v-if="downloadError" class="compare-error" role="alert">{{ downloadError }}</p>
            <p v-if="reverseError" class="compare-error" role="alert">{{ reverseError }}</p>
            <p v-if="fullscreenError" class="compare-error" role="alert">{{ fullscreenError }}</p>
            <p v-if="pinError" class="compare-error" role="alert">{{ pinError }}</p>
            <p v-if="linkNotice" class="compare-error" role="status">{{ linkNotice }}</p>
            <p v-if="pageCaptureNotice" class="compare-info" role="status">{{ pageCaptureNotice }}</p>
        </header>

        <main class="compare-body">
            <div v-if="!session" class="compare-message" role="status">
                <p>{{ sessionError || '正在准备两份文档…' }}</p>
                <button v-if="sessionError" type="button" class="el-button" @click="openSession">重试</button>
            </div>
            <template v-else>
                <ComparisonColumns v-if="views.differences.data" v-show="mode === 'differences'"
                    :rows="views.differences.data" :comparison="displayComparison" />
                <ComparisonProperties v-if="views.properties.data" v-show="mode === 'properties'"
                    :data="views.properties.data" :comparison="displayComparison" :snapshot-request="snapshotRequest" />
                <ComparisonTextStatistics v-if="views.statistics.data" v-show="mode === 'statistics'"
                    :data="views.statistics.data" :comparison="displayComparison" :outline="views.marked.data?.manifest?.outline"
                    :snapshot-request="snapshotRequest"
                    @locate-chapters="locateStatisticsChapters" />
                <div v-if="activeView && !activeView.data" class="compare-message" role="status">
                    <p>{{ activeView.error || viewRequests[mode].loading }}</p>
                    <button v-if="activeView.error && !activeView.expired" type="button" class="el-button" @click="loadView">重试</button>
                    <button v-if="activeView.expired" type="button" class="el-button" @click="openSession">重新建立比较</button>
                </div>
                <ComparisonMarkedWorkspace v-if="retainMarked" ref="markedWorkspace" v-model:split-ratio="splitRatio" v-model:linked="linked" v-model:sync-mode="syncMode"
                    v-model:list-width="listWidth"
                    v-model:zoom-preference="zoomPreference"
                    :focus-side="focusSide"
                    :class="{ 'compare-workspace--background': mode !== 'marked' }"
                    :active="mode === 'marked'"
                    :inert="mode !== 'marked'" :aria-hidden="mode !== 'marked' ? 'true' : undefined"
                    :data="views.marked.data" :comparison="displayComparison" :server="session.documentServerUrl" :linked-change="linkedChange"
                    :chapter-target="mode === 'marked' ? chapterTarget : null"
                    :reading-position="pendingReading?.target === 'marked' ? pendingReading.positions : null"
                    :snapshot-request="snapshotRequest" :resume-position="resumePosition" :position-error="positionError"
                    :reviewed="reviewed" :review-pending="reviewPending" :review-ready="reviewReady"
                    :review-loading="reviewLoading" :review-error="reviewError" :review-batch-pending="reviewBatchPending"
                    :review-change="toggleReview"
                    :notes="notes" :notes-ready="notesReady" :notes-loading="notesLoading" :notes-error="notesError"
                    :save-note="saveNote" :load-notes="loadNotes"
                    @review-batch="batchReview" @reload-review="loadReview"
                    @refresh="refreshMarked" @close="close" @located="rememberPosition" @resume-handled="resumePosition = false"
                    @link-handled="finishLinkedChange" @chapter-handled="chapterTarget = null" @reading-restored="finishReadingPosition" />
                <ComparisonOriginalWorkspace v-if="mode === 'originals'" :key="session.previewKey" ref="originalWorkspace" v-model:split-ratio="splitRatio"
                    v-model:linked="linked" v-model:alignment="syncMode" v-model:zoom-preference="zoomPreference" :focus-side="focusSide" :sides="originals"
                    :reading-position="pendingReading?.target === 'originals' ? pendingReading.positions : null"
                    :server="session.documentServerUrl" @close="close" @reading-restored="finishReadingPosition" />
                <div v-if="mode === 'revisions'" class="revision-view">
                    <div class="revision-caption">
                        <span><strong>原稿</strong>{{ displayComparison.originalName }}</span>
                        <span><strong>新版</strong>{{ displayComparison.revisedName }}</span>
                    </div>
                    <ComparisonDocumentViewer :server="session.documentServerUrl" :config="session.config"
                        :requested-document="session.requestedDocument" label="文档修订视图" @close="close" />
                </div>
            </template>
        </main>
        <ComparisonAddressDialog ref="pagePairDialog" :title="pagePairLabel + '页对直达链接'" :address-label="pagePairLabel + '页对直达地址'"
            description="有两份文档读取权限的人可以打开链接。文件保存版本变化后，需要重新生成链接。" />
        <WordPagePairPdfDialog ref="pagePdfDialog" :locate="locateExportPagePair" @save-collection="savePageCollection" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowReactive, shallowRef, watch } from 'vue';
import { useRouter } from 'vue-router';
import { message, request } from '@/api/http.js';
import { useComparisonReview } from '@/hooks/useComparisonReview.js';
import { useComparisonNotes } from '@/hooks/useComparisonNotes.js';
import { useComparisonFullscreen } from '@/hooks/useComparisonFullscreen.js';
import { createComparisonPositionWriter } from '@/hooks/useComparisonPosition.js';
import { checkDifferenceTarget, isLinkedWordComparison } from '@/utils/comparisonDifferenceLink.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { hasWordTextCounts } from '@/utils/wordTextMetrics.js';
import { wordPdfPagePairLimit } from '@/utils/wordComparisonPages.js';
import ComparisonDownloadMenu from './ComparisonDownloadMenu.vue';
import ComparisonColumns from './ComparisonColumns.vue';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';
import ComparisonMarkedWorkspace from './ComparisonMarkedWorkspace.vue';
import ComparisonProperties from './ComparisonProperties.vue';
import ComparisonTextStatistics from './ComparisonTextStatistics.vue';
import ComparisonOriginalWorkspace from './ComparisonOriginalWorkspace.vue';
import ComparisonAddressDialog from './ComparisonAddressDialog.vue';
import WordPagePairPdfDialog from './WordPagePairPdfDialog.vue';
import { wordComparisonPageAddress, wordComparisonPageFingerprint } from '@/utils/wordComparisonPageLink.js';
import { readWordComparePreferences, saveWordComparePreferences, wordCompareDefaults } from '@/utils/wordComparePreferences.js';

/** 默认在两份 Word 原版式副本内展示差异，其他视图与下载沿用该对快照。@author WangYunL */
const props = defineProps({
    comparison: { type: Object, required: true },
    inline: Boolean,
    canChangeFiles: Boolean
});
const emit = defineEmits(['closed', 'change-files']);
const modes = [
    { key: 'marked', label: '原位标记' },
    { key: 'differences', label: '文字对照' },
    { key: 'properties', label: '文档属性' },
    { key: 'statistics', label: '正文统计' },
    { key: 'originals', label: '未标记原文' },
    { key: 'revisions', label: '修订视图' }
];
const mode = ref(props.comparison.wordPageLink?.view || 'marked');
const router = useRouter();
const pagePairDialog = ref(null);
const pagePdfDialog = ref(null);
/** 页对暂存随当前快照使用，原位标记和原文各自记录实际页码。@author WangYunL */
const collectedPagePairs = shallowReactive({ marked: [], originals: [] });
const pageCaptureNotice = ref('');
const pagePairLabel = ref('原文');
const sharingPagePair = ref(false);
let pendingPageLink = props.comparison.wordPageLink;
const changingView = ref(false);
const markedWorkspace = ref(null);
const originalWorkspace = ref(null);
const pendingReading = shallowRef(null);
let readingSnapshot;
const workspaceFor = view => view === 'marked' ? markedWorkspace.value : view === 'originals' ? originalWorkspace.value : null;
/** 单侧阅读是本次比较的临时布局，原位标记与未标记原文共用。@author WangYunL */
const focusSide = ref('');
const hasWordPair = computed(() => mode.value === 'marked' || mode.value === 'originals');
const chapterTarget = shallowRef(null);
watch(mode, value => {
    if (value !== 'marked') chapterTarget.value = null;
    pageCaptureNotice.value = '';
});
const preferences = readWordComparePreferences();
const splitRatio = ref(preferences.splitRatio);
const listWidth = ref(preferences.listWidth);
const linked = ref(preferences.linked);
const syncMode = ref(preferences.syncMode);
const zoomPreference = ref('independent');
const defaultLayout = computed(() => !focusSide.value && splitRatio.value === wordCompareDefaults.splitRatio &&
    listWidth.value === wordCompareDefaults.listWidth && linked.value === wordCompareDefaults.linked
    && syncMode.value === wordCompareDefaults.syncMode && zoomPreference.value === 'independent');
watch([splitRatio, listWidth, linked, syncMode], ([ratio, width, enabled, alignment]) => {
    saveWordComparePreferences({ splitRatio: ratio, listWidth: width, linked: enabled, syncMode: alignment });
});

/** 恢复默认布局时仅更新查看偏好，当前比较会话继续使用。@author WangYunL */
function resetLayout() {
    focusSide.value = '';
    splitRatio.value = wordCompareDefaults.splitRatio;
    listWidth.value = wordCompareDefaults.listWidth;
    linked.value = wordCompareDefaults.linked;
    syncMode.value = wordCompareDefaults.syncMode;
    zoomPreference.value = 'independent';
}
const title = ref(null);
const session = shallowRef(null);
const sessionError = ref('');
const downloadError = ref('');
const reverseError = ref('');
const reversing = ref(false);
const reversed = ref(false);
const pinState = shallowRef(null);
const pinBusy = ref(false);
const pinError = ref('');
const { fullscreenSupported, fullscreen, fullscreenBusy, anotherFullscreen, fullscreenError, toggleFullscreen } = useComparisonFullscreen();
const resumePosition = ref(props.comparison.resumePosition === true);
const positionError = ref('');
const linkedChange = ref('');
const linkNotice = ref('');
const abort = new AbortController();
let opening = false;
let pendingLink = props.comparison.differenceLink;

/** 每次选择文件快照时建立独立视图缓存，防止旧请求在重开后覆盖新结果。@author WangYunL */
function emptyView() {
    return shallowReactive({ data: null, loading: false, error: '', expired: false });
}

/** 各对照数据独立按需请求，切回原位标记继续使用同一对快照。@author WangYunL */
const viewRequests = {
    marked: { path: 'marked-originals', loading: '正在为原稿和新版标记差异…', error: '暂时无法生成标记文档，请重试。' },
    differences: { path: 'side-by-side', loading: '正在生成文字对照…', error: '暂时无法生成文字对照，请重试。' },
    properties: { path: 'properties', loading: '正在核对已保存的文档属性…', error: '暂时无法核对文档属性，请重试。' },
    statistics: { path: 'text-statistics', loading: '正在核对两稿的正文统计…', error: '暂时无法核对正文统计，请重试。' }
};
const views = shallowReactive({ marked: emptyView(), differences: emptyView(), properties: emptyView(), statistics: emptyView() });
const activeView = computed(() => views[mode.value]);
/** 查看辅助数据时保留原位画布的尺寸和状态，其他 Word 视图按需换用编辑器。@author WangYunL */
const retainMarked = computed(() => views.marked.data && Boolean(activeView.value));
const backLabel = computed(() => props.comparison.fromHistory ? '返回版本记录' : (props.inline ? '关闭编辑区' : '返回列表'));

/** 两侧的标识、历史摘要和标题一起换位，当前方向决定下载与核对请求。@author WangYunL */
const orderedComparison = computed(() => {
    const comparison = props.comparison;
    if (!reversed.value) return comparison;
    return {
        ...comparison,
        originalFileId: comparison.revisedFileId,
        originalRevisionId: comparison.revisedRevisionId,
        originalName: comparison.revisedName,
        revisedFileId: comparison.originalFileId,
        revisedRevisionId: comparison.originalRevisionId,
        revisedName: comparison.originalName,
        catalogSelection: comparison.catalogSelection
            ? { original: comparison.catalogSelection.revised, revised: comparison.catalogSelection.original }
            : undefined,
        outputName: comparison.fromHistory ? comparison.outputName : comparison.catalogSelection?.original?.name || comparison.originalName
    };
});
const ids = computed(() => {
    const { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId } = orderedComparison.value;
    return { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId };
});
const displayComparison = computed(() => {
    const comparison = orderedComparison.value;
    if (!isLinkedWordComparison(comparison) || !session.value) return comparison;
    const originalName = session.value.config?.document?.title || '原稿';
    const revisedName = session.value.revisedConfig?.document?.title || '新版';
    return { ...comparison, originalName, revisedName, outputName: revisedName };
});
const downloadPair = computed(() => session.value ? { ...displayComparison.value, previewKey: session.value.previewKey } : null);
const snapshotRequest = computed(() => session.value ? { ...ids.value, previewKey: session.value.previewKey } : null);
// 清稿标题取自实际签发的快照，包括从版本记录或差异链接打开的比较。@author WangYunL
const cleanPair = computed(() => session.value ? {
    ...snapshotRequest.value,
    originalName: session.value.config.document?.title || displayComparison.value.originalName,
    revisedName: session.value.revisedConfig?.document?.title || displayComparison.value.revisedName
} : null);
const writePosition = createComparisonPositionWriter((failure, position) => {
    if (!abort.signal.aborted && position.previewKey === snapshotRequest.value?.previewKey) {
        positionError.value = message(failure, '暂未保存续看位置。');
    }
});
const reviewContext = computed(() => views.marked.data?.manifest?.changes?.length ? snapshotRequest.value : null);
const { reviewed, pending: reviewPending, batchPending: reviewBatchPending, loaded: reviewReady, loading: reviewLoading,
    error: reviewError, load: loadReview, toggle: toggleReview, batch: batchReview } = useComparisonReview(reviewContext);
const { notes, ready: notesReady, loading: notesLoading, error: notesError, load: loadNotes, save: saveNote } = useComparisonNotes(reviewContext);
// 未标记原文使用各自的源快照；带书签的标记副本由差异工作区单独管理。@author WangYunL
const originals = computed(() => [
    { key: 'original', label: '原稿', name: displayComparison.value.originalName,
        config: session.value?.originalsConfig?.original || session.value?.config, navigation: Boolean(session.value?.originalsConfig?.original) },
    { key: 'revised', label: '新版', name: displayComparison.value.revisedName,
        config: session.value?.originalsConfig?.revised || session.value?.revisedConfig, navigation: Boolean(session.value?.originalsConfig?.revised) }
]);

/** 在收到实际定位回执后保存位置，切换比较视图时继续使用同一个写入队列。@author WangYunL */
function rememberPosition(changeId) {
    if (!snapshotRequest.value) return;
    positionError.value = '';
    void writePosition(snapshotRequest.value, changeId);
}

async function openSession() {
    if (opening || reversing.value || pinBusy.value) return;
    opening = true;
    session.value = null;
    resetViews();
    reverseError.value = '';
    try {
        // 从新浏览器直接打开时，先取得工作台的身份和 CSRF 凭据，再提交比较。@author WangYunL
        if (isLinkedWordComparison(props.comparison)) await request('session', { signal: abort.signal });
        if (abort.signal.aborted) return;
        const data = await request('onlyoffice/compare/preview', { method: 'POST', json: ids.value, signal: abort.signal });
        if (abort.signal.aborted) return;
        const next = requireSession(data);
        if (pendingPageLink) await verifyPagePair(next, pendingPageLink);
        if (abort.signal.aborted) return;
        activateSession(next);
        void loadView();
    } catch (failure) {
        if (!abort.signal.aborted) sessionError.value = message(failure, '无法建立比较会话，请重试。');
    } finally {
        opening = false;
    }
}

function resetViews() {
    views.marked = emptyView();
    views.differences = emptyView();
    views.properties = emptyView();
    views.statistics = emptyView();
    chapterTarget.value = null;
    sessionError.value = '';
    downloadError.value = '';
    positionError.value = '';
    linkedChange.value = '';
    linkNotice.value = '';
    pinState.value = null;
    pinError.value = '';
    readingSnapshot = null;
    pendingReading.value = null;
    collectedPagePairs.marked = [];
    collectedPagePairs.originals = [];
    pageCaptureNotice.value = '';
    pagePdfDialog.value?.dismiss();
}

/** 在视图离开前捕获两侧独立位置，同一文件对切换时才带入下一视图。@author WangYunL */
async function changeView(target) {
    if (changingView.value || target === mode.value) return;
    const currentSession = session.value;
    const workspace = workspaceFor(mode.value);
    changingView.value = true;
    try {
        const captured = await workspace?.captureReadingPosition();
        if (abort.signal.aborted || session.value !== currentSession) return;
        if (captured && Object.keys(captured).length) readingSnapshot = captured;
        queueReadingPosition(target);
        mode.value = target;
        void loadView();
    } finally {
        changingView.value = false;
    }
}

function queueReadingPosition(target) {
    const pairTarget = target === 'marked' || target === 'originals';
    pendingReading.value = pairTarget && readingSnapshot ? { target, positions: readingSnapshot } : null;
}

function finishReadingPosition(positions, success) {
    if (pendingReading.value?.positions !== positions) return;
    if (pendingReading.value.fromLink) {
        const label = pendingReading.value.target === 'marked' ? '标记稿' : '原文';
        linkNotice.value = success ? '已定位到链接中的' + label + '页对。' : '当前版式无法打开链接中的部分页码，可按页码手动核对。';
    }
    pendingReading.value = null;
}

/** 页码只在源版本核对通过后才交给指定视图。@author WangYunL */
async function verifyPagePair(data, target) {
    try {
        const snapshot = { ...ids.value, previewKey: data.previewKey };
        const verified = await wordComparisonPageFingerprint(snapshot, target, abort.signal);
        if (abort.signal.aborted) return;
        if (verified?.fingerprint !== target.fingerprint) {
            const label = target.view === 'marked' ? '标记稿' : '原文';
            linkNotice.value = '文档保存版本已变化，请重新生成' + label + '页对链接。';
            return;
        }
        pendingReading.value = { target: target.view, fromLink: true, positions: {
            original: { exactPage: true, first: target.originalPage },
            revised: { exactPage: true, first: target.revisedPage }
        } };
    } catch (failure) {
        if (!abort.signal.aborted) linkNotice.value = message(failure, '无法核对 Word 页对链接。');
    } finally {
        pendingPageLink = null;
    }
}

/** 收集、分享和 PDF 都以点击时两侧真实可见页为准。@author WangYunL */
async function sharePagePair(format) {
    const snapshot = snapshotRequest.value;
    const view = mode.value;
    const pdf = format === 'pdf';
    if (!snapshot || sharingPagePair.value || changingView.value || reversing.value || focusSide.value || !hasWordPair.value) return;
    sharingPagePair.value = true;
    linkNotice.value = '';
    pageCaptureNotice.value = '';
    try {
        const positions = await workspaceFor(view)?.captureReadingPosition();
        if (snapshotRequest.value !== snapshot || mode.value !== view) return;
        if (!positions?.original || !positions.revised) throw new Error('请等待两侧文档打开后重试。');
        const pages = { originalPage: positions.original.first, revisedPage: positions.revised.first, view };
        if (format === 'collect') {
            collectPagePair(view, pages);
            return;
        }
        if (pdf) {
            linkNotice.value = '正在生成当前页对 PDF…';
            await downloadAttachment('onlyoffice/compare/page-pair-pdf', 'Word页对.pdf', abort.signal,
                { method: 'POST', json: { ...snapshot, ...pages } });
            if (!abort.signal.aborted && snapshotRequest.value === snapshot && mode.value === view) linkNotice.value = '';
            return;
        }
        const result = await wordComparisonPageFingerprint(snapshot, pages, abort.signal);
        if (!abort.signal.aborted && snapshotRequest.value === snapshot && mode.value === view) {
            pagePairLabel.value = view === 'marked' ? '标记稿' : '原文';
            pagePairDialog.value?.show(wordComparisonPageAddress(router, snapshot, pages, result?.fingerprint));
        }
    } catch (failure) {
        if (!abort.signal.aborted && snapshotRequest.value === snapshot && mode.value === view) {
            const fallback = {
                collect: '无法读取两栏当前页码。',
                pdf: '无法导出 Word 页对 PDF。'
            };
            linkNotice.value = message(failure, fallback[format] || '无法生成 Word 页对链接。');
        }
    } finally {
        sharingPagePair.value = false;
    }
}

/** 重复点击不会插入相同页对，手工录入仍允许按需重复编排。@author WangYunL */
function collectPagePair(view, { originalPage, revisedPage }) {
    const rows = collectedPagePairs[view];
    const label = '原稿第 ' + originalPage + ' 页 / 新版第 ' + revisedPage + ' 页';
    if (rows.some(row => row.originalPage === originalPage && row.revisedPage === revisedPage)) {
        pageCaptureNotice.value = '已收集' + label + '。';
        return;
    }
    if (rows.length >= wordPdfPagePairLimit) {
        pageCaptureNotice.value = '已收集 ' + wordPdfPagePairLimit + ' 组，可在批量导出窗口调整清单。';
        return;
    }
    collectedPagePairs[view] = [...rows, { originalPage, revisedPage }];
    pageCaptureNotice.value = '已加入' + label + '。';
}

/** 窗口中的修改只保存到打开时的比较和视图。@author WangYunL */
function savePageCollection({ source, view, rows }) {
    if (source === snapshotRequest.value && view === mode.value) {
        collectedPagePairs[view] = rows;
        pageCaptureNotice.value = rows.length ? '已保存 ' + rows.length + ' 组待导出页对。' : '已清空待导出页对。';
    }
}

/** 需要查看隐藏侧时恢复并排，复用画布现有的页码校验和跳转。@author WangYunL */
async function locateExportPagePair({ source, view, pair }) {
    const isCurrent = () => !abort.signal.aborted && source === snapshotRequest.value && view === mode.value;
    if (!isCurrent() || pendingReading.value || reversing.value || changingView.value) return false;
    if ((focusSide.value === 'original' && pair.revisedPage !== null)
        || (focusSide.value === 'revised' && pair.originalPage !== null)) {
        focusSide.value = '';
        await nextTick();
    }
    if (!isCurrent() || !await workspaceFor(view)?.locatePagePair(pair) || !isCurrent()) return false;
    const labels = [
        pair.originalPage === null ? '' : '原稿第 ' + pair.originalPage + ' 页',
        pair.revisedPage === null ? '' : '新版第 ' + pair.revisedPage + ' 页'
    ];
    pageCaptureNotice.value = '已定位到' + labels.filter(Boolean).join(' / ') + '。';
    return true;
}

/** 让原位画布就绪后定位，重新进入统计仍复用原来的章节选择。@author WangYunL */
function locateStatisticsChapters(target) {
    if (!session.value || reversing.value) return;
    chapterTarget.value = target;
    pendingReading.value = null;
    mode.value = 'marked';
    void loadView();
}

function requireSession(data) {
    if (!data?.previewKey || !data.requestedDocument?.url || !data.config || !data.documentServerUrl) {
        throw new Error('文档比较配置不完整，请重新比较。');
    }
    return data;
}

function activateSession(data) {
    session.value = data;
    pinState.value = data.recent?.key && typeof data.recent.pinned === 'boolean' ? data.recent : null;
}

/** 置顶状态独立于文档会话配置，更新时保留双栏画布和核对状态。@author WangYunL */
async function togglePin() {
    const current = pinState.value;
    if (!current || pinBusy.value || reversing.value) return;
    pinBusy.value = true;
    pinError.value = '';
    try {
        const pinned = !current.pinned;
        await request('onlyoffice/compare/recent/pin', {
            method: 'POST', json: { key: current.key, pinned }, signal: abort.signal
        });
        if (!abort.signal.aborted && pinState.value === current) pinState.value = { key: current.key, pinned };
    } catch (failure) {
        if (!abort.signal.aborted) pinError.value = message(failure, '暂时无法修改比较置顶。');
    } finally {
        pinBusy.value = false;
    }
}

/** 服务端签发反向快照成功后再替换当前视图，失败时仍可继续浏览原结果。@author WangYunL */
async function reverseComparison() {
    if (reversing.value || changingView.value || pinBusy.value || !snapshotRequest.value) return;
    const current = session.value;
    reversing.value = true;
    reverseError.value = '';
    try {
        const data = await request('onlyoffice/compare/reverse', {
            method: 'POST', json: snapshotRequest.value, signal: abort.signal
        });
        if (abort.signal.aborted) return;
        const next = requireSession(data);
        const captured = await workspaceFor(mode.value)?.captureReadingPosition();
        if (abort.signal.aborted || current !== session.value) return;
        const previous = captured && Object.keys(captured).length ? captured : readingSnapshot;
        pendingLink = null;
        resumePosition.value = false;
        resetViews();
        reversed.value = !reversed.value;
        // 反向会话仍查看同一对快照，阅读侧和进度随文件一起换位。@author WangYunL
        if (previous) {
            readingSnapshot = { original: previous.revised, revised: previous.original };
            queueReadingPosition(mode.value);
        }
        if (focusSide.value) focusSide.value = focusSide.value === 'original' ? 'revised' : 'original';
        activateSession(next);
        void loadView();
    } catch (failure) {
        if (!abort.signal.aborted) reverseError.value = message(failure, '暂时无法交换原稿和新版。');
    } finally {
        reversing.value = false;
    }
}

/** 原位标记与文字投影分别按需生成；切换时保留返回值，同一视图的并发操作共用一次请求。@author WangYunL */
async function loadView() {
    const selectedMode = mode.value;
    const state = activeView.value;
    const source = snapshotRequest.value;
    if (!state || state.loading || state.data || !source) return;
    const view = viewRequests[selectedMode];
    state.loading = true;
    state.error = '';
    state.expired = false;
    try {
        const result = await request('onlyoffice/compare/' + view.path, {
            method: 'POST', json: source, signal: abort.signal
        });
        if (abort.signal.aborted || snapshotRequest.value?.previewKey !== source.previewKey) return;
        if (selectedMode === 'marked') {
            if (!result?.originalConfig?.document?.url || !result?.revisedConfig?.document?.url) {
                throw new Error('未取得两份标记文档，请重试。');
            }
            await verifyLinkedChange(source);
            if (abort.signal.aborted) return;
            state.data = result;
        } else if (selectedMode === 'statistics') {
            if (!hasWordTextCounts(result?.original) || !hasWordTextCounts(result?.revised)) {
                throw new Error('文档服务返回了无效的正文统计。');
            }
            state.data = result;
        } else {
            if (!Array.isArray(result?.rows)) throw new Error('文档服务返回了无效的对照数据。');
            state.data = selectedMode === 'properties' ? result : result.rows;
        }
    } catch (failure) {
        if (abort.signal.aborted) return;
        state.expired = failure?.status === 409;
        state.error = message(failure, view.error);
    } finally {
        state.loading = false;
    }
}

/** 核对当前实际快照后才允许两栏定位，失效时继续展示当前版本。@author WangYunL */
async function verifyLinkedChange(source) {
    const target = pendingLink;
    if (!target) return;
    linkedChange.value = '';
    linkNotice.value = '';
    try {
        const verified = await checkDifferenceTarget(source, target, abort.signal);
        if (pendingLink !== target || source.previewKey !== snapshotRequest.value?.previewKey) return;
        if (!abort.signal.aborted && verified?.fingerprint === target.fingerprint) linkedChange.value = target.changeId;
        else if (!abort.signal.aborted) linkNotice.value = '未能核对差异链接，可以继续浏览当前比较。';
    } catch (failure) {
        if (!abort.signal.aborted && pendingLink === target && source.previewKey === snapshotRequest.value?.previewKey) {
            linkNotice.value = message(failure, '未能核对差异链接，可以继续浏览当前比较。');
        }
    }
}

function finishLinkedChange() {
    pendingLink = null;
    linkedChange.value = '';
}

function close() {
    emit('closed', { key: session.value?.key, follow: false });
}

/** 原位副本取件失败时重新签发两栏配置；预览已过期时转入重新比较流程。@author WangYunL */
function refreshMarked() {
    views.marked.data = null;
    void loadView();
}

onMounted(() => {
    title.value?.focus();
    void openSession();
});
onBeforeUnmount(() => {
    abort.abort();
});
</script>

<style scoped>
/* 两份 Word 在各自画布展示，视图选择只占一个控件。@author WangYunL */
.compare-page, .compare-body { min-width: 0; min-height: 0; overflow: hidden; }
.compare-page--fullscreen { position: fixed; z-index: 2500; inset: 0; height: 100%; margin: 0; border: 0; border-radius: 0; }
.compare-body { position: relative; display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); }
.compare-workspace--background { position: absolute; inset: 0; visibility: hidden; pointer-events: none; }
.compare-toolbar h1 { flex: 1; margin: 0; min-width: max-content; font-size: 17px; font-weight: 650; }
.compare-modes, .compare-display { display: flex; align-items: center; gap: 8px; color: var(--office-muted); font-size: 13px; }
.compare-modes select, .compare-display select { padding: 5px 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: var(--office-control-radius); font: inherit; }
.compare-modes select:focus-visible, .compare-display select:focus-visible { outline: 2px solid var(--office-accent); }
.compare-message { display: grid; align-content: center; justify-items: center; gap: 12px; overflow: auto; padding: 16px; text-align: center; color: var(--office-muted); }
.compare-message p, .compare-error { margin: 0; }
.compare-error { flex-basis: 100%; color: var(--office-error); font-size: 13px; }
.compare-info { flex-basis: 100%; margin: 0; color: var(--office-ink); font-size: 13px; }
.revision-caption { margin: 0; padding: 8px 14px; border-bottom: 1px solid var(--office-line); font-size: 14px; font-weight: 500; line-height: 1.5; overflow-wrap: anywhere; max-height: 25dvh; overflow-y: auto; }
.revision-caption strong { margin-inline-end: 8px; }
.revision-view { display: grid; grid-template-rows: auto minmax(0,1fr); min-height: 0; }
.revision-caption { display: flex; gap: 4px 20px; flex-wrap: wrap; }
@media (max-width: 700px) {
    .compare-modes, .compare-display { order: 1; flex-basis: 100%; }
    .compare-modes select, .compare-display select { flex: 1; }
    .compare-downloads { order: 2; }
    .compare-error, .compare-info { order: 2; }
}
</style>
