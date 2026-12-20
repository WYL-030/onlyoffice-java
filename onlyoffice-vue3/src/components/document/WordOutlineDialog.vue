<template>
    <ElDialog v-model="visible" title="Word 文档大纲" :width="preview ? 'min(1120px, calc(100% - 24px))' : 'min(700px, calc(100% - 24px))'"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <div v-if="file" class="document-dialog__stack word-outline-check">
            <strong>{{ file.name }}</strong>
            <p v-if="loading" class="form-help" role="status">正在读取正文标题…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="locating" class="form-help" role="status">正在准备只读定位副本…</p>
            <p v-if="exporting" class="form-help" role="status">正在生成下载文件…</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <template v-if="preview">
                <strong>{{ selected.label }}</strong>
                <p class="form-help" role="status">{{ navigationStatus }}</p>
                <div class="outline-preview">
                    <ComparisonDocumentViewer ref="viewer" :server="preview.documentServerUrl" :config="preview.config"
                        label="Word 大纲只读定位预览" :anchors="anchors" @navigation-ready="navigate"
                        @navigation-error="navigationFailed" @close="returnToOutline" />
                </div>
            </template>
            <template v-else-if="outline">
                <div class="outline-check-tabs" role="group" aria-label="文档结构">
                    <ElButton :aria-pressed="tab === 'headings'" :disabled="busy" @click="tab = 'headings'">正文标题</ElButton>
                    <ElButton :aria-pressed="tab === 'bookmarks'" :disabled="busy" @click="openBookmarks">文档书签</ElButton>
                    <ElButton :aria-pressed="tab === 'links'" :disabled="busy" @click="openLinks">超链接</ElButton>
                    <ElButton :aria-pressed="tab === 'pictures'" :disabled="busy" @click="openPictures">图片说明</ElButton>
                    <ElButton :aria-pressed="tab === 'comments'" :disabled="busy" @click="openComments">批注</ElButton>
                    <ElButton :aria-pressed="tab === 'fields'" :disabled="busy" @click="openFields">域检查</ElButton>
                    <ElButton :aria-pressed="tab === 'controls'" :disabled="busy" @click="openControls">内容控件</ElButton>
                    <ElButton :aria-pressed="tab === 'statistics'" :disabled="busy" @click="openStatistics">正文统计</ElButton>
                </div>
            </template>
            <template v-if="!preview && outline && tab === 'headings'">
                <p class="form-help" role="status">共 {{ outline.length }} 个正文标题 · {{ gapCount }} 处层级跳过 ·
                    {{ duplicateCount }} 个同级重名标题</p>
                <div v-if="outline.length" class="outline-check-filters">
                    <label>搜索标题 <input v-model.trim="query" type="search" placeholder="输入标题关键字"></label>
                    <label>层级 <select v-model.number="level">
                        <option :value="0">全部</option>
                        <option v-for="option in levels" :key="option" :value="option">第 {{ option }} 级</option>
                    </select></label>
                    <label>结构提示 <select v-model="headingIssue" aria-label="标题结构提示">
                        <option value="">全部标题</option>
                        <option value="gap">只看层级跳过</option>
                        <option value="duplicate">只看同级重名</option>
                        <option value="any">只看有提示的标题</option>
                    </select></label>
                    <label><input v-model="includeSubsections" type="checkbox" :disabled="exporting"> 导出时包含子章节</label>
                    <label>章节导出格式 <select v-model="sectionFormat" class="outline-check-format" :disabled="exporting">
                        <option value="txt">TXT</option>
                        <option value="md">Markdown</option>
                        <option value="md-zip">Markdown 含图片（ZIP）</option>
                    </select></label>
                </div>
                <p v-if="sectionFormat === 'md-zip'" class="form-help">
                    每章一个 Markdown 文件，所选章节共用 images 文件夹。仅打包正文引用的内嵌图片，原图可能含裁剪区域，分享前请核对。
                </p>
                <div v-if="!hasHeadingFilter && branches.size" class="outline-check-folding">
                    <ElButton link :disabled="!collapsed.size" @click="collapsed = new Set()">展开全部章节</ElButton>
                    <ElButton link :disabled="collapsed.size === branches.size" @click="collapsed = new Set(branches)">折叠全部章节</ElButton>
                    <span v-if="collapsed.size" class="form-help" role="status">当前显示 {{ visibleHeadings.length }} / {{ outline.length }} 个标题</span>
                </div>
                <div v-if="outline.length" class="outline-check-folding">
                    <span class="form-help" role="status">已选 {{ sectionNumbers.size }} / {{ sectionLimit }} 章</span>
                    <ElButton link :disabled="busy || !sectionNumbers.size" @click="sectionNumbers = new Set()">清空勾选</ElButton>
                    <ElButton :disabled="busy || stale || !revision || !sectionNumbers.size" @click="downloadSections">下载章节 ZIP</ElButton>
                </div>
                <p v-if="!matched.length" class="form-help">{{ outline.length ? '没有符合当前筛选的标题。' : '正文没有可识别的大纲标题。' }}</p>
                <ol v-else class="outline-check-list">
                    <li v-for="entry in visibleHeadings" :key="entry.number" :style="{ '--heading-indent': Math.min(entry.level - 1, 5) }">
                        <div class="outline-check-heading">
                            <input v-model="sectionNumbers" type="checkbox" :value="entry.number"
                                :disabled="busy || (!sectionNumbers.has(entry.number) && sectionNumbers.size >= sectionLimit)"
                                :aria-label="`勾选章节 ${entry.number} ${entry.title}`">
                            <button v-if="!hasHeadingFilter && branches.has(entry.number)" type="button" class="outline-check-toggle"
                                :aria-expanded="!collapsed.has(entry.number)"
                                :aria-label="`${collapsed.has(entry.number) ? '展开' : '折叠'}章节 ${entry.title}`"
                                @click="toggleHeading(entry.number)"><span aria-hidden="true">{{ collapsed.has(entry.number) ? '▸' : '▾' }}</span></button>
                            <span class="outline-check-level">H{{ entry.level }}</span>
                            <span>{{ entry.title }} <small v-if="entry.levelGap">· 层级跳过</small>
                                <small v-if="entry.duplicateCount">· {{ duplicateLabel(entry) }}</small></span>
                        </div>
                        <div class="outline-check-actions">
                            <ElButton link :aria-label="'定位第 ' + entry.number + ' 个标题'" :disabled="busy || stale || !revision"
                                @click="locate(entry)">定位</ElButton>
                            <ElButton link :aria-label="'导出第 ' + entry.number + ' 个标题的章节 ' + sectionFormatLabel"
                                :disabled="busy || stale || !revision" @click="downloadSection(entry, includeSubsections, sectionFormat)">
                                导出 {{ sectionFormatLabel }}
                            </ElButton>
                        </div>
                    </li>
                </ol>
            </template>
            <template v-else-if="!preview && outline && tab === 'bookmarks'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取文档书签…</p>
                <template v-if="bookmarks">
                    <div class="outline-check-filters">
                        <label>搜索书签 <input v-model.trim="bookmarkQuery" type="search" placeholder="输入书签名称"></label>
                        <label><input v-model="showHiddenBookmarks" type="checkbox"> 显示隐藏书签</label>
                    </div>
                    <p v-if="!matchedBookmarks.length" class="form-help">没有符合当前筛选的书签。</p>
                    <ol v-else class="outline-check-list">
                        <li v-for="entry in matchedBookmarks" :key="entry.name">
                            <span>{{ entry.name }} <small v-if="entry.hidden">· 隐藏</small></span>
                            <div class="outline-check-actions">
                                <ElButton link :aria-label="'定位书签 ' + entry.name" :disabled="busy || stale"
                                    @click="locateBookmark(entry)">定位</ElButton>
                            </div>
                        </li>
                    </ol>
                </template>
            </template>
            <template v-else-if="!preview && outline && tab === 'links'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取已保存的超链接…</p>
                <WordLinkInventory v-if="links" v-model:query="linkQuery" v-model:kind="linkKind" v-model:scope="linkScope"
                    :entries="links" :filename="file.name" :disabled="busy || stale"
                    @bookmark="name => locateBookmark({ name })" @external-copy="downloadExternalLinkCopy" />
            </template>
            <template v-else-if="!preview && outline && tab === 'pictures'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取图片说明…</p>
                <WordPictureInventory v-if="pictures" v-model:query="pictureQuery" v-model:scope="pictureScope"
                    v-model:state="pictureState" :report="pictures" :filename="file.name" :disabled="busy || stale"
                    :draft-count="pictureDraftCount" @locate="locatePicture" @describe="editPictureDescription" @review="pictureAltDialog?.showReview()" />
            </template>
            <template v-else-if="!preview && outline && tab === 'comments'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取已保存的批注…</p>
                <WordCommentInventory v-if="comments" v-model:query="commentQuery" v-model:state="commentState"
                    :entries="comments" :filename="file.name" :disabled="busy || stale" @locate="locateComment" />
            </template>
            <template v-else-if="!preview && outline && tab === 'fields'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取已保存的域…</p>
                <WordFieldInventory v-if="fields" v-model:query="fieldQuery" v-model:scope="fieldScope" v-model:state="fieldState"
                    :entries="fields" :filename="file.name" :disabled="busy || stale" @locate="locateField" />
            </template>
            <template v-else-if="!preview && outline && tab === 'controls'">
                <p v-if="relatedLoading" class="form-help" role="status">正在读取已保存的内容控件…</p>
                <WordControlInventory v-if="controls" v-model:query="controlQuery" v-model:scope="controlScope"
                    v-model:state="controlState" :entries="controls" :filename="file.name" :disabled="busy || stale"
                    @locate="locateControl" />
            </template>
            <template v-else-if="!preview && outline && tab === 'statistics'">
                <p v-if="relatedLoading" class="form-help" role="status">正在统计已保存的正文…</p>
            </template>
            <!-- 临时切换到 Word 定位预览时保留统计面板状态。@author WangYunL -->
            <WordTextStatisticsPanel v-if="statistics" v-show="!preview && tab === 'statistics'"
                :result="statistics" :headings="outline" :filename="file.name" :revision="revision" :exporting="exporting"
                :section-disabled="busy || stale || !revision" @section-text="downloadSection" @locate="locate" />
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="preview" @click="returnToOutline">{{ tab === 'statistics' ? '返回正文统计' : '返回大纲' }}</ElButton>
                <ElButton v-if="error && !preview" :loading="loading" :disabled="busy" @click="load">重新读取</ElButton>
                <ElButton v-if="outline" @click="openDocument">查看文档</ElButton>
                <ElButton v-if="outline && !preview && tab === 'headings'" type="primary" :disabled="!matched.length" @click="download">导出当前大纲 CSV</ElButton>
            </div>
        </div>
        <OfficeAltTextDraftDialog v-if="file" ref="pictureAltDialog" :file="file" :revision="revision"
            :endpoint="'documents/' + encode(file.id) + '/word-outline/pictures/alt-text-copy'"
            format="DOCX" @count="pictureDraftCount = $event" />
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import ComparisonDocumentViewer from '@/components/editor/ComparisonDocumentViewer.vue';
import WordLinkInventory from './WordLinkInventory.vue';
import WordPictureInventory from './WordPictureInventory.vue';
import OfficeAltTextDraftDialog from './OfficeAltTextDraftDialog.vue';
import WordCommentInventory from './WordCommentInventory.vue';
import WordFieldInventory from './WordFieldInventory.vue';
import WordControlInventory from './WordControlInventory.vue';
import WordTextStatisticsPanel from './WordTextStatisticsPanel.vue';

/** 大纲来自文件库已保存正文，筛选后的 CSV 保留原始标题序号。@author WangYunL */
const emit = defineEmits(['open']);
const visible = ref(false);
const file = shallowRef(null);
const outline = shallowRef(null);
const loading = ref(false);
const error = ref('');
const query = ref('');
const level = ref(0);
const headingIssue = ref('');
const collapsed = ref(new Set());
const sectionNumbers = ref(new Set());
const sectionLimit = 20;
const revision = ref('');
const stale = ref(false);
const locating = ref(false);
const exporting = ref(false);
const includeSubsections = ref(true);
const sectionFormat = ref('txt');
// 图文单章和多章共用同一归档入口，统计页的单章 TXT 操作保持原样。@author WangYunL 2026-12-20
const sectionFormatLabel = computed(() => ({ md: 'Markdown', 'md-zip': '图文 ZIP' })[sectionFormat.value] || 'TXT');
const notice = ref('');
const tab = ref('headings');
const bookmarks = shallowRef(null);
const relatedLoading = ref(false);
const links = shallowRef(null);
const pictures = shallowRef(null);
const pictureAltDialog = ref(null);
const pictureDraftCount = ref(0);
const pictureQuery = ref('');
const pictureScope = ref('');
const pictureState = ref('');
const comments = shallowRef(null);
const fields = shallowRef(null);
const fieldQuery = ref('');
const fieldScope = ref('');
const fieldState = ref('');
const controls = shallowRef(null);
const statistics = shallowRef(null);
const controlQuery = ref('');
const controlScope = ref('');
const controlState = ref('');
const commentQuery = ref('');
const commentState = ref('');
const linkQuery = ref('');
const linkKind = ref('');
const linkScope = ref('');
const bookmarkQuery = ref('');
const showHiddenBookmarks = ref(false);
const busy = computed(() => locating.value || exporting.value || relatedLoading.value);
const preview = shallowRef(null);
const selected = shallowRef(null);
const viewer = ref(null);
const navigationStatus = ref('');
const anchors = computed(() => preview.value ? [preview.value.bookmark] : []);
let navigating = false;
let operation;

const levels = computed(() => [...new Set(outline.value?.map(entry => entry.level) || [])].sort((a, b) => a - b));
const gapCount = computed(() => outline.value?.filter(entry => entry.levelGap).length || 0);
const duplicateCount = computed(() => outline.value?.filter(entry => entry.duplicateCount).length || 0);
const issueFilters = {
    gap: entry => entry.levelGap,
    duplicate: entry => entry.duplicateCount,
    any: entry => entry.levelGap || entry.duplicateCount
};
const matched = computed(() => {
    const key = query.value.toLocaleLowerCase();
    const matchesIssue = issueFilters[headingIssue.value];
    return outline.value?.filter(entry => (!level.value || entry.level === level.value) &&
        (!matchesIssue || matchesIssue(entry)) && entry.title.toLocaleLowerCase().includes(key)) || [];
});
const hasHeadingFilter = computed(() => Boolean(query.value || level.value || headingIssue.value));
const branches = computed(() => {
    const entries = outline.value || [];
    return new Set(entries.filter((entry, index) => entries[index + 1]?.level > entry.level).map(entry => entry.number));
});
/** 折叠只影响浏览；搜索遍历完整大纲并保留之前的折叠设置。@author WangYunL */
const visibleHeadings = computed(() => {
    if (hasHeadingFilter.value || !collapsed.value.size) return matched.value;
    let hiddenBelow = 0;
    return matched.value.filter(entry => {
        if (hiddenBelow && entry.level > hiddenBelow) return false;
        hiddenBelow = collapsed.value.has(entry.number) ? entry.level : 0;
        return true;
    });
});
const matchedBookmarks = computed(() => bookmarks.value?.filter(entry =>
    (showHiddenBookmarks.value || !entry.hidden) && entry.name.toLocaleLowerCase().includes(bookmarkQuery.value.toLocaleLowerCase())) || []);

function cancel() {
    operation?.abort();
    loading.value = false;
    locating.value = false;
    exporting.value = false;
    relatedLoading.value = false;
    returnToOutline();
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    outline.value = null;
    revision.value = '';
    stale.value = false;
    notice.value = '';
    includeSubsections.value = true;
    sectionFormat.value = 'txt';
    tab.value = 'headings';
    bookmarks.value = null;
    links.value = null;
    comments.value = null;
    fields.value = null;
    fieldQuery.value = '';
    fieldScope.value = '';
    fieldState.value = '';
    controls.value = null;
    statistics.value = null;
    controlQuery.value = '';
    controlScope.value = '';
    controlState.value = '';
    commentQuery.value = '';
    commentState.value = '';
    linkQuery.value = '';
    linkKind.value = '';
    linkScope.value = '';
    pictures.value = null;
    pictureQuery.value = '';
    pictureScope.value = '';
    pictureState.value = '';
    bookmarkQuery.value = '';
    showHiddenBookmarks.value = false;
    error.value = '';
    query.value = '';
    level.value = 0;
    headingIssue.value = '';
    collapsed.value = new Set();
    sectionNumbers.value = new Set();
    try {
        const result = await request('documents/' + encode(file.value.id) + '/word-outline', { signal: current.signal, includeHeaders: true });
        current.signal.throwIfAborted();
        outline.value = result.result;
        revision.value = result.headers.get('X-Office-Word-Outline-Revision');
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取 Word 大纲');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

/** 同级或更高层级标题结束当前分支，切换时只记录原有标题序号。@author WangYunL */
function toggleHeading(number) {
    if (collapsed.value.has(number)) collapsed.value.delete(number);
    else collapsed.value.add(number);
}

function openBookmarks() {
    return loadRelated('bookmarks', bookmarks, '暂时无法读取文档书签');
}

function openLinks() {
    return loadRelated('links', links, '暂时无法读取超链接');
}

/** 图片说明读取当前大纲版本，切换页签时保留筛选。@author WangYunL */
function openPictures() {
    return loadRelated('pictures', pictures, '暂时无法读取图片说明');
}

function openComments() {
    return loadRelated('comments', comments, '暂时无法读取批注');
}

function openFields() {
    return loadRelated('fields', fields, '暂时无法读取 Word 域');
}

/** 内容控件与其他检查共用当前保存版本，定位后保留筛选。@author WangYunL */
function openControls() {
    return loadRelated('controls', controls, '暂时无法读取 Word 内容控件');
}

/** 正文统计复用已有大纲版本和取消机制。@author WangYunL */
function openStatistics() {
    return loadRelated('statistics', statistics, '暂时无法统计 Word 正文');
}

async function loadRelated(next, target, fallback) {
    tab.value = next;
    if (target.value || relatedLoading.value || stale.value || !revision.value) return;
    const current = new AbortController();
    operation = current;
    relatedLoading.value = true;
    error.value = '';
    try {
        const items = await request('documents/' + encode(file.value.id) + '/word-outline/' + next + '?revision=' + encode(revision.value),
            { signal: current.signal });
        current.signal.throwIfAborted();
        target.value = items;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, fallback);
        }
    } finally {
        if (!current.signal.aborted) relatedLoading.value = false;
    }
}

function locate(entry) {
    return locateTarget('/locate', { number: entry.number }, { label: '第 ' + entry.number + ' 个标题 · ' + entry.title, kind: '标题' });
}

function locateBookmark(entry) {
    return locateTarget('/bookmarks/locate', { name: entry.name }, { label: '书签 · ' + entry.name, kind: '书签' });
}

function locateComment(entry) {
    return locateTarget('/comments/locate', { id: entry.id },
        { label: '批注 · ' + (entry.author || '未署名') + ' · 第 ' + entry.paragraph + ' 段', kind: '批注原文' });
}

function locateField(entry) {
    return locateTarget('/fields/locate', { number: entry.number },
        { label: '域 · ' + entry.type + ' · 第 ' + entry.paragraph + ' 段', kind: '域所在位置' });
}

function locatePicture(entry) {
    return locateTarget('/pictures/locate', { number: entry.number },
        { label: '图片 · ' + (entry.name || entry.number) + ' · 第 ' + entry.paragraph + ' 段', kind: '图片所在段落' });
}

/** 使用当前图片清单的顺序编号绑定 Word 草稿，不复用其他文稿的图片。@author WangYunL */
function editPictureDescription(entry) {
    const name = entry.name || ('图片 ' + entry.number);
    pictureAltDialog.value?.edit({ key: entry.number, label: entry.scope + ' · 第 ' + entry.paragraph + ' 段 · ' + name,
        target: { number: entry.number } });
}

function locateControl(entry) {
    return locateTarget('/controls/locate', { number: entry.number },
        { label: '内容控件 · ' + (entry.title || entry.tag || entry.type) + ' · 第 ' + entry.paragraph + ' 段',
            kind: '内容控件所在段落' });
}

async function locateTarget(path, selection, target) {
    if (busy.value || stale.value || !revision.value) return;
    const current = new AbortController();
    operation = current;
    locating.value = true;
    error.value = '';
    notice.value = '';
    try {
        const result = await request('documents/' + encode(file.value.id) + '/word-outline' + path, {
            method: 'POST', json: { ...selection, revision: revision.value }, signal: current.signal
        });
        current.signal.throwIfAborted();
        selected.value = target;
        navigationStatus.value = '正在定位' + target.kind + '…';
        preview.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法定位' + target.kind);
        }
    } finally {
        if (!current.signal.aborted) locating.value = false;
    }
}

/**
 * 逐章下载绑定大纲快照，单章图文包只提交当前标题，忽略其他勾选项。
 * @param {object} entry 当前标题。
 * @param {boolean} includeNested 是否包含该标题下的子章节。
 * @param {string} format 章节下载格式，统计面板默认 TXT。
 * @returns {Promise<void>} 下载单章文本或图文压缩包。
 * @author WangYunL 2026-12-20
 */
function downloadSection(entry, includeNested = includeSubsections.value, format = 'txt') {
    if (format === 'md-zip') return downloadSectionArchive([entry.number], includeNested, format);
    const params = new URLSearchParams({ number: entry.number, revision: revision.value, includeSubsections: includeNested, format });
    return downloadSectionFile('section-text?' + params, {}, '-章节' + entry.number + '.' + format,
        '第 ' + entry.number + ' 个标题的章节文本已准备下载');
}

/**
 * 按实际勾选顺序导出多章，筛选及折叠仅影响列表显示。
 * @returns {Promise<void>|undefined} 选中章节时发起下载。
 * @author WangYunL 2026-12-20
 */
function downloadSections() {
    if (!sectionNumbers.value.size) return;
    return downloadSectionArchive([...sectionNumbers.value], includeSubsections.value, sectionFormat.value);
}

/**
 * 提交章节 ZIP 请求，图文包单独命名，避免与普通 Markdown 批次混淆。
 * @param {number[]} numbers 有序标题编号。
 * @param {boolean} includeNested 是否包含子章节。
 * @param {string} format 章节输出格式。
 * @returns {Promise<void>} 复用现有下载、取消及版本失效处理。
 * @author WangYunL 2026-12-20
 */
function downloadSectionArchive(numbers, includeNested, format) {
    const label = numbers.length === 1 ? '章节' + numbers[0] : '章节';
    const suffix = format === 'md-zip' ? '-' + label + '图文.zip' : '-章节摘录.zip';
    return downloadSectionFile('section-text/batch', {
        method: 'POST', json: { numbers, revision: revision.value, includeSubsections: includeNested, format }
    }, suffix, `已发起下载 · ${numbers.length} 个章节`);
}

/** 外链副本沿用大纲导出的文件版本和请求生命周期。@author WangYunL */
function downloadExternalLinkCopy() {
    return downloadSectionFile('links/external-copy', { method: 'POST', json: { revision: revision.value } },
        '-去除外链副本.docx', headers => '已取消 ' + headers.get('X-Office-Removed-Links') + ' 处外链，副本已开始下载。',
        '暂时无法下载去除外链副本');
}

async function downloadSectionFile(path, options, suffix, success, fallback = '暂时无法导出章节文本') {
    if (busy.value || stale.value || !revision.value) return;
    const current = new AbortController();
    operation = current;
    exporting.value = true;
    notice.value = '';
    error.value = '';
    try {
        const { blob, headers } = await request('documents/' + encode(file.value.id) + '/word-outline/' + path,
            { ...options, binary: true, includeHeaders: true, signal: current.signal });
        current.signal.throwIfAborted();
        downloadComparisonBlob(blob, comparisonExportName(file.value.name, suffix));
        notice.value = typeof success === 'function' ? success(headers) : success;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, fallback);
        }
    } finally {
        if (!current.signal.aborted) exporting.value = false;
    }
}

/** 书签回执确认后才提示定位完成。@author WangYunL */
async function navigate(ready) {
    if (!ready || navigating || !preview.value) return;
    navigating = true;
    const current = preview.value;
    try {
        await nextTick();
        const moved = await viewer.value?.navigateToBookmark(current.bookmark);
        if (preview.value !== current) return;
        navigationStatus.value = moved ? '已定位到' + selected.value.kind : '未能自动定位，仍可查看文档内容';
    } finally {
        if (preview.value === current) navigating = false;
    }
}

function navigationFailed() {
    if (preview.value) navigationStatus.value = '书签定位暂不可用，仍可查看文档内容';
}

function returnToOutline() {
    preview.value = null;
    selected.value = null;
    navigating = false;
}

function openDocument() {
    visible.value = false;
    emit('open', file.value);
}

/** 提示使用原稿中的序号，筛选和导出不会重新编号。@author WangYunL */
function duplicateLabel(entry) {
    return `同级重名（共 ${entry.duplicateCount} 处，始于第 ${entry.duplicateFirst} 个标题）`;
}

function download() {
    const rows = matched.value.map(entry => [entry.number, entry.level, entry.title,
        [entry.levelGap && '层级跳过', entry.duplicateCount && duplicateLabel(entry)].filter(Boolean).join('；')]);
    const csv = new Blob([encodeComparisonCsv([['序号', '层级', '标题', '结构提示'], ...rows])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(file.value.name, '-大纲.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.word-outline-check { overflow-wrap: anywhere; }
.outline-check-tabs { display: flex; gap: 6px; flex-wrap: wrap; }
.outline-check-tabs :deep(.el-button) { margin: 0; }
.outline-check-folding, .outline-check-heading { display: flex; align-items: baseline; flex-wrap: wrap; gap: 5px 8px; min-width: 0; }
.outline-check-folding :deep(.el-button) { margin-inline-start: 0; }
.outline-check-toggle { min-width: 26px; min-height: 26px; border: 1px solid var(--office-line); border-radius: 4px; color: inherit; background: var(--office-surface); cursor: pointer; }
@media (max-width: 520px) { .outline-check-list li { flex-wrap: wrap; } }
.outline-check-tabs :deep([aria-pressed="true"]) { color: var(--el-color-primary); border-color: var(--el-color-primary); }
.outline-check-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.outline-check-filters label { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
.outline-check-filters select, .outline-check-filters input[type="search"] { max-width: 160px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
/* 为带图片的 ZIP 名称保留显示宽度，窄屏允许整行换行。@author WangYunL 2026-12-20 */
.outline-check-filters .outline-check-format { max-width: 100%; }
.outline-check-list { list-style: none; margin: 0; padding: 0; max-height: 45vh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.outline-check-list li { padding: 7px 8px 7px calc(8px + 15px * var(--heading-indent)); display: flex; align-items: start; gap: 8px; }
.outline-check-list li + li { border-top: 1px solid var(--office-line); }
.outline-check-level, .outline-check-list small { color: var(--office-muted); }
.outline-check-actions { display: flex; flex: 0 0 auto; gap: 6px; margin-left: auto; }
.outline-check-actions :deep(.el-button) { margin-left: 0; }
.outline-preview { height: min(62vh, 650px); min-height: 300px; }
</style>
