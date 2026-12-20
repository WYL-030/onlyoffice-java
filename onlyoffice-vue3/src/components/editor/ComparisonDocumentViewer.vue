<template>
    <div class="editor-frame compare-viewer" :aria-label="label">
        <div ref="host" class="editor-host"></div>
        <div v-if="loading || error" class="editor-notice" :data-tone="error ? 'error' : ''" role="status">
            <div>
                <p>{{ error || '正在打开文档…' }}</p>
                <button v-if="error" type="button" class="el-button" @click="retry">重试</button>
            </div>
        </div>
    </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref, useId, watch } from 'vue';
import { message } from '@/api/http.js';
import { loadDocsApi } from '@/utils/docsApiLoader.js';
import { createCompareNavigation } from '@/utils/compareNavigationBridge.js';
import { createWorkbookCellNavigation } from '@/utils/workbookCellNavigation.js';

/** 只读原件和原生修订共用同一加载流程，每个查看器独立挂载与销毁。@author WangYunL */
const props = defineProps({
    server: { type: String, required: true },
    config: { type: Object, required: true },
    label: { type: String, required: true },
    requestedDocument: Object,
    refreshOnRetry: Boolean,
    anchors: Array,
    workbookTarget: Object,
    linked: Boolean,
    syncMode: { type: String, default: 'page' }
});
const emit = defineEmits(['close', 'refresh', 'navigation-ready', 'navigation-error', 'anchor-change', 'scroll-ready', 'viewport-change',
    'zoom-ready', 'zoom-change', 'find-ready', 'find-reset', 'content-layout', 'cell-status', 'page-limit', 'page-state']);
const host = ref(null);
const loading = ref(true);
const error = ref('');
const placeholderId = 'compare-doc-' + useId();
let editor;
let navigation;
let workbookNavigation;
let sequence = 0;

function destroy() {
    workbookNavigation?.dispose();
    workbookNavigation = undefined;
    if (navigation) {
        navigation.dispose();
        navigation = undefined;
        emit('navigation-ready', false);
        emit('scroll-ready', false);
        emit('content-layout', []);
        emit('zoom-ready', false);
        emit('find-ready', false);
        emit('page-limit', 0);
        emit('page-state', null);
    }
    try { editor?.destroyEditor(); } catch { /* 已关闭的只读视图仍可卸载。@author WangYunL */ }
    editor = undefined;
}

/** 对原位标记副本重新取得签名配置，其他只读视图继续重开当前文档。@author WangYunL */
function retry() {
    if (props.refreshOnRetry) emit('refresh');
    else void open();
}

/** 只向修订查看器发送请求，原文两栏分别打开各自的原始快照。@author WangYunL */
async function open() {
    const current = ++sequence;
    destroy();
    error.value = '';
    loading.value = true;
    try {
        const api = await loadDocsApi(props.server);
        if (current !== sequence) return;
        if (props.anchors) {
            navigation = createCompareNavigation(() => host.value?.querySelector('iframe'), props.server, {
                ready: value => emit('navigation-ready', value),
                error: detail => emit('navigation-error', detail),
                position: (name, page, pageCount) => emit('anchor-change', name, page, pageCount),
                pageLimit: count => emit('page-limit', count),
                pageState: pages => emit('page-state', pages),
                scrollReady: value => emit('scroll-ready', value),
                viewport: progress => emit('viewport-change', progress),
                contentLayout: points => emit('content-layout', points),
                zoomReady: value => emit('zoom-ready', value),
                zoomChange: value => emit('zoom-change', value),
                findReady: value => emit('find-ready', value),
                findReset: () => emit('find-reset')
            });
            navigation.setAnchors(props.anchors);
            navigation.setLinked(props.linked, props.syncMode);
        } else if (props.workbookTarget) {
            // 只读表格使用专属定位通道，原有 Word 导航继续使用书签。@author WangYunL
            emit('cell-status', 'opening');
            workbookNavigation = createWorkbookCellNavigation(() => host.value?.querySelector('iframe'), props.server,
                status => emit('cell-status', status));
            workbookNavigation.select(props.workbookTarget);
        }
        const placeholder = document.createElement('div');
        placeholder.id = placeholderId;
        host.value.replaceChildren(placeholder);
        let opened = false;
        editor = new api.DocEditor(placeholder.id, {
            ...props.config,
            events: {
                onDocumentReady() {
                    if (opened || current !== sequence) return;
                    opened = true;
                    if (props.requestedDocument) {
                        try {
                            editor.setRequestedDocument(props.requestedDocument);
                        } catch (failure) {
                            error.value = message(failure, '无法打开修订视图，请下载修订稿查看。');
                        }
                    }
                    loading.value = false;
                },
                onError(event) {
                    if (current !== sequence) return;
                    loading.value = false;
                    error.value = event?.data?.errorDescription || '无法打开文档，请稍后重试。';
                },
                onRequestClose() { if (current === sequence) emit('close'); }
            }
        });
    } catch (failure) {
        if (current !== sequence) return;
        loading.value = false;
        error.value = message(failure, '无法连接文档服务，请稍后重试。');
    }
}

watch(() => props.anchors, value => navigation?.setAnchors(value));
watch(() => props.workbookTarget, value => workbookNavigation?.select(value));
watch(() => [props.linked, props.syncMode], ([value, mode]) => navigation?.setLinked(value, mode));

/** 所有外部定位均由当前查看器的专属通道确认。@author WangYunL */
function navigateToBookmark(name, automatic = false) {
    return navigation?.goTo(name, automatic) || Promise.resolve(false);
}

/** 跨页滚动使用页码联动，两个版本总页数不同则按文档进度换算。@author WangYunL */
function navigateToPage(page, sourceCount, automatic = false) {
    return navigation?.goToPage(page, sourceCount, automatic) || Promise.resolve(false);
}

/** 原位标记中的明确页码由对应画布执行。@author WangYunL */
function jumpToPage(page) {
    return navigation?.jumpToPage(page) || Promise.resolve(false);
}

function readVisiblePages() {
    return navigation?.readVisiblePages() || Promise.resolve(null);
}

/** 重新启用联动时回报最近阅读一侧的实际可见内容。@author WangYunL */
function reportCurrentPosition() { navigation?.current(); }

/** 连续滚动同步只影响查看位置，差异定位仍由原书签接口处理。@author WangYunL */
function syncScroll(progress) { navigation?.scrollTo(progress); }
function alignScroll(progress) { return navigation?.alignScroll(progress) || Promise.resolve(false); }

/** 两栏缩放通过导航插件作用于该查看器的原生 Word 画布。@author WangYunL */
function setZoom(value) { return navigation?.setZoom(value) || Promise.resolve(false); }

/** 原生查找返回这一侧的命中数量和当前序号。@author WangYunL */
function findText(query, matchCase, forward) { return navigation?.findText(query, matchCase, forward) || Promise.resolve(null); }
function clearFind() { navigation?.clearFind(); }

defineExpose({ navigateToBookmark, navigateToPage, jumpToPage, readVisiblePages, reportCurrentPosition, syncScroll, alignScroll,
    setZoom, findText, clearFind, retryNavigation: open });
onMounted(open);
onBeforeUnmount(() => { sequence++; destroy(); });
</script>

<style scoped>
.compare-viewer { min-width: 0; height: 100%; }
.editor-notice .el-button { margin-top: 10px; }
</style>
