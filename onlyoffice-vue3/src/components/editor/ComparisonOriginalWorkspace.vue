<template>
    <section class="original-workspace" aria-label="未标记原文对照">
        <div class="original-tools">
            <label><input v-model="linked" type="checkbox" :disabled="!canFollow">滚动联动</label>
            <label>对齐方式
                <select :value="alignment === 'page' ? 'page' : 'scroll'" :disabled="pageBusy" aria-label="原文对齐方式"
                    @change="alignment = $event.target.value">
                    <option value="scroll">同步滚动</option>
                    <option value="page">按页同步</option>
                </select>
            </label>
            <label :title="bothReady && !zoomReady ? '可在两侧 Word 状态栏分别缩放' : undefined">双栏缩放
                <select :value="zoomMode" :disabled="!zoomReady || zoomBusy || pageBusy || finding > 0" aria-label="双栏缩放" @change="zoomPair($event.target.value, lastSide)">
                    <option value="independent">各侧独立</option>
                    <option value="width">适合页宽</option>
                    <option value="page">适合整页</option>
                    <option v-for="preset in displayedZoomPresets" :key="preset" :value="preset">{{ preset }}%</option>
                </select>
            </label>
            <WordPairPageActions v-if="canJumpPage" :stepper="pageStepper" :disabled="navigationBusy" label="原文快速翻页"
                @navigate="navigatePages($event, true)" @move-history="moveThroughPageHistory">
                <button ref="pageToggle" type="button" :aria-expanded="pageOpen" :aria-controls="pageId"
                    @click="togglePage">跳到页码</button>
            </WordPairPageActions>
            <button ref="findToggle" type="button" :aria-expanded="findOpen" :aria-controls="findId"
                :disabled="!findReady && !findOpen" @click="toggleFind">查找两栏</button>
            <span role="status">{{ status }}</span>
            <span v-if="alignmentNotice" role="status">{{ alignmentNotice }}</span>
            <span v-if="zoomNotice" role="status">{{ zoomNotice }}</span>
            <span v-if="pageNotice" role="status">{{ pageNotice }}</span>
            <form v-if="pageOpen" :id="pageId" ref="pageForm" class="original-page-jump" aria-label="按页码跳转"
                @submit.prevent="jumpPages" @keydown.esc.stop="closePage">
                <label v-for="side in sides" :key="side.key">
                    {{ side.label }}页码
                    <input v-model.trim="pageValues[side.key]" type="text" inputmode="numeric" maxlength="8"
                        :disabled="!pageLimit[side.key] || pageBusy" :placeholder="pageLimit[side.key] ? '1–' + pageLimit[side.key] : '暂不可用'"
                        :aria-invalid="attempted && invalidPage(side.key) ? 'true' : undefined" @input="clearPageNotice">
                </label>
                <button type="submit" :disabled="pageBusy || zoomBusy || finding > 0">跳转</button>
                <span>留空的一侧保持原位</span>
                <WordSamePageJump v-if="!focusSide && sharedPageLimit" :max-page="sharedPageLimit" :disabled="navigationBusy"
                    @jump="navigatePages(pageStepper.pairTargets({ originalPage: $event, revisedPage: $event }), true)" />
            </form>
            <ComparisonFindBar v-if="findOpen" :id="findId" ref="findBar" :ready="findReady && !pageBusy && !zoomBusy"
                :find="findText" :clear="clearFind" @close="closeFind" />
        </div>
        <WordComparisonSplit v-model="splitRatio" :sides="sides" :focus-side="focusSide" label="原稿与新版原文">
            <template #heading="{ side }">
                <h2 class="original-heading"><strong>{{ side.label }}</strong><WordComparisonFileName :label="side.label" :name="side.name" />
                    <small v-if="pageStates[side.key]">{{ wordComparisonPageLabel(pageStates[side.key]) }}</small>
                    <button v-if="!focusSide && pageStates.original && pageStates.revised" type="button" class="original-align"
                        :aria-label="'以' + side.label + '为基准对齐'" :disabled="!bothReady || pageBusy || zoomBusy || finding > 0"
                        @click="alignFrom(side.key)">对齐到此侧</button>
                </h2>
            </template>
            <template #pane="{ side }">
                <ComparisonDocumentViewer v-if="side.config" :ref="el => viewers[side.key] = el" :server="server"
                    :config="side.config" :label="side.label" :anchors="side.navigation ? noAnchors : undefined"
                    :linked="linked && canFollow" :sync-mode="syncMode" @close="emit('close')"
                    @navigation-ready="ready[side.key] = $event" @navigation-error="failed[side.key] = true"
                    @scroll-ready="continuous[side.key] = $event" @page-limit="pageLimit[side.key] = $event"
                    @page-state="pageStates[side.key] = $event"
                    @zoom-ready="setZoomReady(side.key, $event)" @zoom-change="followZoom(side.key, $event)"
                    @find-ready="findSupport[side.key] = $event" @find-reset="findBar?.resetSide(side.key)"
                    @viewport-change="followScroll(side.key, $event)"
                    @anchor-change="(_, page, sourceCount) => followPage(side.key, page, sourceCount)" />
                <p v-else class="original-missing" role="alert">缺少原文查看配置，请更新比较服务后重试。</p>
            </template>
        </WordComparisonSplit>
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, useId, watch } from 'vue';
import { useWordPairZoom } from '@/hooks/useWordPairZoom.js';
import { captureWordPairReadingPosition, useWordPairReadingPosition } from '@/hooks/useWordPairReadingPosition.js';
import { useWordPairPageStepper } from '@/hooks/useWordPairPageStepper.js';
import { parseWordComparisonPage, wordComparisonPageLabel } from '@/utils/wordComparisonPages.js';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';
import ComparisonFindBar from './ComparisonFindBar.vue';
import WordComparisonSplit from './WordComparisonSplit.vue';
import WordComparisonFileName from './WordComparisonFileName.vue';
import WordPairPageActions from './WordPairPageActions.vue';
import WordSamePageJump from './WordSamePageJump.vue';

/** 原始快照没有比较书签，复用进度同步与跨页跟随。@author WangYunL */
const props = defineProps({ sides: { type: Array, required: true }, server: { type: String, required: true }, focusSide: String, readingPosition: Object });
const emit = defineEmits(['close', 'reading-restored']);
const linked = defineModel('linked', { type: Boolean, default: true });
const splitRatio = defineModel('splitRatio', { type: Number, default: 50 });
/** 两种视图共享页码与进度偏好，原文没有可对应的内容锚点。@author WangYunL */
const alignment = defineModel('alignment', { type: String, default: 'scroll' });
const zoomPreference = defineModel('zoomPreference', { type: String, default: 'independent' });
const noAnchors = [];
const viewers = {};
const ready = reactive({ original: false, revised: false });
const failed = reactive({ original: false, revised: false });
const continuous = reactive({ original: false, revised: false });
const pageLimit = reactive({ original: 0, revised: 0 });
const pageStates = reactive({ original: null, revised: null });
const pageValues = reactive({ original: '', revised: '' });
const pageId = useId();
const pageOpen = ref(false);
const pageBusy = ref(false);
const pageNotice = ref('');
const alignmentNotice = ref('');
const attempted = ref(false);
const pageForm = ref(null);
const pageToggle = ref(null);
const findId = useId();
const findToggle = ref(null);
const findBar = ref(null);
const findOpen = ref(false);
const finding = ref(0);
const findSupport = reactive({ original: false, revised: false });
const canJumpPage = computed(() => Boolean(pageLimit.original || pageLimit.revised));
const pageStepper = useWordPairPageStepper(viewers, pageStates, pageLimit, () => props.sides, () => props.focusSide);
const sharedPageLimit = computed(() => Math.min(pageLimit.original, pageLimit.revised));
const syncMode = computed(() => alignment.value !== 'page' && continuous.original && continuous.revised ? 'scroll' : 'page');
const bothReady = computed(() => ready.original && ready.revised);
const findReady = computed(() => bothReady.value && findSupport.original && findSupport.revised);
const canFollow = computed(() => bothReady.value &&
    (syncMode.value === 'scroll' || Boolean(pageLimit.original && pageLimit.revised)));
const status = computed(() => {
    if (canFollow.value) {
        if (!linked.value) return '两侧可独立浏览';
        return syncMode.value === 'scroll' ? '两侧按阅读进度同步' : '按页跟随，页内位置独立';
    }
    return failed.original || failed.revised || !props.sides.every(side => side.navigation)
        ? '当前文档服务暂不支持原文联动' : '正在准备原文联动…';
});
let lastSide = 'original';
let pageTimer;
let disposed = false;
const { zoomBusy, zoomNotice, zoomMode, zoomReady, displayedZoomPresets, setZoomReady, zoomPair } =
    useWordPairZoom(viewers, bothReady, {
        preference: zoomPreference, active: () => true, blocked: () => pageBusy.value || Boolean(finding.value),
        beforeApply: () => window.clearTimeout(pageTimer),
        afterApply: side => {
            if (linked.value && !props.readingPosition && canFollow.value && syncMode.value === 'scroll') viewers[side]?.reportCurrentPosition();
        }
    });
const navigationBusy = computed(() => pageBusy.value || zoomBusy.value || finding.value > 0);

const otherSide = side => side === 'original' ? 'revised' : 'original';

/** 手动对齐只移动另一侧，保持开关状态与基准侧视口。@author WangYunL */
async function alignFrom(side) {
    if (!bothReady.value || pageBusy.value || zoomBusy.value || finding.value || props.focusSide) return;
    window.clearTimeout(pageTimer);
    lastSide = side;
    pageBusy.value = true;
    alignmentNotice.value = '正在对齐另一侧…';
    try {
        const position = await viewers[side]?.readVisiblePages();
        const target = viewers[otherSide(side)];
        if (disposed) return;
        let method = '';
        if (syncMode.value === 'scroll' && Number.isFinite(position?.progress) && await target?.alignScroll(position.progress)) {
            method = '按阅读进度';
        } else if (position && await target?.navigateToPage(position.first - 1, position.count)) {
            method = '按页';
        }
        if (!disposed) alignmentNotice.value = method ? '已' + method + '对齐另一侧。' : '未能对齐，请重试或手动跳页。';
    } finally {
        if (!disposed) pageBusy.value = false;
    }
}

function followScroll(side, progress) {
    if (zoomBusy.value || pageBusy.value || finding.value) return;
    lastSide = side;
    if (linked.value && canFollow.value && !props.readingPosition && syncMode.value === 'scroll') {
        viewers[otherSide(side)]?.syncScroll(progress);
    }
}

function followPage(side, page, sourceCount) {
    if (zoomBusy.value || pageBusy.value || finding.value) return;
    lastSide = side;
    if (!linked.value || !canFollow.value || props.readingPosition || syncMode.value !== 'page' || !Number.isInteger(page) || !sourceCount) return;
    window.clearTimeout(pageTimer);
    pageTimer = window.setTimeout(() => {
        void viewers[otherSide(side)]?.navigateToPage(page, sourceCount, true);
    }, 120);
}

/** 联合模式也跟随 Word 状态栏的缩放，独立模式只记住当前阅读侧。@author WangYunL */
function followZoom(side, value) {
    lastSide = side;
    if (!pageBusy.value && !finding.value && zoomMode.value !== 'independent' && value !== zoomMode.value) void zoomPair(value, side);
}

async function togglePage() {
    if (pageOpen.value) return closePage();
    findOpen.value = false;
    pageOpen.value = true;
    await nextTick();
    pageForm.value?.querySelector('input:not(:disabled)')?.focus();
}

function closePage() {
    pageOpen.value = false;
    pageToggle.value?.focus();
}

function clearPageNotice() {
    attempted.value = false;
    pageNotice.value = '';
}

function invalidPage(side) {
    return pageValues[side] && !parseWordComparisonPage(pageValues[side], pageLimit[side]);
}

/** 显式跳页只操作已填写的画布，等待回执期间暂停自动跟随。@author WangYunL */
async function jumpPages() {
    if (pageBusy.value || zoomBusy.value || finding.value) return;
    attempted.value = true;
    const targets = props.sides.filter(side => pageValues[side.key]);
    const invalid = targets.find(side => invalidPage(side.key));
    if (invalid || !targets.length) {
        pageNotice.value = invalid ? invalid.label + '页码须在 1–' + pageLimit[invalid.key] + ' 之间' : '请输入至少一侧页码';
        return;
    }
    return navigatePages(targets.map(side => ({ ...side, page: parseWordComparisonPage(pageValues[side.key], pageLimit[side.key]) })));
}

async function navigatePages(targets, stepping = false) {
    if (!targets.length || pageBusy.value || zoomBusy.value || finding.value) return;
    window.clearTimeout(pageTimer);
    pageBusy.value = true;
    pageNotice.value = '正在跳转页码…';
    const results = await pageStepper.jumpWithReturn(targets);
    if (disposed) return;
    pageBusy.value = false;
    const failures = targets.filter((side, index) => !results[index]);
    if (results.some(Boolean)) lastSide = targets[results.lastIndexOf(true)].key;
    pageNotice.value = failures.length ? failures.map(side => side.label).join('、') + '未能确认目标页，请重试。'
        : stepping ? targets.map(side => side.label + '第 ' + side.page + ' 页').join(' · ') : '已跳转到指定页';
    return failures.length === 0;
}

/** 恢复阅读位置时暂停联动，避免另一侧被程序滚动带走。@author WangYunL */
async function moveThroughPageHistory(forward) {
    if (navigationBusy.value) return;
    window.clearTimeout(pageTimer);
    pageBusy.value = true;
    const destination = forward ? '跳页后的位置' : '跳页前的位置';
    pageNotice.value = '正在前往' + destination + '…';
    try {
        const returned = await pageStepper.moveThroughJumpHistory(forward);
        if (!disposed) pageNotice.value = returned ? '已' + (forward ? '前往' : '返回') + destination + '。' : '未能完全恢复位置，可重试或手动跳页。';
    } finally {
        if (!disposed) pageBusy.value = false;
    }
}

function toggleFind() {
    if (findOpen.value) return closeFind();
    pageOpen.value = false;
    findOpen.value = true;
}

function closeFind() {
    findOpen.value = false;
    findToggle.value?.focus();
}

/** 等待每侧自己的原生命中，暂停跟随以免另一侧把命中位置带走。@author WangYunL */
async function findText(side, query, matchCase, forward) {
    if (!findReady.value || pageBusy.value || zoomBusy.value) return null;
    finding.value++;
    window.clearTimeout(pageTimer);
    try {
        return await viewers[side]?.findText(query, matchCase, forward);
    } finally {
        finding.value--;
    }
}

function clearFind(side) {
    viewers[side]?.clearFind();
}

watch([linked, canFollow, syncMode], async (_, __, onCleanup) => {
    window.clearTimeout(pageTimer);
    if (!linked.value || !canFollow.value || pageBusy.value || finding.value || props.readingPosition) return;
    let cancelled = false;
    onCleanup(() => { cancelled = true; });
    await nextTick();
    if (!cancelled) viewers[lastSide]?.reportCurrentPosition();
});
useWordPairReadingPosition(viewers, {
    saved: () => props.readingPosition, ready: () => bothReady.value,
    blocked: () => pageBusy.value || zoomBusy.value || Boolean(finding.value),
    independentZoom: () => zoomPreference.value === 'independent',
    begin: () => { window.clearTimeout(pageTimer); pageBusy.value = true; },
    end: (positions, success) => { pageBusy.value = false; emit('reading-restored', positions, success); }
});
defineExpose({
    captureReadingPosition: () => captureWordPairReadingPosition(viewers, props.focusSide),
    locatePagePair: pair => navigatePages(pageStepper.pairTargets(pair))
});
onBeforeUnmount(() => {
    disposed = true;
    window.clearTimeout(pageTimer);
});
</script>

<style scoped>
.original-workspace { display: grid; grid-template-rows: auto minmax(0, 1fr); min-width: 0; min-height: 0; }
.original-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 14px; padding: 8px 14px; border-bottom: 1px solid var(--office-line); font-size: 13px; }
.original-tools label { display: inline-flex; align-items: center; gap: 5px; }
.original-tools select { color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px; padding: 4px 6px; }
.original-tools span, .original-missing { color: var(--office-muted); }
.original-heading { display: flex; align-items: baseline; gap: 8px; min-width: 0; margin: 0; padding: 8px 14px; border-bottom: 1px solid var(--office-line); font-size: 14px; font-weight: 500; line-height: 1.5; max-height: 25dvh; overflow: auto; }
.original-heading span { min-width: 0; overflow-wrap: anywhere; }
.original-heading small { flex: none; color: var(--office-muted); font-size: 12px; }
.original-tools button, .original-page-jump input, .original-align { color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px; padding: 4px 6px; }
.original-align { flex: none; font-size: 12px; white-space: nowrap; }
.original-page-jump { flex: 1 0 100%; display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.original-page-jump input { width: 5rem; }
@container word-compare-pane (max-width: 32rem) {
    .original-heading { flex-wrap: wrap; }
    .original-heading span { order: 1; flex: 0 0 100%; }
}
.original-missing { padding: 12px 14px; }
</style>
