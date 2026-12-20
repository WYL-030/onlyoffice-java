<template>
    <ElDialog v-model="visible" title="PPTX 放映前检查" width="min(1180px, calc(100% - 24px))" top="6vh" class="document-dialog"
        append-to-body destroy-on-close @close="close">
        <p v-if="file" class="inspection-file">{{ file.name }}</p>
        <p v-if="locationNotice" class="form-help" role="status">{{ locationNotice }}</p>
        <label class="inspection-note-choice"><input v-model="includeNotes" type="checkbox" :disabled="loading" @change="toggleNotes">检查讲稿</label>
        <label class="inspection-note-choice"><input v-model="includeTitles" type="checkbox" :disabled="loading" @change="toggleTitles">检查标题</label>
        <label class="inspection-note-choice"><input v-model="includeLinks" type="checkbox" :disabled="loading" @change="toggleLinks">查看链接清单</label>
        <p v-if="loading" class="form-help" role="status">正在检查幻灯片并生成预览…</p>
        <div v-else-if="error" class="inspection-error" role="alert">
            <p class="document-dialog__error">{{ error }}</p><ElButton @click="load">重新检查</ElButton>
        </div>
        <template v-else-if="pages.length">
            <div class="inspection-toolbar">
                <p role="status">已检查 {{ pages.length }} 张<span v-if="hiddenCount"> · {{ hiddenCount }} 张隐藏</span> · 当前显示 {{ shownPages.length }} 张、{{ visibleTotal }} 项</p>
                <span v-if="includeNotes" role="status">可放映页已有讲稿 {{ preparedNotes }} / {{ pages.length - hiddenCount }} 张</span>
                <label>检查项
                    <select v-model="selectedType">
                        <option value="all">全部检查项</option>
                        <option v-for="[code, label] in availableTypes" :key="code" :value="code">{{ label }}</option>
                    </select>
                </label>
                <label><input v-model="onlyFindings" type="checkbox">只看有问题的页</label>
                <label v-if="hiddenCount"><input v-model="showHidden" type="checkbox">包含隐藏页</label>
                <ElButton :disabled="!visibleTotal && !shownPages.some(page => page.partial)" @click="exportCsv">导出当前清单</ElButton>
                <ElButton :disabled="!visibleTotal || !sourceRevision" @click="openIssueHandout">导出问题页讲义</ElButton>
                <ElButton v-if="altDraftCount" :disabled="!sourceRevision" @click="altTextDialog?.showReview()">核对替代文字（{{ altDraftCount }}）</ElButton>
                <ElButton :disabled="!sourceRevision" @click="visibilityDialog?.show(file, sourceRevision, pages)">设置放映显隐</ElButton>
            </div>
            <div class="inspection-toolbar inspection-slide-scope" role="group" aria-label="筛选来源幻灯片">
                <label>幻灯片范围
                    <input v-model.trim="slideRange" type="text" :maxlength="pdfPageRangeLimit" placeholder="例如 2-5,9"
                        aria-label="幻灯片范围" :aria-invalid="Boolean(slideSelection.error)"
                        :aria-describedby="slideSelection.error ? 'inspection-range-error' : undefined">
                </label>
                <label>标题
                    <input v-model.trim="titleQuery" type="search" maxlength="160" placeholder="搜索页标题" aria-label="搜索幻灯片标题">
                </label>
                <ElButton link :disabled="!slideRange && !titleQuery" @click="clearSlideScope">清除页筛选</ElButton>
            </div>
            <p v-if="slideSelection.error" id="inspection-range-error" class="document-dialog__error" role="alert">{{ slideSelection.error }}</p>
            <div class="inspection-toolbar inspection-finding-toolbar" role="search" aria-label="检查问题搜索与定位">
                <label>搜索问题
                    <input v-model.trim="findingQuery" type="search" maxlength="160" placeholder="标题、对象、类型或说明">
                </label>
                <ElButton :disabled="!canMoveFinding(-1)" @click="moveFinding(-1)">上一项</ElButton>
                <ElButton :disabled="!canMoveFinding(1)" @click="moveFinding(1)">下一项</ElButton>
                <span v-if="findingPosition >= 0" role="status">第 {{ findingPosition + 1 }} / {{ visibleTotal }} 项</span>
                <ElButton v-if="findingLink" @click="copyFindingLink">复制问题链接</ElButton>
                <span v-if="copyNotice" role="status">{{ copyNotice }}</span>
                <small v-if="findingQuery && shownPages.some(page => page.partial)" class="form-help">超出清单上限的问题待人工核对。</small>
            </div>
            <label v-if="fallbackLink" class="inspection-copy-link">问题链接
                <input ref="copyField" :value="fallbackLink" readonly @focus="$event.target.select()">
            </label>
            <div v-if="includeNotes" class="inspection-toolbar inspection-notes-toolbar">
                <label>讲稿
                    <select v-model="noteState" aria-label="讲稿状态">
                        <option value="all">全部状态</option>
                        <option value="prepared">已有讲稿</option>
                        <option value="missing">缺少讲稿</option>
                    </select>
                </label>
                <label>关键词 <input v-model.trim="noteQuery" type="search" maxlength="160" aria-label="搜索讲稿"></label>
                <ElButton :disabled="!shownPages.length" @click="exportNotes">导出讲稿 CSV</ElButton>
                <ElButton :disabled="!shownPages.length" @click="exportNotesText">导出讲稿 TXT</ElButton>
                <small v-if="hasTruncatedNotes" class="form-help">超长讲稿按已加载的节选搜索和导出。</small>
            </div>
            <div v-if="includeLinks" class="inspection-toolbar">
                <label>链接类型 <select v-model="linkKind" aria-label="放映链接类型" @change="changeLinkKind">
                    <option value="all">全部链接</option><option value="internal">页内跳转</option>
                    <option value="external">外部地址</option><option value="other">其它动作或缺失目标</option>
                </select></label>
                <label>反查目标页 <select v-model="linkTargetPage" aria-label="放映链接目标页" @change="changeLinkTarget">
                    <option :value="0">全部目标</option>
                    <option v-for="page in pages" :key="page.number" :value="page.number">
                        第 {{ page.number }} 张{{ page.hidden ? ' · 隐藏' : '' }}{{ page.title ? ' · ' + page.title : '' }}
                    </option>
                </select></label>
                <span v-if="linkTargetPage" role="status">匹配 {{ matchingLinkTotal }} 条链接 · {{ shownPages.length }} 张来源页</span>
                <small v-if="linkTargetPage && hasPartialLinks" class="form-help">部分来源页仅检查前 100 个链接。</small>
                <ElButton :disabled="!matchingLinkTotal" @click="exportLinks">导出链接 CSV</ElButton>
            </div>
            <PresentationRehearsalPanel v-if="visible && sourceRevision" :key="sourceRevision" :pages="shownPages"
                :current-page="showingTarget ? null : selected" :filename="file.name" @page="choosePage" />
            <PresentationSlideImageExport v-if="selected" ref="slideImages" :pdf="pdf" :file-name="file.name"
                :current-page="previewNumber" :pages="imagePages" />
            <div v-if="selected" class="inspection-workspace">
                <nav class="inspection-pages" aria-label="检查页清单">
                    <button v-for="page in shownPages" :key="page.number" type="button" :aria-current="selected?.number === page.number ? 'page' : undefined"
                        @click="choosePage(page.number)">
                        <strong>第 {{ page.number }} 张<span v-if="page.hidden"> · 已隐藏</span></strong>
                        <span v-if="page.title" class="inspection-slide-name">{{ page.title }}</span>
                        <small v-if="includeNotes">{{ hasPresentationNote(page.note) ? '已有讲稿' : '缺少讲稿' }}</small>
                        <small>{{ page.visibleFindings.length }} 项<span v-if="page.partial"> · 部分待核对</span></small>
                    </button>
                </nav>
                <div class="inspection-reading">
                    <div class="inspection-preview">
                        <figure ref="previewFigure" :style="{ '--inspection-ratio': previewRatio }">
                            <div v-if="activeFinding?.targetPage" class="inspection-link-preview">
                                <ElButton size="small" @click="showingTarget = !showingTarget">
                                    {{ showingTarget ? '返回第 ' + selected.number + ' 张链接位置' : '预览第 ' + activeFinding.targetPage + ' 张' + (targetIsHidden ? '隐藏页' : '') }}
                                </ElButton>
                                <span v-if="showingTarget" role="status">第 {{ previewNumber }} 张<span v-if="targetIsHidden"> · 已隐藏</span></span>
                            </div>
                            <div class="inspection-paper">
                                <canvas ref="canvas" role="img" :aria-hidden="drawing || Boolean(renderError)"
                                    :aria-label="'第 ' + previewNumber + ' 张幻灯片预览'"></canvas>
                                <span v-if="!drawing && !renderError && marker" class="inspection-marker"
                                    :class="{ 'inspection-marker--edge': marker.edge }" :style="marker.style" aria-hidden="true"></span>
                            </div>
                            <figcaption v-if="drawing || renderError || (!showingTarget && activeFinding?.box?.beyond)" role="status">
                                {{ drawing ? '正在绘制幻灯片…' : renderError || '选中对象位于页面外，标记指向最近的页边。' }}
                            </figcaption>
                        </figure>
                    </div>
                    <div class="inspection-details">
                        <h3>第 {{ selected.number }} 张的检查项</h3>
                        <p v-if="selected.partial" class="form-help">此页共发现 {{ selected.count }} 项画面或链接问题，显示前 100 项。</p>
                        <p v-if="!selected.visibleFindings.length" class="form-help">此页在当前筛选范围内没有发现问题。</p>
                        <ul v-else>
                            <li v-for="item in selected.visibleFindings" :key="item.code + item.path">
                                <button type="button" :aria-pressed="activeFinding === item" @click="chooseFinding(item)">
                                    <strong>{{ findingLabel(item) }}</strong>
                                    <span>{{ item.name }} <small v-if="item.path">· 对象 {{ item.path }}</small></span>
                                    <small v-if="item.detail">{{ item.detail }}</small>
                                </button>
                                <ElButton v-if="altTextTypes.has(item.code) && item.path && sourceRevision" link type="primary"
                                    class="inspection-alt-action"
                                    @click="editAltText(item)">
                                    填写替代文字
                                </ElButton>
                            </li>
                        </ul>
                        <p v-if="activeFinding?.path && !activeFinding.box" class="form-help" role="status">该对象的位置来自版式或无法确认，可按名称在源页核对。</p>
                        <section v-if="includeLinks && selected.linkInventory" class="inspection-link-list" aria-label="当前源页链接">
                            <h3>第 {{ selected.number }} 张的链接</h3>
                            <p v-if="selected.linkInventory.count > selected.linkInventory.links.length" class="form-help">本页仅显示前 100 个链接。</p>
                            <p v-if="!filteredLinks(selected).length" class="form-help">没有匹配的链接。</p>
                            <div v-for="(link, index) in filteredLinks(selected)" :key="index" class="inspection-link-item">
                                <strong>{{ link.label || link.owner }}</strong>
                                <span>{{ presentationLinkTarget(link.target) }}</span>
                                <small>{{ link.trigger === 'hover' ? '悬停' : '单击' }} · 对象 {{ link.position }}</small>
                                <small v-if="link.target.tooltip">{{ link.target.tooltip }}</small>
                                <ElButton v-if="link.target.slide" size="small" @click="openLinkTarget(link.target.slide)">
                                    预览目标第 {{ link.target.slide }} 张
                                </ElButton>
                            </div>
                        </section>
                        <section v-if="includeNotes" class="inspection-note" aria-label="当前源页讲稿">
                            <h3>第 {{ selected.number }} 张的讲稿</h3>
                            <pre v-if="hasPresentationNote(selected.note)"><ComparisonKeywordMark :text="selected.note.text" :query="noteQuery" /></pre>
                            <p v-else class="form-help">本页没有保存演讲者备注。</p>
                            <p v-if="selected.note?.truncated" class="form-help">讲稿过长，这里显示节选。</p>
                        </section>
                    </div>
                </div>
            </div>
            <p v-else-if="!slideSelection.error" class="inspection-empty" role="status">当前筛选范围内没有需要查看的幻灯片。</p>
        </template>
        <PresentationAltTextDialog v-if="file" ref="altTextDialog" :file="file" :revision="sourceRevision" @count="altDraftCount = $event" />
        <PresentationVisibilityCopyDialog ref="visibilityDialog" />
    </ElDialog>
</template>

<script setup>
import PresentationRehearsalPanel from './PresentationRehearsalPanel.vue';
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { useRouter } from 'vue-router';
import { message } from '@/api/http.js';
import { presentationIssueAddress } from '@/utils/presentationIssueLink.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { loadPdfApi, openPdfDocument } from '@/utils/pdfPreviewViewer.js';
import { pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import ComparisonKeywordMark from '@/components/editor/ComparisonKeywordMark.vue';
import PresentationAltTextDialog from './PresentationAltTextDialog.vue';
import PresentationVisibilityCopyDialog from './PresentationVisibilityCopyDialog.vue';
import PresentationSlideImageExport from './PresentationSlideImageExport.vue';
import { findingLabel, findingTypes, hasPresentationNote, inspectionCsv, loadPresentationInspection, matchesPresentationFinding,
    presentationIssueHandoutSelection, presentationLinks, presentationLinksCsv, presentationLinkTarget, presentationNoteCsv, presentationNotesText,
    presentationTitleFindings } from '@/utils/presentationInspection.js';

/** 文档及当前页拥有独立生命周期，关闭或换页时取消对应任务。@author WangYunL */
const visible = ref(false);
const emit = defineEmits(['issue-handout']);
const file = shallowRef(null);
const loading = ref(false);
const error = ref('');
const locationNotice = ref('');
const renderError = ref('');
const router = useRouter();
const sourceRevision = ref('');
/** 只给检查清单已经识别的替代文字问题提供填写入口。@author WangYunL */
const altTextTypes = new Set(['alt', 'chart-alt', 'diagram-alt']);
const altTextDialog = ref(null);
const visibilityDialog = ref(null);
const altDraftCount = ref(0);
const copyNotice = ref('');
const fallbackLink = ref('');
const copyField = ref(null);
const pages = shallowRef([]);
const canvas = ref(null);
const previewFigure = ref(null);
const slideImages = ref(null);
const previewRatio = ref(4 / 3);
const selectedNumber = ref(0);
const selectedType = ref('all');
const findingQuery = ref('');
const slideRange = ref('');
const titleQuery = ref('');
const onlyFindings = ref(true);
const includeNotes = ref(false);
const includeTitles = ref(false);
const includeLinks = ref(false);
const linkKind = ref('all');
const linkTargetPage = ref(0);
const noteState = ref('all');
const noteQuery = ref('');
const showHidden = ref(false);
const drawing = ref(false);
const activeFinding = shallowRef(null);
// 目标页只切换预览，源页、问题选中状态与 CSV 筛选保留。@author WangYunL
const showingTarget = ref(false);
let session;
let pdfTask;
let pdf;
let painting;
let openingTarget;

const hiddenCount = computed(() => pages.value.filter(page => page.hidden).length);
const preparedNotes = computed(() => pages.value.filter(page => !page.hidden && hasPresentationNote(page.note)).length);
const hasTruncatedNotes = computed(() => pages.value.some(page => (showHidden.value || !page.hidden) && page.note?.truncated));
const titleTypes = new Set(['missing-title', 'duplicate-title']);
const availableTypes = computed(() => Object.entries(findingTypes).filter(([code]) =>
    (includeNotes.value || code !== 'missing-note') && (includeTitles.value || !titleTypes.has(code))));
const missingNote = { code: 'missing-note', name: '演讲者备注', path: '' };
const inScope = computed(() => pages.value.filter(page => showHidden.value || !page.hidden));
const hasPartialLinks = computed(() => inScope.value.some(page =>
    page.linkInventory && page.linkInventory.count > page.linkInventory.links.length));
const titleIssues = computed(() => includeTitles.value ? presentationTitleFindings(inScope.value) : new Map());
const findingWords = computed(() => findingQuery.value.normalize('NFKC').toLocaleLowerCase().split(/\s+/u).filter(Boolean));
const slideSelection = computed(() => slideRange.value ? readPdfPageRanges(slideRange.value.normalize('NFKC'), pages.value.length) : {});
const titleWord = computed(() => titleQuery.value.normalize('NFKC').toLocaleLowerCase());
const shownPages = computed(() => inScope.value.filter(matchesSlideScope).filter(matchesNotes)
    .filter(page => !includeLinks.value || (linkKind.value === 'all' && !linkTargetPage.value) || filteredLinks(page).length).map(page => ({
    ...page,
    visibleFindings: findingsFor(page).filter(item => (selectedType.value === 'all' || item.code === selectedType.value)
        && matchesPresentationFinding(page, item, findingWords.value)),
    partial: selectedType.value !== 'missing-note' && !titleTypes.has(selectedType.value) && page.count > page.findings.length
})).filter(page => (!onlyFindings.value && !findingWords.value.length) || page.visibleFindings.length || page.partial));
const selected = computed(() => shownPages.value.find(page => page.number === selectedNumber.value) || shownPages.value[0]);
const imagePages = computed(() => shownPages.value.map(page => page.number));
const orderedFindings = computed(() => shownPages.value.flatMap(page =>
    page.visibleFindings.map(item => ({ number: page.number, item }))));
const visibleTotal = computed(() => orderedFindings.value.length);
const findingPosition = computed(() => activeFinding.value ? orderedFindings.value.findIndex(entry =>
    entry.number === selected.value?.number && entry.item === activeFinding.value) : -1);
const findingLink = computed(() => findingPosition.value < 0 ? '' : issueAddress(selected.value, activeFinding.value));
const matchingLinkTotal = computed(() => shownPages.value.reduce((count, page) => count + filteredLinks(page).length, 0));
const previewNumber = computed(() => (showingTarget.value && activeFinding.value?.targetPage) || selected.value?.number);
const targetIsHidden = computed(() => Boolean(pages.value[(activeFinding.value?.targetPage || 0) - 1]?.hidden));
const marker = computed(() => showingTarget.value ? null : markerFor(activeFinding.value?.box));

watch([() => selected.value?.number, selectedType], resetFinding);
watch(() => selected.value?.visibleFindings, items => {
    if (activeFinding.value && !items?.includes(activeFinding.value)) resetFinding();
});
watch(previewNumber, number => { void paint(number); }, { flush: 'post' });
watch(findingLink, () => {
    copyNotice.value = '';
    fallbackLink.value = '';
});

/** 标题核对按可查看的源页分组，讲稿筛选不会改变重复标题的判断范围。@author WangYunL */
/** 填写前先高亮当前对象，便于对照预览确认说明。@author WangYunL */
function editAltText(item) {
    chooseFinding(item);
    altTextDialog.value?.edit({ page: selected.value.number, path: item.path, code: item.code, name: item.name });
}

function findingsFor(page) {
    const items = [...page.findings];
    if (includeNotes.value && !hasPresentationNote(page.note)) items.push(missingNote);
    const titleIssue = titleIssues.value.get(page.number);
    if (titleIssue) items.push(titleIssue);
    return items;
}

/** 筛选依据源页物理页号和标题，范围叠加时保留原稿页序与问题判定。@author WangYunL */
function matchesSlideScope(page) {
    const { ordered, error } = slideSelection.value;
    return !error && (!ordered || ordered.some(({ start, end }) =>
        page.number >= Math.min(start, end) && page.number <= Math.max(start, end)))
        && (!titleWord.value || (page.title || '').normalize('NFKC').toLocaleLowerCase().includes(titleWord.value));
}

function clearSlideScope() {
    slideRange.value = '';
    titleQuery.value = '';
}

/** 讲稿条件只筛选同一快照内的源页，继续遵循隐藏页与问题类型选择。@author WangYunL */
function matchesNotes(page) {
    if (!includeNotes.value) return true;
    const prepared = hasPresentationNote(page.note);
    if (noteState.value !== 'all' && (noteState.value === 'prepared') !== prepared) return false;
    return !noteQuery.value || Boolean(prepared && page.note.text.toLocaleLowerCase().includes(noteQuery.value.toLocaleLowerCase()));
}

/** 切换检查来源时收起目标预览，防止源页位置叠加到其它页。@author WangYunL */
function resetFinding() {
    showingTarget.value = false;
    activeFinding.value = null;
}

function show(document, target) {
    file.value = document;
    openingTarget = target;
    locationNotice.value = '';
    selectedNumber.value = 0;
    selectedType.value = 'all';
    findingQuery.value = '';
    clearSlideScope();
    onlyFindings.value = true;
    includeNotes.value = target?.item.code === 'missing-note';
    includeTitles.value = titleTypes.has(target?.item.code);
    includeLinks.value = false;
    linkKind.value = 'all';
    linkTargetPage.value = 0;
    noteState.value = 'all';
    noteQuery.value = '';
    showHidden.value = Boolean(target?.includeHidden);
    visible.value = true;
    void load();
}

/** 讲稿核对从同一响应加载备注，开启时可浏览已准备的源页。@author WangYunL */
function toggleNotes() {
    if (includeNotes.value) onlyFindings.value = false;
    else if (selectedType.value === 'missing-note') selectedType.value = 'all';
    void load();
}

function toggleTitles() {
    if (!includeTitles.value && titleTypes.has(selectedType.value)) selectedType.value = 'all';
    resetFinding();
}

/** 清单和预览复用一次转换，外部目标始终作为静态文本展示。@author WangYunL */
function toggleLinks() {
    if (includeLinks.value) onlyFindings.value = false;
    else {
        linkKind.value = 'all';
        linkTargetPage.value = 0;
    }
    void load();
}

/** 目标反查只匹配明确保存的页号，类型切换不会保留互斥的条件。@author WangYunL */
function changeLinkTarget() {
    if (linkTargetPage.value) linkKind.value = 'internal';
    resetFinding();
}

function changeLinkKind() {
    if (linkKind.value === 'external' || linkKind.value === 'other') linkTargetPage.value = 0;
    resetFinding();
}

function filteredLinks(page) {
    return presentationLinks(page, linkKind.value, linkTargetPage.value);
}

function openLinkTarget(number) {
    activeFinding.value = { targetPage: number };
    showingTarget.value = true;
    previewFigure.value?.scrollIntoView({ block: 'nearest' });
}

async function load() {
    close();
    pages.value = [];
    loading.value = true;
    error.value = '';
    const controller = new AbortController();
    session = controller;
    try {
        const [api, source] = await Promise.all([loadPdfApi(),
            loadPresentationInspection(file.value.id, controller.signal, includeNotes.value, includeLinks.value)]);
        controller.signal.throwIfAborted();
        const task = openPdfDocument(api, { data: source.data });
        pdfTask = task;
        const document = await task.promise;
        controller.signal.throwIfAborted();
        if (document.numPages !== source.pages.length) throw new Error('预览页数与检查清单不符，请重试。');
        pdf = document;
        sourceRevision.value = source.revision;
        pages.value = source.pages;
        await locateOpeningTarget(source.revision, controller.signal);
    } catch (failure) {
        if (!controller.signal.aborted) {
            disposePdf();
            error.value = message(failure, '无法检查此演示文稿。');
        }
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

/** 从批量明细打开时，只在同一原稿快照里采用源页号和对象路径。@author WangYunL */
async function locateOpeningTarget(revision, signal) {
    const target = openingTarget;
    openingTarget = undefined;
    if (!target) return;
    if (revision !== target.revision) {
        locationNotice.value = '文稿已更新，当前显示最新检查结果。可在最新清单中重新定位该问题。';
        return;
    }
    const page = shownPages.value.find(row => row.number === target.number);
    const item = page?.visibleFindings.find(entry => entry.code === target.item.code
        && entry.path === target.item.path && (target.item.name === undefined || entry.name === target.item.name));
    if (!item) {
        locationNotice.value = '当前清单未找到该问题，请核对最新检查结果。';
        return;
    }
    choosePage(page.number);
    await nextTick();
    if (!signal.aborted && selected.value?.number === page.number) chooseFinding(item);
}

/** 浏览器拒绝剪贴板访问时，展示可手动复制的完整定位链接。@author WangYunL */
async function copyFindingLink() {
    const url = findingLink.value;
    if (!url) return;
    try {
        await navigator.clipboard.writeText(url);
        if (findingLink.value === url) copyNotice.value = '已复制问题链接。';
    } catch {
        if (findingLink.value !== url) return;
        fallbackLink.value = url;
        copyNotice.value = '可手动复制下方链接。';
        await nextTick();
        if (findingLink.value === url) {
            copyField.value?.focus();
            copyField.value?.select();
        }
    }
}

function choosePage(number) {
    selectedNumber.value = number;
    resetFinding();
}

/** 按当前问题清单顺序导航，跨页后再设置标记，避免被换页清理。@author WangYunL */
function nextFindingIndex(direction) {
    if (findingPosition.value >= 0) return findingPosition.value + direction;
    return direction > 0 ? 0 : visibleTotal.value - 1;
}

function canMoveFinding(direction) {
    const index = nextFindingIndex(direction);
    return index >= 0 && index < visibleTotal.value;
}

async function moveFinding(direction) {
    const entry = orderedFindings.value[nextFindingIndex(direction)];
    if (!entry) return;
    if (selected.value?.number !== entry.number) {
        choosePage(entry.number);
        await nextTick();
    }
    if (selected.value?.number === entry.number && selected.value.visibleFindings.includes(entry.item)) {
        chooseFinding(entry.item);
    }
}

/** 窄屏的清单和画布顺序排列，选中带坐标的项目时带回相应页的画布。@author WangYunL */
function chooseFinding(item) {
    showingTarget.value = false;
    activeFinding.value = item;
    if ((item.box || item.targetPage) && window.matchMedia('(max-width: 680px)').matches) {
        previewFigure.value?.scrollIntoView({ block: 'nearest' });
    }
}

async function paint(number) {
    painting?.abort();
    renderError.value = '';
    if (!number || !pdf || !canvas.value) {
        drawing.value = false;
        return;
    }
    drawing.value = true;
    const controller = new AbortController();
    painting = controller;
    let page;
    let cancel;
    try {
        page = await pdf.getPage(number);
        controller.signal.throwIfAborted();
        const base = page.getViewport({ scale: 1 });
        const viewport = page.getViewport({ scale: Math.min(1200 / base.width, 1000 / base.height) });
        const buffer = window.document.createElement('canvas');
        buffer.width = Math.max(1, Math.round(viewport.width));
        buffer.height = Math.max(1, Math.round(viewport.height));
        const render = page.render({ canvas: buffer, viewport });
        cancel = () => render.cancel();
        controller.signal.addEventListener('abort', cancel, { once: true });
        await render.promise;
        controller.signal.throwIfAborted();
        const target = canvas.value;
        target.width = buffer.width;
        target.height = buffer.height;
        target.getContext('2d').drawImage(buffer, 0, 0);
        previewRatio.value = base.width / base.height;
    } catch (failure) {
        if (!controller.signal.aborted) renderError.value = message(failure, '无法绘制此页预览。');
    } finally {
        if (cancel) controller.signal.removeEventListener('abort', cancel);
        page?.cleanup();
        if (!controller.signal.aborted) drawing.value = false;
    }
}

/** 越界图形在页内按外框裁剪，完全在页外时保留页边定位。@author WangYunL */
function markerFor(box) {
    if (!box) return null;
    const left = clamp(box.left);
    const top = clamp(box.top);
    const right = clamp(box.right);
    const bottom = clamp(box.bottom);
    if (box.beyond) {
        return { edge: true, style: { left: percent((left + right) / 2), top: percent((top + bottom) / 2) } };
    }
    return { edge: false, style: { left: percent(left), top: percent(top), width: percent(right - left), height: percent(bottom - top) } };
}

const clamp = value => Math.min(1, Math.max(0, value));
const percent = value => (value * 100) + '%';

/** 每条地址绑定到当前预览读取的原稿版本与隐藏页范围。@author WangYunL */
function issueAddress(page, item) {
    return presentationIssueAddress(router, file.value.id, sourceRevision.value, page.number, item, showHidden.value);
}

function exportCsv() {
    const blob = new Blob([inspectionCsv(shownPages.value, issueAddress)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(file.value.name, '-放映前检查.csv'));
}

/** 只交付当前清单确有匹配项的源页，顺序与检查一致。@author WangYunL */
function openIssueHandout() {
    emit('issue-handout', file.value, presentationIssueHandoutSelection(shownPages.value, sourceRevision.value));
}

function exportNotes() {
    const blob = new Blob([presentationNoteCsv(shownPages.value)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(file.value.name, '-讲稿清单.csv'));
}

/** 使用与讲稿 CSV 相同的筛选结果生成连续可读的纯文本。@author WangYunL */
function exportNotesText() {
    const blob = new Blob([presentationNotesText(file.value.name, shownPages.value)], { type: 'text/plain;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(file.value.name, '-逐页讲稿.txt'));
}

function exportLinks() {
    const blob = new Blob([presentationLinksCsv(shownPages.value, linkKind.value, linkTargetPage.value)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(file.value.name, '-放映链接清单.csv'));
}

function disposePdf() {
    const task = pdfTask;
    pdfTask = undefined;
    pdf = undefined;
    if (task) void task.destroy().catch(() => {});
}

function close() {
    session?.abort();
    painting?.abort();
    slideImages.value?.cancel();
    disposePdf();
    resetFinding();
    sourceRevision.value = '';
}

onBeforeUnmount(close);

/** 链接离开文件库或失效时释放先前链接打开的预览。@author WangYunL */
function dismiss() {
    visible.value = false;
    close();
}

defineExpose({ show, dismiss });
</script>

<style scoped>
.inspection-file { margin: 0 0 12px; font-weight: 600; overflow-wrap: anywhere; }
.inspection-note-choice { display: inline-flex; align-items: center; gap: 6px; margin-bottom: 8px; }
.inspection-note-choice + .inspection-note-choice { margin-inline-start: 14px; }
.inspection-link-item { display: grid; justify-items: start; gap: 4px; padding: 8px 12px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.inspection-note pre { margin: 8px 12px; white-space: pre-wrap; overflow-wrap: anywhere; font: inherit; }
.inspection-notes-toolbar input[type="search"] { min-width: 0; max-width: 12rem; }
.inspection-finding-toolbar label { flex: 1 1 16rem; min-width: 0; }
.inspection-finding-toolbar input { flex: 1; min-width: 0; padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.inspection-error, .inspection-toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; }
.inspection-toolbar { margin-bottom: 12px; }
.inspection-toolbar p { margin: 0 auto 0 0; color: var(--office-muted); }
.inspection-toolbar label { display: flex; align-items: center; gap: 6px; }
.inspection-toolbar select { padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.inspection-slide-scope input { box-sizing: border-box; width: min(42vw, 160px); min-width: 0; padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.inspection-copy-link { display: flex; flex-wrap: wrap; gap: 6px 10px; align-items: center; margin-bottom: 10px; }
.inspection-copy-link input { flex: 1 1 200px; min-width: 0; padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.inspection-workspace { display: grid; grid-template-columns: minmax(155px, 22%) minmax(0, 1fr); height: min(64vh, 650px); min-height: 250px; border: 1px solid var(--office-line); border-radius: 8px; overflow: hidden; }
.inspection-pages, .inspection-reading { overflow: auto; }
.inspection-reading { display: grid; grid-template-rows: auto minmax(0, 1fr); }
.inspection-pages { border-inline-end: 1px solid var(--office-line); }
.inspection-pages button, .inspection-details li button[aria-pressed] { display: grid; gap: 4px; width: 100%; padding: 8px 12px; text-align: start; overflow-wrap: anywhere; border: 0; border-bottom: 1px solid var(--office-line); background: var(--office-surface); color: inherit; cursor: pointer; }
.inspection-pages button[aria-current], .inspection-details button[aria-pressed="true"] { background: var(--office-soft, #eef3ff); box-shadow: inset 3px 0 0 var(--el-color-primary); }
.inspection-pages small, .inspection-slide-name, .inspection-details small, .inspection-preview figcaption { color: var(--office-muted); }
.inspection-empty { margin: 18px 0; }
.inspection-preview { display: flex; min-width: 0; justify-content: center; background: var(--office-soft, #f4f6f9); padding: 12px; }
.inspection-preview figure { margin: 0; width: min(100%, calc(clamp(130px, 34vh, 345px) * var(--inspection-ratio, 1.333))); }
.inspection-link-preview { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; margin-bottom: 8px; }
.inspection-paper { position: relative; background: #fff; overflow: hidden; outline: 1px solid var(--office-line); }
.inspection-paper canvas { display: block; max-width: 100%; height: auto; }
.inspection-paper canvas[aria-hidden="true"] { visibility: hidden; }
.inspection-marker { position: absolute; box-sizing: border-box; min-width: 2px; min-height: 2px; border: 2px solid #c44729; background: #f7835829; pointer-events: none; }
.inspection-marker--edge { width: 16px; height: 16px; border-radius: 50%; transform: translate(-50%, -50%); background: #fff; }
.inspection-preview figcaption { margin-top: 6px; font-size: 13px; }
.inspection-details { overflow: auto; }
.inspection-details h3, .inspection-details p { margin: 10px 12px; }
.inspection-details ul { margin: 0; padding: 0; list-style: none; }
.inspection-details li button[aria-pressed] { grid-template-columns: minmax(95px, 23%) minmax(0, 1fr); }
.inspection-alt-action { margin: 4px 12px; }
@media (max-width: 680px) {
    .inspection-workspace { grid-template-columns: minmax(0, 1fr); grid-template-rows: auto minmax(0, 1fr); }
    .inspection-pages { max-height: 118px; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
    .inspection-reading { display: block; }
    .inspection-preview { padding: 8px; }
    .inspection-preview figure { width: 100%; }
    .inspection-details { overflow: visible; }
}
</style>
