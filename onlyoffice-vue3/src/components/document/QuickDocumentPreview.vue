<template>
    <ElDialog v-model="visible" :title="file?.name || '快速预览'" class="document-dialog"
        :class="{ 'quick-preview-dialog--pdf': isPagePreview }"
        :width="isPagePreview ? 'min(1120px, calc(100% - 24px))' : 'min(920px, calc(100% - 28px))'"
        :top="isPagePreview || image ? 'clamp(8px, 4dvh, 40px)' : undefined"
        append-to-body destroy-on-close @closed="resetIfClosed">
        <div v-if="file" class="quick-preview" :class="{ 'quick-preview--pdf': isPagePreview }" :aria-busy="loading">
            <nav v-if="sequenceIndex >= 0 && previewSequence.length > 1" class="quick-preview__sequence" aria-label="列表文件预览">
                <ElButton native-type="button" :disabled="sequenceIndex === 0" @click="moveFile(-1)">上一份</ElButton>
                <span role="status">第 {{ sequenceIndex + 1 }} / {{ previewSequence.length }} 份</span>
                <ElButton native-type="button" :disabled="sequenceIndex === previewSequence.length - 1" @click="moveFile(1)">下一份</ElButton>
            </nav>
            <div v-if="resumed && pdfPage" class="quick-preview__resume">
                <span class="form-help" role="status">已从第 {{ resumed }} 页继续阅读。</span>
                <ElButton link native-type="button" @click="restartPdf">从第 1 页开始</ElButton>
            </div>
            <PdfReadingBookmarksPanel v-if="showReadingBookmarks && canUseReadingBookmarks" :key="`${username}/${file.id}/${file.updatedAt}`"
                :file="file" :page="pdfPage" @page="pdfViewer?.goTo($event)" @copy="pdfViewer?.openBookmarkCopy($event)"
                @extract="pdfViewer?.extractBookmarkedPages($event)"
                @close="showReadingBookmarks = false" />
            <p v-if="isEpub" class="form-help">EPUB 分页预览</p>
            <p v-if="loading" role="status">正在读取文本…</p>
            <p v-else-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <template v-else-if="isText">
                <div v-if="file.fileType === 'csv'" class="quick-preview__csv-mode" role="group" aria-label="CSV 预览方式">
                    <ElButton native-type="button" :aria-pressed="!showCsvTable" @click="showCsvTable = false">原文</ElButton>
                    <ElButton native-type="button" :aria-pressed="showCsvTable" @click="showCsvTable = true">表格</ElButton>
                </div>
                <div v-show="!showCsvTable">
                    <div class="quick-preview__encoding">
                        <label>原文编码
                            <select v-model="textEncoding" aria-label="原文编码" @change="changeTextEncoding">
                                <option v-for="[value, label] in textPreviewEncodings" :key="value" :value="value">{{ label }}</option>
                            </select>
                        </label>
                        <small v-if="textEncoding === 'auto' && decoded.encoding" role="status">当前使用 {{ encodingLabel }}</small>
                    </div>
                    <p v-if="decoded.error" class="document-dialog__error" role="alert">{{ decoded.error }}</p>
                    <QuickTextPreview v-else :key="file.id + '/' + textEncoding" :content="decoded.content" :initial-line="initialTextLine"
                        :initial-counts="initialTool === 'text-counts'"
                        @location="clearLocationFeedback" @copy-line="copyTextLine" />
                </div>
                <QuickCsvPreview v-if="showCsvTable" :key="file.id + '/table'" :file-id="file.id" />
            </template>
            <template v-else-if="image">
                <DocumentOcrPanel v-if="showOcr" single-page :read-page="readOcrImage" :enable-table-import="enableOcrTableImport"
                    @ocr-table="sendOcrTable" @close="showOcr = false" />
                <QuickImagePreview v-if="visible" :key="file.id" ref="imageViewer" :url="url" :name="file.name"
                    :initial-crop="initialTool === 'image-crop'"
                    :can-save="canSaveImageCopy" :enable-table-import="enableOcrTableImport" @ocr-table="sendOcrTable"
                    @loaded="loaded" @error="mediaError" @copy="emit('image-copy', file.id, $event)">
                    <template #tools>
                        <button v-if="imageReady" type="button" :aria-expanded="showOcr"
                            title="识别整张原图的文字" @click="showOcr = !showOcr">文字识别</button>
                    </template>
                </QuickImagePreview>
            </template>
            <PortablePdfPreview v-else ref="pdfViewer" :key="`${file.id}/${file.updatedAt}/${initialPage}`" :url="url" :initial-page="initialPage"
                :workspace-file-name="isPdf ? file.name : ''" :workspace-copy-source="canCreatePdfCopy ? file : null"
                :enable-ocr="isPdf" :use-initial-view="isPdf" enable-presentation @loaded="loaded" @protection="protectedPdf = $event" @page-state="updatePdfPage"
                :enable-ocr-table-import="enableOcrTableImport" @ocr-table="sendOcrTable" @prepare-ocr="openSearchable" />
            <p v-if="pageNotice" role="status">{{ pageNotice }}</p>
            <div v-if="pageAddress" class="quick-preview__address">
                <label>{{ isText ? '手动复制此行链接' : '手动复制此页链接' }}
                    <input :value="pageAddress" readonly @focus="$event.target.select()" />
                </label>
            </div>
        </div>
        <template #footer>
            <div v-if="file" class="document-dialog__footer" @keydown.esc.capture="dismissFileMenu">
                <ElButton native-type="button" @click="visible = false">关闭</ElButton>
                <a v-if="isPdf" class="document-dialog__link" :href="url" target="_blank" rel="noopener">在新标签打开 PDF</a>
                <a class="document-dialog__link" :href="apiUrl(`documents/${encode(file.id)}/download`)">下载原文件</a>
                <!-- 保持下载入口可见，其他文件操作集中在弹窗底部。@author WangYunL -->
                <ElDropdown v-if="isPdf" ref="fileMenu" trigger="click" placement="top-end"
                    :teleported="false" max-height="min(45dvh, 320px)">
                    <ElButton ref="fileMenuButton" native-type="button">
                        文件操作 <ElIcon class="el-icon--right"><ArrowDown /></ElIcon>
                    </ElButton>
                    <template #dropdown>
                        <ElDropdownMenu>
                            <ElDropdownItem v-if="pdfPage" @click="copyPdfPage"><WorkspaceIcon name="link" />复制此页链接</ElDropdownItem>
                            <ElDropdownItem v-if="canUseReadingBookmarks" @click="showReadingBookmarks = !showReadingBookmarks">
                                <WorkspaceIcon name="list" />个人页书签
                            </ElDropdownItem>
                            <ElDropdownItem @click="openOffice"><WorkspaceIcon name="external" />用 ONLYOFFICE 查看</ElDropdownItem>
                            <template v-if="canCreatePdfCopy">
                                <ElDropdownItem divided @click="openSearchable()"><WorkspaceIcon name="scan" />生成可搜索 PDF</ElDropdownItem>
                                <ElDropdownItem @click="openAnnotation"><WorkspaceIcon name="comment" />批注并另存</ElDropdownItem>
                                <ElDropdownItem @click="protectionDialog.show(file)"><WorkspaceIcon name="lock" />下载加密副本</ElDropdownItem>
                            </template>
                        </ElDropdownMenu>
                    </template>
                </ElDropdown>
                <ElButton v-else-if="!image" native-type="button" @click="openOffice">用 ONLYOFFICE 查看</ElButton>
            </div>
        </template>
    </ElDialog>
    <PdfProtectionDialog ref="protectionDialog" />
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { useRouter } from 'vue-router';
import { ArrowDown } from '@element-plus/icons-vue';
import { ElButton, ElDialog, ElDropdown, ElDropdownItem, ElDropdownMenu, ElIcon } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { canQuickPreview, isImageDocument } from '@/utils/documentFormats.js';
import { pdfPageAddress } from '@/utils/pdfPageLink.js';
import { libraryFileAddress } from '@/utils/libraryFileLink.js';
import { rememberedPdfPage, rememberPdfPage } from '@/utils/pdfReadingPositions.js';
import DocumentOcrPanel from './DocumentOcrPanel.vue';
import PortablePdfPreview from './PortablePdfPreview.vue';
import PdfProtectionDialog from './PdfProtectionDialog.vue';
import PdfReadingBookmarksPanel from './PdfReadingBookmarksPanel.vue';
import QuickImagePreview from './QuickImagePreview.vue';
import QuickTextPreview from './QuickTextPreview.vue';
import { decodeTextPreview, textPreviewEncodings } from '@/utils/textPreviewDecoding.js';
import QuickCsvPreview from './QuickCsvPreview.vue';

/** 仅允许文件库中当前可管理的图片进入副本保存流程。@author WangYunL 2026-12-19 */
const emit = defineEmits(['opened', 'office', 'searchable', 'annotate', 'ocr-table', 'image-copy']);
const props = defineProps({ documents: { type: Array, default: () => [] }, username: String, enableOcrTableImport: Boolean });
const router = useRouter();
const visible = ref(false);
const file = ref(null);
const sequenceIds = shallowRef([]);
/** 打开时固定列表顺序，切换时仍从当前可访问文件取元数据，略过已离开文件库的项。@author WangYunL */
const previewSequence = computed(() => {
    if (!sequenceIds.value.length) return [];
    const byId = new Map(props.documents.map(item => [item.id, item]));
    return sequenceIds.value.map(id => byId.get(id)).filter(item => item && canQuickPreview(item.fileType));
});
const sequenceIndex = computed(() => previewSequence.value.findIndex(item => item.id === file.value?.id));
const initialPage = ref(1);
const pdfViewer = ref(null);
const resumed = ref(0);
const pdfPage = ref(0);
const pageNotice = ref('');
const pageAddress = ref('');
const textBytes = shallowRef(null);
const textEncoding = ref('auto');
const initialTextLine = ref(0);
const initialTool = ref('');
const decoded = computed(() => {
    if (!textBytes.value) return { content: '' };
    try {
        return decodeTextPreview(textBytes.value, textEncoding.value);
    } catch {
        return { error: '无法按当前编码解读原文，请切换编码。' };
    }
});
const encodingLabel = computed(() => textPreviewEncodings.find(([value]) => value === decoded.value.encoding)?.[1]);
const showCsvTable = ref(false);
const loading = ref(false);
const error = ref('');
const imageViewer = ref(null);
const imageReady = ref(false);
const showOcr = ref(false);
const protectedPdf = ref(false);
const showReadingBookmarks = ref(false);
const protectionDialog = ref(null);
const fileMenu = ref(null);
const fileMenuButton = ref(null);
/** PDF 使用按视口分配高度的弹窗，副本操作继续读取文件管理权限。@author WangYunL */
const isPdf = computed(() => file.value?.fileType === 'pdf');
/** 电子书共用分页画布，下载原件仍从文件库取 EPUB。@author WangYunL */
const isEpub = computed(() => file.value?.fileType === 'epub');
const isPagePreview = computed(() => isPdf.value || isEpub.value);
const canCreatePdfCopy = computed(() => isPdf.value && file.value.fileManagementAllowed && !protectedPdf.value);
const canUseReadingBookmarks = computed(() => canCreatePdfCopy.value && Boolean(props.username && file.value?.updatedAt && pdfPage.value));
const isText = computed(() => ['txt', 'csv'].includes(file.value?.fileType));
const image = computed(() => isImageDocument(file.value?.fileType));
const canSaveImageCopy = computed(() => image.value && props.documents.some(item => item.id === file.value.id && item.fileManagementAllowed));
const path = computed(() => `documents/${encode(file.value.id)}/quick-preview`);
const url = computed(() => {
    if (!file.value) return '';
    return apiUrl(isEpub.value ? `onlyoffice/conversion/${encode(file.value.id)}/pdf` : path.value);
});
let current;
let recorded = false;
let copyOperation = 0;
let openedFromPageLink = false;
let openedFromFileLink = false;
let readingAccount;
let explicitPage;
let movedBeyondTarget;

/** Esc 收起当前文件菜单，将焦点返回菜单按钮。@author WangYunL */
function dismissFileMenu(event) {
    const button = fileMenuButton.value?.$el;
    if (button?.getAttribute('aria-expanded') !== 'true') return;
    event.preventDefault();
    event.stopPropagation();
    fileMenu.value?.handleClose();
    button.focus({ preventScroll: true });
}

/** 当前页由原生阅读器回报，翻页时清理上一页的复制反馈。@author WangYunL */
function updatePdfPage({ page, total }) {
    copyOperation++;
    pdfPage.value = total > 0 ? page : 0;
    pageAddress.value = '';
    const outOfRange = total > 0 && page === 1 && initialPage.value > total;
    pageNotice.value = outOfRange && explicitPage ? '链接指定的页码超出范围，已从第 1 页打开。' : '';
    if (outOfRange) resumed.value = 0;
    if (pdfPage.value && recorded) {
        if (page !== (outOfRange ? 1 : initialPage.value)) movedBeyondTarget = true;
        saveReadingPosition();
    }
}

/** 指定页优先打开，只有继续翻页才将定位预览计入日常阅读位置。@author WangYunL */
function saveReadingPosition() {
    if (!visible.value || readingAccount !== props.username || !pdfPage.value) return;
    if (!explicitPage || movedBeyondTarget) rememberPdfPage(readingAccount, file.value, pdfPage.value);
}

function restartPdf() {
    resumed.value = 0;
    pdfViewer.value?.goTo(1);
}

/** 剪贴板不可用时，保留完整地址供手动复制。@author WangYunL */
function copyPdfPage() {
    if (!visible.value || !pdfPage.value || file.value?.fileType !== 'pdf') return;
    const page = pdfPage.value;
    void copyLocation(pdfPageAddress(router, file.value.id, page), `第 ${page} 页链接已复制。`);
}

function copyTextLine(line) {
    if (!visible.value || !isText.value || !decoded.value.encoding) return;
    const address = libraryFileAddress(router, file.value.id, { textLine: line, encoding: decoded.value.encoding });
    void copyLocation(address, `第 ${line} 行链接已复制。`);
}

async function copyLocation(address, notice) {
    const operation = ++copyOperation;
    try {
        await navigator.clipboard.writeText(address);
        if (operation === copyOperation && visible.value) {
            pageAddress.value = '';
            pageNotice.value = notice;
        }
    } catch {
        if (operation === copyOperation && visible.value) {
            pageNotice.value = '';
            pageAddress.value = address;
        }
    }
}

function clearLocationFeedback() {
    copyOperation++;
    pageNotice.value = '';
    pageAddress.value = '';
}

function changeTextEncoding() {
    initialTextLine.value = 0;
    clearLocationFeedback();
}

function reset() {
    current?.abort();
    clearPageLink();
    protectedPdf.value = false;
    sequenceIds.value = [];
    textBytes.value = null;
    file.value = null;
}

function resetIfClosed() {
    if (!visible.value) reset();
}

function loaded() {
    if (!visible.value || !file.value || recorded) return;
    imageReady.value = image.value;
    recorded = true;
    saveReadingPosition();
    emit('opened', file.value.id);
}

function mediaError() { error.value = '浏览器无法显示该文件，请下载原文件查看。'; }

/** 图片识别复用当前已加载的受权预览。@author WangYunL */
async function readOcrImage(_, signal) {
    if (!imageViewer.value) throw new Error('图片还未加载');
    return imageViewer.value.raster(signal);
}

/**
 * 记录本次打开的来源和初始工具，普通预览与连续切换使用默认模式。
 * @param {object} documentFile 当前文件元数据。
 * @param {object} options 入口工具、定位信息、编码及连续预览顺序。
 * @returns {Promise<void>} 打开预览并按需读取原文。
 * @author WangYunL 2026-12-20
 */
async function show(documentFile, options = {}) {
    const { page, fromPageLink = false, fromFileLink = false, sequence = [], textLine = 0, encoding = 'auto', tool = '' } = options;
    current?.abort();
    clearPageLink();
    sequenceIds.value = sequence;
    openedFromPageLink = fromPageLink;
    openedFromFileLink = fromFileLink;
    readingAccount = props.username;
    explicitPage = Number.isInteger(page) && page > 0;
    movedBeyondTarget = false;
    initialPage.value = explicitPage ? page : rememberedPdfPage(readingAccount, documentFile, null);
    resumed.value = !explicitPage && initialPage.value > 1 ? initialPage.value : 0;
    file.value = documentFile;
    recorded = false;
    textBytes.value = null;
    textEncoding.value = encoding;
    initialTextLine.value = textLine;
    initialTool.value = tool;
    showCsvTable.value = documentFile.fileType === 'csv' && tool === 'csv-table';
    error.value = '';
    imageReady.value = false;
    showOcr.value = false;
    protectedPdf.value = isPdf.value;
    showReadingBookmarks.value = false;
    visible.value = true;
    loading.value = isText.value;
    if (!isText.value) return;
    const operation = new AbortController();
    current = operation;
    try {
        const data = await request(path.value, { binary: true, signal: operation.signal });
        const bytes = await data.arrayBuffer();
        if (operation.signal.aborted) return;
        textBytes.value = new Uint8Array(bytes);
        loaded();
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '无法读取文本，请下载查看。');
    } finally {
        if (!operation.signal.aborted) loading.value = false;
    }
}

/** 切换文件复用打开流程，中止上一个文本请求并重建 PDF 阅读器。@author WangYunL */
function moveFile(direction) {
    const index = sequenceIndex.value;
    const next = index < 0 ? null : previewSequence.value[index + direction];
    if (next && visible.value) void show(next, { sequence: sequenceIds.value });
}

/** 关闭旧链接的预览，手动打开的预览由用户关闭。@author WangYunL */
function dismissPageLink() {
    if (openedFromPageLink) visible.value = false;
}

/** 路由离开内部链接时，仅收起由该链接打开的快速预览。@author WangYunL */
function dismissFileLink() {
    if (openedFromFileLink) visible.value = false;
}

/** 文件切换或关闭时作废未完成的剪贴板回执。@author WangYunL */
function clearPageLink() {
    copyOperation++;
    pdfPage.value = 0;
    pageNotice.value = '';
    pageAddress.value = '';
    resumed.value = 0;
}

function openOffice() {
    visible.value = false;
    emit('office', file.value);
}

/** 沿用副本权限，传入从文字预览确认的物理页列表。@author WangYunL */
function openSearchable(pages) {
    if (!canCreatePdfCopy.value) return;
    emit('searchable', file.value, pages);
    visible.value = false;
}

/** 关闭只读预览后在独立画布上批注，避免同时注册两个 PDF 编辑监听。@author WangYunL */
function openAnnotation() {
    emit('annotate', file.value);
    visible.value = false;
}

/** 保持原预览及 OCR 结果可返回，交给文件库处理新工作簿。@author WangYunL */
function sendOcrTable(table) {
    if (visible.value && file.value) emit('ocr-table', { ...table, sourceName: file.value.name });
}

onBeforeUnmount(reset);
defineExpose({ show, dismissPageLink, dismissFileLink, close: () => { visible.value = false; } });
</script>

<style scoped>
/* 显示原文且不执行任何文本中的标记，文件内容区域独立滚动。@author WangYunL */
.quick-preview { min-height: 100px; }
.quick-preview__sequence { display: flex; align-items: center; justify-content: center; flex-wrap: wrap; gap: 8px; padding-bottom: 10px; }
.quick-preview__sequence span { font-size: 13px; color: var(--office-muted); }
.quick-preview__resume { display: flex; flex-wrap: wrap; gap: 6px 10px; align-items: center; margin-bottom: 6px; }
.quick-preview__csv-mode { display: flex; gap: 6px; margin-bottom: 8px; }
.quick-preview__csv-mode button + button { margin-inline-start: 0; }
.quick-preview__csv-mode button[aria-pressed='true'] { color: var(--office-accent); border-color: currentColor; }
.quick-preview__encoding { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; margin-bottom: 8px; }
.quick-preview__encoding select { padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.quick-preview__address label { display: grid; gap: 6px; margin-top: 10px; }
.quick-preview__address input { box-sizing: border-box; width: 100%; padding: 6px; }

/* PDF 标题和底部操作留在可视区域，阅读区优先填满中间空间，超出时在弹窗正文内滚动。@author WangYunL */
:global(.quick-preview-dialog--pdf) {
    display: flex; flex-direction: column;
    height: calc(100dvh - var(--el-dialog-margin-top) * 2);
    margin-bottom: var(--el-dialog-margin-top);
}
:global(.quick-preview-dialog--pdf > .el-dialog__header),
:global(.quick-preview-dialog--pdf > .el-dialog__footer) { flex: none; }
:global(.quick-preview-dialog--pdf > .el-dialog__body) {
    flex: 1 1 0; min-height: 0; overflow: auto; padding-block: 10px !important;
}
.quick-preview--pdf { display: flex; flex-direction: column; min-height: 100%; }
.quick-preview--pdf :deep(.portable-pdf:not(.is-presenting)) { display: flex; flex: 1 0 auto; flex-direction: column; }
.quick-preview--pdf :deep(.portable-pdf:not(.is-presenting) .portable-pdf__body) { flex: 1 0 auto; }
.quick-preview--pdf :deep(.portable-pdf:not(.is-presenting) .portable-pdf__stage) {
    height: auto; min-height: clamp(144px, 28dvh, 220px);
}
</style>
