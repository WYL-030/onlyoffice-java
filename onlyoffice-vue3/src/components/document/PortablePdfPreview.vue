<template>
    <section ref="preview" class="portable-pdf" :class="{ 'is-presenting': presenting }"
        aria-label="PDF 预览" :aria-busy="loading" @keydown="previewShortcut">
        <div v-if="presenting" class="portable-pdf__present-tools" role="group" aria-label="PDF 全屏阅读">
            <span class="portable-pdf__present-title">{{ workspaceFileName }}</span>
            <button type="button" :disabled="page <= 1" @click="goTo(page - 1)">上一页</button>
            <span aria-live="polite">第 {{ page }} / {{ pageCount }} 页</span>
            <button type="button" :disabled="page >= pageCount" @click="goTo(page + 1)">下一页</button>
            <button type="button" @click="exitPresentation">退出全屏</button>
        </div>
        <!-- 翻页和阅读设置直接可用，检查及处理通过菜单调用现有入口。@author WangYunL -->
        <div v-if="pageCount" v-show="!presenting" class="portable-pdf__tools" role="group" aria-label="PDF 阅读工具">
            <div class="portable-pdf__tool-group" role="group" aria-label="PDF 页码导航">
                <div v-if="workspaceFileName" class="portable-pdf__history" role="group" aria-label="PDF 浏览历史">
                    <button type="button" aria-label="返回上一浏览页" :title="previousVisit ? '返回第 ' + previousVisit + ' 页' : '返回上一浏览页'"
                        :disabled="!previousVisit" @click="moveHistory(-1)"><Back aria-hidden="true" /></button>
                    <button type="button" aria-label="前进到下一浏览页" :title="nextVisit ? '前进到第 ' + nextVisit + ' 页' : '前进到下一浏览页'"
                        :disabled="!nextVisit" @click="moveHistory(1)"><Right aria-hidden="true" /></button>
                </div>
                <button type="button" aria-label="上一页" title="上一页" :disabled="page <= 1" @click="goTo(page - 1)">
                    <ArrowLeft aria-hidden="true" />
                </button>
                <form class="portable-pdf__pagination" @submit.prevent="submitPage">
                    <input v-model="requestedPage" :aria-label="pageLabels.length ? 'PDF 物理页码' : 'PDF 页码'"
                        title="输入页码后按 Enter 跳转" inputmode="numeric" size="4" @blur="requestedPage = String(page)">
                    <span aria-hidden="true">/ {{ pageCount }}</span>
                    <span class="portable-pdf__page-status" aria-live="polite">第 {{ page }} 页，共 {{ pageCount }} 页</span>
                </form>
                <button type="button" aria-label="下一页" title="下一页" :disabled="page >= pageCount" @click="goTo(page + 1)">
                    <ArrowRight aria-hidden="true" />
                </button>
            </div>
            <div class="portable-pdf__tool-group" role="group" aria-label="PDF 阅读设置">
                <select v-model="scale" aria-label="PDF 缩放" title="缩放" @change="reader?.zoom(scale)">
                    <option value="page-width">适合宽度</option><option value="page-fit">适合整页</option>
                    <option value="0.75">75%</option><option value="1">100%</option>
                    <option value="1.25">125%</option><option value="1.5">150%</option><option value="2">200%</option>
                </select>
                <select v-if="workspaceFileName && pdf" v-model="rotation" aria-label="PDF 阅读方向" title="阅读方向"
                    @change="reader?.rotate(rotation)">
                    <option :value="0">原方向</option>
                    <option :value="90">向右转 90°</option>
                    <option :value="180">旋转 180°</option>
                    <option :value="270">向左转 90°</option>
                </select>
            </div>
            <div class="portable-pdf__tool-group" role="group" aria-label="PDF 阅读辅助">
                <button type="button" :aria-expanded="showOutline" @click="toggleOutline">目录</button>
                <button v-if="workspaceFileName && pdf" type="button"
                    :aria-expanded="sidebar === 'thumbnails'" @click="toggleSidebar('thumbnails')">缩略图</button>
                <button ref="searchButton" type="button" :aria-expanded="searchVisible" :aria-controls="searchId"
                    aria-keyshortcuts="Control+F Meta+F" title="查找 PDF 文字（Ctrl+F / ⌘F）" @click="setSearchVisible(!searchVisible)">
                    <Search aria-hidden="true" />查找
                </button>
                <button v-if="enablePresentation && fullscreenSupported" ref="presentButton" type="button"
                    aria-label="全屏阅读" title="全屏阅读" :disabled="presentationBusy || loading" @click="enterPresentation">
                    <FullScreen aria-hidden="true" /><span class="portable-pdf__fullscreen-label">全屏阅读</span>
                </button>
            </div>
            <div v-if="(workspaceFileName && pdf) || hasPdfTools" class="portable-pdf__tool-group portable-pdf__menus"
                @keydown.esc.capture="dismissMenu">
                <ElDropdown v-if="workspaceFileName && pdf" ref="viewMenu" trigger="click" placement="bottom-end"
                    :teleported="false" :popper-options="menuPosition" max-height="min(45dvh, 360px)"
                    @visible-change="trackMenu($event, viewMenu, viewMenuButton)">
                    <button ref="viewMenuButton" type="button">查看 <ArrowDown aria-hidden="true" /></button>
                    <template #dropdown>
                        <ElDropdownMenu>
                            <ElDropdownItem :aria-expanded="sidebar === 'layout'" @click="toggleSidebar('layout')"><WorkspaceIcon name="layout" />页面版式</ElDropdownItem>
                            <ElDropdownItem @click="metadataDialog.show(pdf)"><WorkspaceIcon name="info" />文档属性</ElDropdownItem>
                            <ElDropdownItem v-if="workspaceCopySource" @click="fontInventoryDialog?.show()"><WorkspaceIcon name="text" />字体清单</ElDropdownItem>
                            <ElDropdownItem v-if="workspaceCopySource" @click="signatureInventoryDialog?.show()"><WorkspaceIcon name="shield" />签名信息</ElDropdownItem>
                            <template v-if="copyAllowed">
                                <ElDropdownItem divided :aria-expanded="sidebar === 'comments'" @click="toggleSidebar('comments')"><WorkspaceIcon name="comment" />批注清单</ElDropdownItem>
                                <ElDropdownItem :aria-expanded="sidebar === 'links'" @click="toggleSidebar('links')"><WorkspaceIcon name="link" />链接检查</ElDropdownItem>
                                <ElDropdownItem :aria-expanded="sidebar === 'attachments'" @click="toggleSidebar('attachments')"><WorkspaceIcon name="attachment" />PDF 附件</ElDropdownItem>
                            </template>
                        </ElDropdownMenu>
                    </template>
                </ElDropdown>
                <ElDropdown v-if="hasPdfTools" ref="pdfToolsMenu" trigger="click" placement="bottom-end"
                    :teleported="false" :popper-options="menuPosition" max-height="min(45dvh, 360px)"
                    @visible-change="trackMenu($event, pdfToolsMenu, pdfToolsMenuButton)">
                    <button ref="pdfToolsMenuButton" type="button" class="portable-pdf__tool-primary">PDF 工具 <ArrowDown aria-hidden="true" /></button>
                    <template #dropdown>
                        <ElDropdownMenu>
                            <template v-if="copyAllowed">
                                <ElDropdownItem v-if="workspaceFileName" :aria-expanded="showImages" @click="showImages = !showImages"><WorkspaceIcon name="image" />导出图片</ElDropdownItem>
                                <ElDropdownItem v-if="workspaceFileName" @click="textExportDialog?.show(page)"><WorkspaceIcon name="text" />导出文字</ElDropdownItem>
                                <ElDropdownItem v-if="enableOcr" :aria-expanded="showOcr" @click="showOcr = !showOcr"><WorkspaceIcon name="scan" />文字识别</ElDropdownItem>
                            </template>
                            <template v-if="workspaceCopySource">
                                <ElDropdownItem v-if="copyAllowed" @click="embeddedImagesDialog?.show(pdf, page)">
                                    <WorkspaceIcon name="image" />提取内嵌图片
                                </ElDropdownItem>
                                <ElDropdownItem :divided="copyAllowed && Boolean(workspaceFileName || enableOcr)"
                                    @click="extractDialog?.show(pdf, page)"><WorkspaceIcon name="split" />提取页面</ElDropdownItem>
                                <ElDropdownItem @click="cropDialog.show(pdf, page)"><WorkspaceIcon name="crop" />裁剪页边</ElDropdownItem>
                                <ElDropdownItem @click="nupDialog?.show(pdf, page)"><WorkspaceIcon name="grid" />多页合版</ElDropdownItem>
                                <ElDropdownItem @click="openBookmarkCopy()"><WorkspaceIcon name="list" />制作书签目录</ElDropdownItem>
                                <ElDropdownItem @click="pageLabelsDialog?.show(pageCount)"><WorkspaceIcon name="list" />设置页码标签</ElDropdownItem>
                                <ElDropdownItem @click="watermarkDialog.show(pdf, page)"><WorkspaceIcon name="watermark" />添加水印</ElDropdownItem>
                                <ElDropdownItem @click="compressionDialog.show()"><WorkspaceIcon name="compress" />压缩 PDF</ElDropdownItem>
                            </template>
                            <ElDropdownItem v-if="workspaceFileName && copyAllowed" divided @click="redactionDialog.show(pdf, page)"><WorkspaceIcon name="shield" />区域脱敏</ElDropdownItem>
                        </ElDropdownMenu>
                    </template>
                </ElDropdown>
            </div>
        </div>
        <div v-if="pageLabels.length" v-show="!presenting" class="portable-pdf__labels">
            <PdfPageLabelJump :labels="pageLabels" @page="goTo" />
            <span v-if="currentPageLabel" class="portable-pdf__page-label">当前标签 {{ currentPageLabel }}</span>
        </div>
        <form v-if="pageCount" v-show="searchVisible && !presenting" :id="searchId" class="portable-pdf__search"
            aria-label="查找 PDF 文字" @submit.prevent="search()" @keydown.esc.stop.prevent="setSearchVisible(false)">
            <input ref="searchField" v-model="keyword" type="search" maxlength="160" aria-label="PDF 查找关键词"
                placeholder="查找 PDF 文字" @input="clearResults" @keydown.shift.enter.prevent="search(true)">
            <button type="submit" :disabled="!keyword.trim()">查找</button>
            <button type="button" :disabled="!matches?.total" @click="search(true)">上一个匹配</button>
            <button type="button" :disabled="!matches?.total" @click="search(false)">下一个匹配</button>
            <label><input v-model="caseSensitive" type="checkbox" @change="refreshSearch">区分大小写</label>
            <label><input v-model="entireWord" type="checkbox" @change="refreshSearch">全词匹配</label>
            <button v-if="matches?.total" type="button" :aria-expanded="sidebar === 'matches'"
                @click="toggleSidebar('matches')">匹配页（{{ matchedPages.length }}）</button>
            <span class="portable-pdf__status" role="status">{{ searchStatus }}</span>
            <button type="button" class="portable-pdf__search-close" aria-label="收起查找" title="收起查找" @click="setSearchVisible(false)">
                <Close aria-hidden="true" />
            </button>
        </form>
        <DocumentOcrPanel v-if="showOcr && pageCount" v-show="!presenting" :page="page" :page-count="pageCount" :read-page="readOcrPage"
            :enable-table-import="enableOcrTableImport" @ocr-table="emit('ocr-table', $event)"
            @page="goTo" @close="showOcr = false" />
        <PdfPageImageExport v-if="showImages && pdf" v-show="!presenting" :document-pdf="pdf" :file-name="workspaceFileName" :page="page" />
        <form v-if="passwordRequest" class="portable-pdf__password" aria-label="解锁 PDF" @submit.prevent="unlockPdf">
            <p v-if="incorrectPassword" class="document-dialog__error" role="alert">PDF 打开密码不正确，请重试。</p>
            <label>PDF 打开密码
                <input ref="passwordInput" v-model="password" type="password" autocomplete="off" required />
            </label>
            <button type="submit" :disabled="!password.length">解锁预览</button>
            <button type="button" @click="cancelUnlock">取消解锁</button>
        </form>
        <p v-if="loading" role="status">正在加载 PDF…</p>
        <p v-if="loadError || renderError" class="document-dialog__error" role="alert">{{ loadError || renderError }}</p>
        <p v-if="presentationError" class="document-dialog__error" role="alert">{{ presentationError }}</p>
        <p v-if="pdf && workspaceFileName && !copyAllowed" class="portable-pdf__status" role="status">此 PDF 的权限设置限制复制内容。</p>
        <div v-show="!loadError" class="portable-pdf__body"
            :class="{ 'has-outline': showOutline, 'has-details': sidebar && !showOutline }">
            <PdfOutlinePanel v-if="outlineRequested && pdf" v-show="showOutline" :document-pdf="pdf" :page="page"
                :active="showOutline && !presenting" :export-file-name="copyAllowed ? workspaceFileName : ''"
                :page-labels="pageLabels" @page="goTo" />
            <PdfCommentPanel v-if="sidebar === 'comments' && pdf" :document-pdf="pdf" :page="page" :file-name="workspaceFileName"
                @locate="locatePdfItem" />
            <PdfLinkPanel v-else-if="sidebar === 'links' && pdf && copyAllowed" :document-pdf="pdf" :file-name="workspaceFileName"
                :page-labels="pageLabels" @locate="locatePdfItem" @target="goTo" />
            <PdfEmbeddedFilesPanel v-else-if="sidebar === 'attachments' && pdf && copyAllowed" :document-pdf="pdf"
                :can-add="Boolean(workspaceCopySource)" @locate="locatePdfItem" @add="attachmentCopyDialog?.show()" />
            <PdfPageLayoutPanel v-else-if="sidebar === 'layout' && pdf" :document-pdf="pdf" :page="page"
                :page-labels="pageLabels" :file-name="workspaceFileName" :can-extract="Boolean(workspaceCopySource)"
                @page="goTo" @extract="extractLayoutPages" />
            <PdfThumbnailPanel v-else-if="sidebar === 'thumbnails' && pdf" v-model:size="thumbnailSize" :document-pdf="pdf" :page="page"
                :page-labels="pageLabels" :rotation="rotation" @page="goTo" />
            <nav v-else-if="sidebar === 'matches'" class="portable-pdf__outline" aria-label="PDF 匹配页">
                <button v-if="workspaceCopySource && pdf && copyAllowed && matchedPages.length" type="button"
                    class="portable-pdf__matches-extract" @click="extractMatchedPages">提取匹配页</button>
                <button v-if="workspaceFileName && pdf && copyAllowed && matchedPages.length" type="button"
                    class="portable-pdf__matches-extract" @click="exportMatchedText">导出命中页文字</button>
                <p v-if="!visibleMatches.length" role="status">{{ searchStatus }}</p>
                <template v-else>
                    <ul :key="matchGroup">
                        <li v-for="item in visibleMatches" :key="item.number">
                            <button type="button" :aria-current="item.number === page ? 'page' : undefined" @click="goTo(item.number)">
                                第 {{ item.number }} 页<span v-if="pageLabels[item.number - 1]"> · 标签 {{ pageLabels[item.number - 1] }}</span>
                                · {{ item.count }} 处
                            </button>
                        </li>
                    </ul>
                    <div v-if="matchGroups > 1" class="portable-pdf__match-groups" aria-label="匹配页分组" role="group">
                        <button type="button" :disabled="matchGroup === 1" @click="matchGroup--">上一组</button>
                        <span>{{ matchGroup }} / {{ matchGroups }}</span>
                        <button type="button" :disabled="matchGroup === matchGroups" @click="matchGroup++">下一组</button>
                    </div>
                </template>
            </nav>
            <div class="portable-pdf__stage">
                <div ref="container" class="portable-pdf__viewer" tabindex="0" aria-label="PDF 页面"
                    :aria-keyshortcuts="presenting ? 'ArrowLeft ArrowRight PageUp PageDown Home End' : undefined">
                    <div class="pdfViewer"></div>
                </div>
            </div>
        </div>
        <PdfMetadataDialog v-if="workspaceFileName" ref="metadataDialog" :copy-source="workspaceCopySource" />
        <PdfFontInventoryDialog v-if="workspaceCopySource" ref="fontInventoryDialog" :copy-source="workspaceCopySource" />
        <PdfSignatureInventoryDialog v-if="workspaceCopySource" ref="signatureInventoryDialog" :copy-source="workspaceCopySource" @page="goTo" />
        <PdfPageLabelsDialog v-if="workspaceCopySource" ref="pageLabelsDialog" :copy-source="workspaceCopySource" />
        <PdfCompressionDialog v-if="workspaceCopySource" ref="compressionDialog" :copy-source="workspaceCopySource" />
        <PdfCropDialog v-if="workspaceCopySource" ref="cropDialog" :copy-source="workspaceCopySource" />
        <PdfWatermarkDialog v-if="workspaceCopySource" ref="watermarkDialog" :copy-source="workspaceCopySource" />
        <PdfNupDialog v-if="workspaceCopySource" ref="nupDialog" :copy-source="workspaceCopySource" />
        <PdfBookmarkDialog v-if="workspaceCopySource" ref="bookmarkDialog" :copy-source="workspaceCopySource" />
        <PdfEmbeddedImagesDialog v-if="workspaceCopySource" ref="embeddedImagesDialog" :copy-source="workspaceCopySource" />
        <PdfAttachmentCopyDialog v-if="workspaceCopySource" ref="attachmentCopyDialog" :copy-source="workspaceCopySource" />
        <PdfPageExtractDialog v-if="workspaceCopySource" ref="extractDialog" :copy-source="workspaceCopySource" :page-labels="pageLabels" />
        <PdfTextExportDialog v-if="workspaceFileName && pdf && copyAllowed" ref="textExportDialog" :pdf="pdf" :file-name="workspaceFileName"
            :can-prepare-ocr="Boolean(workspaceCopySource)" @prepare-ocr="emit('prepare-ocr', $event)" />
        <PdfRedactionDialog v-if="workspaceFileName" ref="redactionDialog" :file-name="workspaceFileName" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, useId, watch } from 'vue';
import { ArrowDown, ArrowLeft, ArrowRight, Back, Close, FullScreen, Right, Search } from '@element-plus/icons-vue';
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { createPdfPreview, loadPdfPreview, readPdfPageLabels } from '@/utils/pdfPreviewViewer.js';
import { rasterPdfPage } from '@/utils/ocrRaster.js';
import DocumentOcrPanel from './DocumentOcrPanel.vue';
import PdfCommentPanel from './PdfCommentPanel.vue';
import PdfLinkPanel from './PdfLinkPanel.vue';
import PdfEmbeddedFilesPanel from './PdfEmbeddedFilesPanel.vue';
import PdfPageLayoutPanel from './PdfPageLayoutPanel.vue';
import PdfThumbnailPanel from './PdfThumbnailPanel.vue';
import PdfOutlinePanel from './PdfOutlinePanel.vue';
import PdfPageLabelJump from './PdfPageLabelJump.vue';
import PdfPageImageExport from './PdfPageImageExport.vue';
import PdfMetadataDialog from './PdfMetadataDialog.vue';
import PdfFontInventoryDialog from './PdfFontInventoryDialog.vue';
import PdfSignatureInventoryDialog from './PdfSignatureInventoryDialog.vue';
import PdfPageLabelsDialog from './PdfPageLabelsDialog.vue';
import PdfCompressionDialog from './PdfCompressionDialog.vue';
import PdfCropDialog from './PdfCropDialog.vue';
import PdfWatermarkDialog from './PdfWatermarkDialog.vue';
import PdfNupDialog from './PdfNupDialog.vue';
import PdfBookmarkDialog from './PdfBookmarkDialog.vue';
import PdfEmbeddedImagesDialog from './PdfEmbeddedImagesDialog.vue';
import PdfAttachmentCopyDialog from './PdfAttachmentCopyDialog.vue';
import PdfPageExtractDialog from './PdfPageExtractDialog.vue';
import PdfTextExportDialog from './PdfTextExportDialog.vue';
import PdfRedactionDialog from './PdfRedactionDialog.vue';

/** 文件库 PDF 可采用原稿打开选项，其余预览继续使用原来的单页阅读器。@author WangYunL */
const props = defineProps({
    url: { type: String, required: true }, requestHeaders: Object, enableOcr: Boolean, initialPage: Number,
    workspaceFileName: String, workspaceCopySource: Object, enablePresentation: Boolean, enableOcrTableImport: Boolean,
    useInitialView: Boolean
});
const emit = defineEmits(['loaded', 'protection', 'page-state', 'prepare-ocr', 'ocr-table']);
const loading = ref(true);
const page = ref(1);
const pageCount = ref(0);
/** 仅记录当前预览访问过的物理页，不与浏览器路由历史共享。@author WangYunL */
const visitLimit = 100;
const visits = shallowRef([]);
const visitIndex = ref(-1);
const previousVisit = computed(() => visits.value[visitIndex.value - 1]);
const nextVisit = computed(() => visits.value[visitIndex.value + 1]);
const pageLabels = shallowRef([]);
const currentPageLabel = computed(() => pageLabels.value[page.value - 1] || '');
// 供打印预览选择当前物理页，不需要重复解析 PDF。@author WangYunL
watch([page, pageCount], ([current, total]) => emit('page-state', { page: current, total }));
const requestedPage = ref('1');
const scale = ref('page-width');
const rotation = ref(0);
const loadError = ref('');
const renderError = ref('');
const container = ref(null);
/** 全屏复用已加载的画布，缩放偏好仍保存于普通阅读器。@author WangYunL */
const preview = ref(null);
const presentButton = ref(null);
const fullscreenSupported = document.fullscreenEnabled === true;
const presenting = ref(false);
const presentationBusy = ref(false);
const presentationError = ref('');
/** 查找按需展开，收起时保留阅读位置和匹配上下文。@author WangYunL */
const searchId = useId();
const searchVisible = ref(false);
const searchButton = ref(null);
const searchField = ref(null);
const keyword = ref('');
const activeQuery = ref('');
const matches = ref(null);
const caseSensitive = ref(false);
const entireWord = ref(false);
const matchGroupSize = 24;
const matchGroup = ref(1);
const matchedPages = shallowRef([]);
const matchGroups = computed(() => Math.ceil(matchedPages.value.length / matchGroupSize));
const visibleMatches = computed(() => matchedPages.value.slice((matchGroup.value - 1) * matchGroupSize, matchGroup.value * matchGroupSize));
/** 目录和各检查清单占用同一个侧栏位置，切换时关闭旧面板。@author WangYunL */
const sidebar = ref('');
/** 同一文件切换侧栏时保留缩略图大小，换文件恢复标准。@author WangYunL */
const thumbnailSize = ref('normal');
const showOutline = computed(() => sidebar.value === 'outline');
/** 图片导出只在授权文件库预览中启用。@author WangYunL */
const showImages = ref(false);
const showOcr = ref(false);
const outlineRequested = ref(false);
let reader;
const pdf = shallowRef(null);
const metadataDialog = ref(null);
const fontInventoryDialog = ref(null);
const signatureInventoryDialog = ref(null);
const pageLabelsDialog = ref(null);
/** 关闭预览或切换源文件时同步回收已生成的压缩副本。@author WangYunL */
const compressionDialog = ref(null);
const cropDialog = ref(null);
const watermarkDialog = ref(null);
/** 合版使用当前预览的 PDF 快照，换源时同时回收样张。@author WangYunL */
const nupDialog = ref(null);
const bookmarkDialog = ref(null);
const embeddedImagesDialog = ref(null);
const attachmentCopyDialog = ref(null);
/** 换源或离开预览时终止提取请求。@author WangYunL */
const extractDialog = ref(null);
/** 文字导出沿用当前预览的复制许可，换源前主动取消。@author WangYunL */
const textExportDialog = ref(null);
const redactionDialog = ref(null);
const copyAllowed = ref(true);
const hasPdfTools = computed(() => Boolean(pdf.value &&
    (props.workspaceCopySource || (copyAllowed.value && (props.workspaceFileName || props.enableOcr)))));
/** 菜单相对视口定位，便于在可滚动正文的边缘展开，并留在阅读器的焦点范围内。@author WangYunL */
const menuPosition = { strategy: 'fixed' };
const viewMenu = ref(null);
const viewMenuButton = ref(null);
const pdfToolsMenu = ref(null);
const pdfToolsMenuButton = ref(null);
const openedMenu = shallowRef(null);
const passwordRequest = shallowRef(null);
const password = ref('');
const passwordInput = ref(null);
const incorrectPassword = ref(false);
let generation = 0;

const searchStatus = computed(() => {
    if (!activeQuery.value) return '';
    if (!matches.value) return '正在查找全文…';
    return matches.value.total ? `第 ${matches.value.current} / ${matches.value.total} 处匹配` : '没有找到匹配文字';
});

function clearResults() {
    const hadQuery = Boolean(activeQuery.value);
    activeQuery.value = '';
    matches.value = null;
    matchedPages.value = [];
    if (sidebar.value === 'matches') sidebar.value = '';
    if (hadQuery) reader?.clearSearch();
}

async function read(url) {
    const current = ++generation;
    presentationError.value = '';
    if (presenting.value) void exitPresentation();
    metadataDialog.value?.close();
    fontInventoryDialog.value?.close();
    signatureInventoryDialog.value?.close();
    pageLabelsDialog.value?.close();
    compressionDialog.value?.close();
    cropDialog.value?.close();
    watermarkDialog.value?.close();
    nupDialog.value?.close();
    bookmarkDialog.value?.close();
    embeddedImagesDialog.value?.close();
    attachmentCopyDialog.value?.close();
    extractDialog.value?.close();
    textExportDialog.value?.close();
    redactionDialog.value?.close();
    reader?.destroy();
    reader = undefined;
    pdf.value = null;
    copyAllowed.value = !props.workspaceFileName;
    passwordRequest.value = null;
    password.value = '';
    incorrectPassword.value = false;
    emit('protection', false);
    page.value = 1;
    requestedPage.value = '1';
    pageCount.value = 0;
    visits.value = [];
    visitIndex.value = -1;
    pageLabels.value = [];
    scale.value = 'page-width';
    rotation.value = 0;
    loadError.value = '';
    renderError.value = '';
    loading.value = true;
    openedMenu.value = null;
    searchVisible.value = false;
    keyword.value = '';
    caseSensitive.value = false;
    entireWord.value = false;
    clearResults();
    sidebar.value = '';
    thumbnailSize.value = 'normal';
    showImages.value = false;
    showOcr.value = false;
    outlineRequested.value = false;
    let opened = false;
    let requestedPassword = false;
    try {
        const dependencies = await loadPdfPreview();
        if (current !== generation || !container.value) return;
        reader = createPdfPreview(dependencies, url, container.value, {
            initialized(count, initialView) {
                if (current !== generation) return;
                pageCount.value = count;
                if (initialView?.scale) scale.value = initialView.scale;
                if (initialView?.sidebar && (initialView.sidebar !== 'attachments' || copyAllowed.value)) {
                    sidebar.value = initialView.sidebar;
                    if (showOutline.value) outlineRequested.value = true;
                }
                reader.zoom(scale.value);
                const target = props.initialPage ?? initialView?.page;
                if (Number.isInteger(target) && target > 1 && target <= count) goTo(target);
                if (props.workspaceFileName) recordVisit(page.value);
            },
            pageChanged(number) {
                if (current !== generation) return;
                page.value = number;
                requestedPage.value = String(number);
                renderError.value = '';
                if (visitIndex.value >= 0) recordVisit(number);
            },
            pageRendered(error) {
                if (current !== generation) return;
                loading.value = false;
                if (error) renderError.value = '当前页无法显示，可以尝试翻页或下载。';
                else if (!opened) {
                    opened = true;
                    emit('loaded');
                }
            },
            matches(query, count) {
                if (current !== generation || !activeQuery.value || query !== activeQuery.value) return;
                if (!matches.value || matches.value.total !== count.total) {
                    matchedPages.value = count.total ? reader.matchingPages() : [];
                }
                matches.value = count;
            },
            password: props.workspaceFileName ? (submit, incorrect) => {
                if (current !== generation) return;
                requestedPassword = true;
                emit('protection', true);
                passwordRequest.value = submit;
                password.value = '';
                incorrectPassword.value = incorrect;
                loading.value = false;
                void nextTick(() => passwordInput.value?.focus());
            } : undefined,
            permissions: props.workspaceFileName ? (encrypted, allowed) => {
                if (current !== generation) return;
                copyAllowed.value = allowed;
                emit('protection', encrypted || requestedPassword);
            } : undefined
        }, props.requestHeaders, { useInitialView: props.useInitialView });
        const documentPdf = await reader.promise;
        if (current === generation) {
            pdf.value = documentPdf;
            void readPageLabels(documentPdf, current);
        }
    } catch {
        if (current === generation) {
            loading.value = false;
            loadError.value = 'PDF 无法预览，请在新标签打开或下载原文件。';
        }
    }
}

/** 页码标签按 PDF 元数据读取，加载失败继续使用物理页。@author WangYunL */
async function readPageLabels(documentPdf, current) {
    const labels = await readPdfPageLabels(documentPdf);
    if (current === generation) pageLabels.value = labels;
}

/** 解锁密码只交给此 PDF.js 加载任务，提交后立即清空输入。@author WangYunL */
function unlockPdf() {
    if (!passwordRequest.value || !password.value.length) return;
    const submit = passwordRequest.value;
    const value = password.value;
    password.value = '';
    passwordRequest.value = null;
    loading.value = true;
    submit(value);
}

function cancelUnlock() {
    generation++;
    password.value = '';
    passwordRequest.value = null;
    loading.value = false;
    loadError.value = '已取消解锁，可关闭后重新预览。';
    reader?.destroy();
    reader = undefined;
}

function goTo(number) {
    reader?.goTo(number);
    requestedPage.value = String(page.value);
}

/** 手工制作和导入个人书签复用同一个副本编辑器。@author WangYunL */
function openBookmarkCopy(selected = []) {
    if (pdf.value && props.workspaceCopySource) bookmarkDialog.value?.show(pdf.value, page.value, selected);
}

/** 从当前预览打开选页，将所选书签名称和物理页码送入提取设置。@author WangYunL */
function extractBookmarkedPages(bookmarks) {
    if (pdf.value && props.workspaceCopySource && bookmarks.length) {
        extractDialog.value?.show(pdf.value, page.value, { pages: bookmarks.map(item => item.page), bookmarks });
    }
}

defineExpose({ goTo, openBookmarkCopy, extractBookmarkedPages });

/** 从历史页继续浏览时，以当前页为分支起点，去掉原来的前进记录。@author WangYunL */
function recordVisit(number) {
    if (visits.value[visitIndex.value] === number) return;
    visits.value = [...visits.value.slice(Math.max(0, visitIndex.value - visitLimit + 2), visitIndex.value + 1), number];
    visitIndex.value = visits.value.length - 1;
}

function moveHistory(direction) {
    const index = visitIndex.value + direction;
    const target = visits.value[index];
    if (!reader || !target) return;
    // 先移动游标；阅读器同步回报该页时，recordVisit 会识别为当前条目。@author WangYunL
    visitIndex.value = index;
    goTo(target);
}

/** 识别沿用授权快照，大字复识从 PDF 以较低倍率重新渲染。@author WangYunL */
function readOcrPage(number, signal, sampleRatio) {
    return rasterPdfPage(pdf.value, number, signal, undefined, sampleRatio);
}

function submitPage() {
    const number = Number(requestedPage.value);
    if (Number.isInteger(number) && number >= 1 && number <= pageCount.value) goTo(number);
    else requestedPage.value = String(page.value);
}

/** 更改匹配规则重新查找，继续浏览同一批结果时沿用 PDF.js 的上下文。@author WangYunL */
function search(previous = false, refresh = false) {
    const query = keyword.value.trim();
    if (!query || !reader) return;
    const again = !refresh && query === activeQuery.value;
    activeQuery.value = query;
    if (!again) {
        matches.value = null;
        matchedPages.value = [];
        matchGroup.value = 1;
    }
    reader.search(query, again, previous, { caseSensitive: caseSensitive.value, entireWord: entireWord.value });
}

function refreshSearch() {
    if (activeQuery.value) search(false, true);
}

/** 使用全文查找的完整页列表，侧栏分页与页内命中次数不影响提取。@author WangYunL */
function extractMatchedPages() {
    if (!activeQuery.value || !matchedPages.value.length) return;
    extractDialog.value?.show(pdf.value, page.value, {
        query: activeQuery.value,
        pages: matchedPages.value.map(item => item.number)
    });
}

/** 页面版式和阅读器取页使用当前已加载的同一份 PDF。@author WangYunL */
function extractLayoutPages(selection) {
    if (pdf.value && props.workspaceCopySource) extractDialog.value?.show(pdf.value, page.value, selection);
}

/** 文字导出沿用完整命中页清单，侧栏分页只用于展示。@author WangYunL */
function exportMatchedText() {
    if (!activeQuery.value || !matchedPages.value.length) return;
    textExportDialog.value?.show(page.value, {
        query: activeQuery.value,
        pages: matchedPages.value.map(item => item.number)
    });
}

/** 全屏中继续使用现有页码与浏览历史；退出时浏览器或按钮都走同一恢复流程。@author WangYunL */
async function syncPresentation() {
    const active = Boolean(preview.value && document.fullscreenElement === preview.value);
    if (presenting.value === active) return;
    presenting.value = active;
    await nextTick();
    if (active !== presenting.value || !preview.value) return;
    reader?.zoom(active ? 'page-fit' : scale.value);
    (active ? container.value : presentButton.value)?.focus({ preventScroll: true });
}

async function enterPresentation() {
    const element = preview.value;
    if (!element || presentationBusy.value || !reader) return;
    presentationBusy.value = true;
    presentationError.value = '';
    try {
        await element.requestFullscreen();
    } catch {
        if (element.isConnected) presentationError.value = '当前浏览器无法进入全屏阅读。';
    } finally {
        presentationBusy.value = false;
    }
}

async function exitPresentation() {
    if (!preview.value || document.fullscreenElement !== preview.value) return;
    try {
        await document.exitFullscreen();
    } catch {
        if (preview.value?.isConnected) presentationError.value = '无法退出全屏，可按 Esc 返回普通预览。';
    }
}

/** 两个菜单切换时，前一个菜单的关闭事件只清理自己的引用。@author WangYunL */
function trackMenu(visible, dropdown, button) {
    if (visible) openedMenu.value = { dropdown, button };
    else if (openedMenu.value?.dropdown === dropdown) openedMenu.value = null;
}

/** 将菜单的 Esc 留在阅读器中，焦点返回对应的工具按钮。@author WangYunL */
function dismissMenu(event) {
    if (!openedMenu.value) return;
    event.preventDefault();
    event.stopPropagation();
    const { dropdown, button } = openedMenu.value;
    dropdown?.handleClose();
    button?.focus({ preventScroll: true });
}

/** 收起查找时关闭匹配页侧栏，并返回查找按钮以便继续键盘操作。@author WangYunL */
async function setSearchVisible(visible) {
    searchVisible.value = visible;
    if (!visible) {
        if (sidebar.value === 'matches') sidebar.value = '';
        searchButton.value?.focus();
        return;
    }
    await nextTick();
    searchField.value?.focus();
    searchField.value?.select();
}

/** 普通预览中的查找快捷键同时负责展开和聚焦输入。@author WangYunL */
function previewShortcut(event) {
    if (presenting.value) {
        if (event.key === 'Escape') {
            event.stopPropagation();
            void exitPresentation();
        }
        if (event.target === container.value && !event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey) {
            const target = {
                ArrowLeft: page.value - 1, PageUp: page.value - 1, ArrowRight: page.value + 1, PageDown: page.value + 1,
                Home: 1, End: pageCount.value
            }[event.key];
            if (Number.isInteger(target)) {
                event.preventDefault();
                if (target >= 1 && target <= pageCount.value) goTo(target);
            }
        }
        return;
    }
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'f' && searchField.value) {
        event.preventDefault();
        void setSearchVisible(true);
    }
}

/** 第一次打开时加载目录，切到其他侧栏时保留展开状态。@author WangYunL */
function toggleOutline() {
    toggleSidebar('outline');
    if (showOutline.value) outlineRequested.value = true;
}

/** 只切换当前侧栏，跳页仍由已授权的阅读器处理。@author WangYunL */
function toggleSidebar(name) {
    sidebar.value = sidebar.value === name ? '' : name;
}

function locatePdfItem(item) {
    reader?.locateComment(item.page, item.rect);
}

watch(() => props.url, read, { immediate: true, flush: 'post' });
onMounted(() => {
    if (props.enablePresentation) document.addEventListener('fullscreenchange', syncPresentation);
});
onBeforeUnmount(() => {
    document.removeEventListener('fullscreenchange', syncPresentation);
    generation++;
    password.value = '';
    passwordRequest.value = null;
    reader?.destroy();
});
</script>

<style scoped>
/* 阅读工具按组排布，窄窗口按组换行，查找只在打开时占用高度。@author WangYunL */
.portable-pdf__tools, .portable-pdf__search, .portable-pdf__labels {
    display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; margin: 0 0 8px;
}
.portable-pdf__tools, .portable-pdf__search {
    padding: 6px 8px; border: 1px solid var(--office-line); border-radius: var(--office-control-radius);
    background: var(--office-table-head); font-size: 13px;
}
.portable-pdf__tool-group, .portable-pdf__history, .portable-pdf__pagination { display: flex; align-items: center; gap: 4px; }
.portable-pdf__tool-group { flex-wrap: wrap; min-width: 0; max-width: 100%; }
.portable-pdf__history { padding-inline-end: 6px; margin-inline-end: 2px; border-inline-end: 1px solid var(--office-line); }
.portable-pdf__menus { margin-inline-start: auto; }
.portable-pdf__page-label { max-width: min(18rem, 100%); overflow-wrap: anywhere; color: var(--office-muted); }
.portable-pdf button, .portable-pdf input, .portable-pdf select {
    padding: 5px 8px; border-radius: 6px; border: 1px solid var(--office-line);
    color: var(--office-ink); background: var(--office-surface); font: inherit;
}
.portable-pdf button:disabled { opacity: .5; }
.portable-pdf__tools :is(button, select, input), .portable-pdf__search :is(button, input[type="search"]) { min-height: 32px; }
.portable-pdf__tools button, .portable-pdf__search-close {
    display: inline-flex; justify-content: center; align-items: center; gap: 4px; min-width: 32px; white-space: nowrap;
}
.portable-pdf__tools svg, .portable-pdf__search-close svg { display: block; width: 1em; height: 1em; }
.portable-pdf__tools button:not(:disabled), .portable-pdf__tools select, .portable-pdf__search button:not(:disabled) { cursor: pointer; }
.portable-pdf__tools button:hover:not(:disabled), .portable-pdf__tools button[aria-expanded="true"],
.portable-pdf__tools .portable-pdf__tool-primary, .portable-pdf__tools :deep(.el-dropdown-menu__item[aria-expanded="true"]) {
    color: var(--office-accent); background: var(--office-accent-soft);
}
.portable-pdf__tools :is(button, select, input):focus-visible, .portable-pdf__search :is(button, input):focus-visible {
    outline: 2px solid var(--office-accent); outline-offset: 1px;
}
.portable-pdf__pagination { position: relative; color: var(--office-muted); }
.portable-pdf__pagination input { box-sizing: border-box; width: 3.6em; text-align: center; }
.portable-pdf__page-status { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
.portable-pdf__search input[type="search"] { flex: 0 1 15rem; width: min(15rem, 100%); min-width: 0; }
.portable-pdf__search-close { margin-inline-start: auto; }
.portable-pdf__search label, .portable-pdf__match-groups { display: flex; align-items: center; gap: 5px; }
.portable-pdf__match-groups { justify-content: space-between; padding: 5px; }
.portable-pdf__match-groups button { width: auto; }
.portable-pdf__outline button[aria-current="page"] { background: var(--el-color-primary-light-9); }
.portable-pdf__status, .portable-pdf__outline p { color: var(--office-muted); }
.portable-pdf__password { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 8px; }
.portable-pdf__password label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.portable-pdf__password input { max-width: 15rem; min-width: 0; }
.portable-pdf__password p { flex-basis: 100%; margin: 0; }
.portable-pdf__body { display: grid; grid-template-columns: minmax(0, 1fr); border: 1px solid var(--office-line); }
.portable-pdf__body.has-outline { grid-template-columns: minmax(9rem, 24%) minmax(0, 1fr); }
.portable-pdf__body.has-details { grid-template-columns: minmax(14rem, 30%) minmax(0, 1fr); }
.portable-pdf__stage { position: relative; min-height: 220px; height: min(56dvh, 780px); background: var(--office-table-head); }
.portable-pdf__viewer { position: absolute; inset: 0; overflow: auto; }
.portable-pdf__outline { max-height: min(56dvh, 780px); overflow: auto; border-inline-end: 1px solid var(--office-line); }
.portable-pdf__outline ul { margin: 0; padding: 5px; list-style: none; }
.portable-pdf__outline button { width: 100%; border-color: transparent; padding-inline-start: calc(6px + var(--outline-indent) * 10px); text-align: left; overflow-wrap: anywhere; }
.portable-pdf__outline button:hover { background: var(--office-table-head); }
.portable-pdf__outline .portable-pdf__matches-extract { color: var(--el-color-primary); border-block-end-color: var(--office-line); }
.portable-pdf__outline p { margin: 8px; }
/* 独占屏幕时只保留阅读画布和翻页按钮，退出后恢复原工具。@author WangYunL */
.portable-pdf.is-presenting { box-sizing: border-box; display: flex; flex-direction: column; background: var(--office-surface); color: var(--office-ink); }
.portable-pdf__present-tools { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 8px; padding: 8px 12px; }
.portable-pdf__present-title { flex: 1 1 12rem; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.portable-pdf.is-presenting .portable-pdf__body { flex: 1 1 0; min-height: 0; grid-template-columns: minmax(0, 1fr); border: 0; }
.portable-pdf.is-presenting .portable-pdf__body > :not(.portable-pdf__stage) { display: none; }
.portable-pdf.is-presenting .portable-pdf__stage { height: auto; min-height: 0; }
@media (max-width: 640px) {
    .portable-pdf__menus { margin-inline-start: 0; }
    .portable-pdf__body.has-outline, .portable-pdf__body.has-details { grid-template-columns: minmax(0, 1fr); }
    .portable-pdf__outline { max-height: 23dvh; border: 0; border-bottom: 1px solid var(--office-line); }
}
/* 小屏幕保留全屏图标及无障碍名称，给同组入口留出空间。@author WangYunL */
@media (max-width: 420px) {
    .portable-pdf__fullscreen-label { display: none; }
}
</style>
