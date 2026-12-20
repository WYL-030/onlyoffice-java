import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { encode, message, post, request } from '@/api/http.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { differenceLinkQuery, isLinkedWordComparison, parseDifferenceLink, parseWordVersionLink } from '@/utils/comparisonDifferenceLink.js';
import { parseWordComparisonPageLink } from '@/utils/wordComparisonPageLink.js';
import { pdfComparisonLinkQuery, readPdfComparisonLink, resolvePdfComparisonLink } from '@/utils/pdfComparisonLink.js';
import { workbookComparisonLinkQuery, parseWorkbookComparisonLink } from '@/utils/workbookComparisonLink.js';
import { useSaveMonitoring } from './saveMonitoring.js';
import { useWorkspaceData } from './workspaceData.js';
import { createWorkspaceHost, newLaunchId } from './workspaceHost.js';

/** 统一各路由的文档状态与编辑生命周期，切换页面时保留保存恢复任务。@author WangYunL */
export function useWorkspaceController() {
    const router = useRouter();
    const active = ref(null);
    const popupOpen = ref(false);
    const notice = ref({ text: '', tone: '' });
    const reportRevision = ref(0);
    const activityRevision = ref(0);
    const reportAction = ref(null);
    const data = useWorkspaceData();
    const immersive = computed(() => Boolean(active.value && active.value.layout !== 'inline'));
    let previewSequence = 0;

    const host = createWorkspaceHost({ openDocument, onChildSaved });
    const saves = useSaveMonitoring({ onNotice: showNotice, onSaved, onReportChanged, onReportAction });

    function showNotice(text, tone = '') {
        notice.value = { text, tone };
    }

    function withNeighbors(entry) {
        if (!entry.queue) return entry;
        const index = entry.queue.findIndex((row) => row.reportId === entry.reportId);
        return { ...entry, previous: entry.queue[index - 1], next: entry.queue[index + 1] };
    }

    function openDocument(launch) {
        if (active.value) {
            showNotice('请先关闭正在打开的编辑器。');
            return null;
        }
        if (launch.source.fileId && saves.pendingDocuments.value.includes(launch.source.fileId)) {
            showNotice('该文件正在确认保存，请稍后重新打开。');
            return null;
        }
        const entry = { ...launch, saveMode: launch.saveMode || 'overwrite', sessionId: newLaunchId() };
        if (entry.layout === 'popup' && host.showPopup(entry)) return entry.sessionId;
        entry.layout = entry.layout === 'inline' ? 'inline' : 'full';
        active.value = withNeighbors(entry);
        if (entry.layout === 'inline') void nextTick(() => document.getElementById('editor-page')?.scrollIntoView());
        return entry.sessionId;
    }

    /** 只读比较在用户确认新选择前留在原会话，避免把普通编辑器的关闭规则用于选稿。@author WangYunL */
    function changeComparisonFiles(selection) {
        const current = active.value;
        if (!current?.comparison || !current.comparisonPicker || router.currentRoute.value.name !== workspaceRouteNames.documents) return;
        current.comparisonPicker(selection, launch => {
            const pair = launch.comparison;
            if (active.value !== current || !pair ||
                [pair.originalFileId, pair.revisedFileId].some(id => saves.pendingDocuments.value.includes(id))) return false;
            // 同一个文件切换归档摘要也要建立新比较，只有两侧文件与版本都相同才复用当前会话。@author WangYunL
            if (pair.originalFileId === selection.originalFileId && pair.revisedFileId === selection.revisedFileId
                && (pair.originalRevisionId || '') === (selection.originalRevisionId || '')
                && (pair.revisedRevisionId || '') === (selection.revisedRevisionId || '')) return true;
            active.value = { ...launch, comparisonPicker: current.comparisonPicker, saveMode: 'overwrite', sessionId: newLaunchId() };
            return true;
        });
    }

    async function navigatePreview(target) {
        const current = active.value;
        const latest = ++previewSequence;
        try {
            const row = await request(`reports/${encode(target.reportId)}`);
            if (active.value !== current || latest !== previewSequence) return;
            const canSubmit = row.writerUsername === data.session.value?.username && ['draft', 'writing', 'uploaded'].includes(row.status)
                && (row.reportType !== 'ngs' || !!row.detectorName);
            active.value = withNeighbors({
                ...current, sessionId: newLaunchId(), title: row.title, reportId: row.id,
                source: { fileId: row.documentId }, canSubmit
            });
        } catch (error) {
            if (active.value === current && latest === previewSequence) window.alert(message(error, '无法打开相邻报告。'));
        }
    }

    function reopen(fileId) {
        const current = active.value;
        if (!current) return;
        active.value = null;
        const file = data.documents.value.find((item) => item.id === fileId);
        openDocument({ ...current, source: { fileId }, title: file?.name || current.title, layout: current.layout });
    }

    /** 将时间线中有明确方向的两个快照送入已有的历史版本比较。@author WangYunL */
    function compareEditorHistory({ original, revised, fileType }) {
        const viewer = active.value;
        const currentId = viewer?.source?.fileId;
        if (!currentId || viewer.mode !== 'view' || viewer.comparison || viewer.workbookComparison) return;
        const pane = { docx: 'comparison', xlsx: 'workbookComparison', pptx: 'pdfComparison' }[fileType];
        if (!pane) return;
        const name = ({ version, name: filename }) => `${version ? `历史版本 ${version}` : '当前打开的版本'} · ${filename || viewer.title}`;
        const slideSource = version => ({ id: version.fileId, revisionId: version.digest, name: name(version), fileType });
        const pair = fileType === 'pptx'
            ? { original: slideSource(original), revised: slideSource(revised), presentation: true, fromHistory: true }
            : {
                originalFileId: original.fileId, originalRevisionId: original.digest, originalName: name(original),
                revisedFileId: revised.fileId, revisedRevisionId: revised.digest, revisedName: name(revised), fromHistory: true,
                outputName: viewer.title
            };
        active.value = {
            ...viewer, layout: 'full', sessionId: newLaunchId(),
            [pane]: pair,
            returnToHistory: () => {
                active.value = { ...viewer, sessionId: newLaunchId(), openVersionHistory: true };
            }
        };
    }

    /** 以普通编辑配置打开新文件，副本独立享有工作台的保存流程。@author WangYunL */
    function editHistoryCopy(file) {
        const viewer = active.value;
        if (!file?.id || !viewer || viewer.mode !== 'view' || viewer.comparison) return;
        active.value = null;
        openDocument({ title: file.name, source: { fileId: file.id }, mode: 'edit', layout: viewer.layout });
    }

    function onReportChanged() {
        reportRevision.value++;
    }

    function onReportAction(launch, action) {
        if (action && launch.reportId) reportAction.value = { reportId: launch.reportId, type: action };
    }

    function onSaved(detail) {
        host.emitSaved(detail);
        void data.loadDocuments();
    }

    function onChildSaved() {
        showNotice('新窗口的文档已保存。', 'success');
        void data.loadDocuments();
        onReportChanged();
    }

    function onSettled(status) {
        if (active.value) void saves.settle(active.value, status);
    }

    /** 个人记录失败时仅提示辅助功能，不阻塞浏览和保存。@author WangYunL */
    async function recordDocumentOpened(id) {
        try {
            await post(`documents/${encode(id)}/opened`, {});
            activityRevision.value++;
        } catch (failure) {
            showNotice(message(failure, '未能记录此次打开。'));
        }
    }

    async function onClosed(close) {
        const launch = active.value;
        if (!launch) return;
        active.value = null;
        if (close.status) {
            const ready = await saves.settle(launch, close.status);
            if (ready) onReportAction(launch, close.action);
        } else if (close.follow && close.key) {
            await saves.follow(launch, close);
        } else {
            onReportAction(launch, close.action);
        }
        if (host.closePopup()) {
            popupOpen.value = false;
            void router.replace({ name: workspaceRouteNames.documents });
        }
        const routeName = router.currentRoute.value.name;
        if (routeName === workspaceRouteNames.documents && isLinkedWordComparison(launch.comparison)) {
            const { [differenceLinkQuery]: removed, ...query } = router.currentRoute.value.query;
            if (removed !== undefined) void router.replace({ name: workspaceRouteNames.documents, query });
        }
        if (routeName === workspaceRouteNames.documents && launch.pageComparisonLink === router.currentRoute.value.query[pdfComparisonLinkQuery]
            && launch.pageComparisonLink) {
            const { [pdfComparisonLinkQuery]: removed, ...query } = router.currentRoute.value.query;
            if (removed !== undefined) void router.replace({ name: workspaceRouteNames.documents, query });
        }
        if (routeName === workspaceRouteNames.documents && launch.workbookComparisonLink
            && launch.workbookComparisonLink === router.currentRoute.value.query[workbookComparisonLinkQuery]) {
            const { [workbookComparisonLinkQuery]: removed, ...query } = router.currentRoute.value.query;
            if (removed !== undefined) void router.replace({ name: workspaceRouteNames.documents, query });
        }
        // 版本比较返回原弹窗，列表滚动和左右方向继续由组件持有。@author WangYunL
        if (routeName === workspaceRouteNames.documents && launch.returnToHistory) {
            launch.returnToHistory();
            return;
        }
        const titleId = routeName === workspaceRouteNames.templates ? 'document-templates-title'
            : routeName === workspaceRouteNames.reports ? 'report-list-title' : 'documents-title';
        void nextTick(() => document.getElementById(titleId)?.focus());
    }

    function pageBindings(routeName) {
        if (routeName === workspaceRouteNames.printing) return { onNotice: showNotice };
        if (routeName === workspaceRouteNames.conversions) {
            return { pending: saves.pendingDocuments.value, onReload: data.loadDocuments };
        }
        // PDF 结果使用文档库同一预览入口，发布后刷新可用文件。@author WangYunL
        if (routeName === workspaceRouteNames.pdfPages) {
            return { pending: saves.pendingDocuments.value, onOpen: openDocument, onReload: data.loadDocuments };
        }
        if (routeName === workspaceRouteNames.shares) return { pending: saves.pendingDocuments.value };
        // 模板生成的文件使用同一编辑入口，回到文件库时可查看新记录。@author WangYunL
        if (routeName === workspaceRouteNames.templates) {
            return { pending: saves.pendingDocuments.value, onOpen: openDocument, onNotice: showNotice, onReload: data.loadDocuments };
        }
        if (routeName !== workspaceRouteNames.documents && routeName !== workspaceRouteNames.reports) return {};
        const shared = {
            documents: data.documents.value, session: data.session.value, pending: saves.pendingDocuments.value,
            onOpen: openDocument, onNotice: showNotice
        };
        if (routeName === workspaceRouteNames.documents) {
            // 文件定位等待最新文档列表，普通刷新继续同时更新服务状态。@author WangYunL
            return { ...shared, loading: data.loading.value, error: data.loadError.value, activityRevision: activityRevision.value,
                onReload: data.reloadWorkspace, reloadDocuments: data.loadDocuments };
        }
        return {
            ...shared, revision: reportRevision.value, action: reportAction.value,
            onReload: data.loadDocuments, onActionRead: () => { reportAction.value = null; }
        };
    }

    function refreshOnFocus() {
        if (!active.value) void data.loadDocuments();
    }

    /** 原生刷新重载业务请求，独立窗口不切换路由或重建 OnlyOffice。@author WangYunL */
    function refreshWorkspacePage() {
        if (router.currentRoute.value.name !== workspaceRouteNames.popup) data.reloadWorkspace();
    }

    const stopNavigationGuard = router.beforeEach((to, from) => {
        if (popupOpen.value && to.name !== workspaceRouteNames.popup) {
            showNotice('请关闭独立编辑窗口后再切换页面。');
            return false;
        }
        if (to.name === workspaceRouteNames.popup && from.name !== workspaceRouteNames.popup) {
            return { name: workspaceRouteNames.documents, replace: true };
        }
        if (active.value?.layout === 'inline' && to.name !== from.name) {
            showNotice('请关闭内嵌编辑区后切换页面。');
            return false;
        }
        return true;
    });

    /** 直达路由只打开只读比较，常规编辑会话继续由原工作台管理。@author WangYunL */
    watch(() => {
        const route = router.currentRoute.value;
        return route.name === workspaceRouteNames.documents ? route.query[differenceLinkQuery] : undefined;
    }, value => {
        if (isLinkedWordComparison(active.value?.comparison)) active.value = null;
        if (value === undefined) return;
        const linked = parseDifferenceLink(value) || parseWordComparisonPageLink(value) || parseWordVersionLink(value);
        if (!linked) {
            showNotice('Word 比较链接格式无效，请重新获取。');
            return;
        }
        openDocument({ title: '文档比较', source: { fileId: linked.originalFileId }, comparison: linked, mode: 'view', layout: 'full' });
    }, { immediate: true, flush: 'post' });

    let attemptedPageLink;
    /** 等待授权清单后再打开两个来源，文件不可读时不请求预览。@author WangYunL */
    watch([() => {
        const route = router.currentRoute.value;
        return route.name === workspaceRouteNames.documents && route.query[differenceLinkQuery] === undefined
            ? route.query[pdfComparisonLinkQuery] : undefined;
    }, data.documents, data.loading, data.loadError, data.session], ([value, files, loading, error, session]) => {
        const current = active.value?.pageComparisonLink;
        if (current && current !== value) active.value = null;
        if (value === undefined) {
            attemptedPageLink = undefined;
            return;
        }
        if (value === attemptedPageLink) return;
        const target = readPdfComparisonLink(value);
        if (!target) {
            attemptedPageLink = value;
            showNotice('页对链接格式无效，请重新获取。', 'warning');
            return;
        }
        if (loading || error || !session) return;
        attemptedPageLink = value;
        const [original, revised] = target.ids.map(id => files.find(file => file.id === id));
        const comparison = resolvePdfComparisonLink(target, original, revised);
        if (!comparison) {
            showNotice('链接指向的文件不可读取或比较范围已失效。', 'warning');
            return;
        }
        if (target.ids.some(id => saves.pendingDocuments.value.includes(id))) {
            showNotice('比较文件正在确认保存，请稍后重新打开链接。', 'warning');
            return;
        }
        openDocument({ title: '页对比较', source: { fileId: original.id }, pdfComparison: comparison,
            pageComparisonLink: value, mode: 'view', layout: 'full' });
    }, { immediate: true, flush: 'post' });

    let attemptedWorkbookLink;
    /** Excel 差异链接使用当前授权的两个文件，仍由原比较接口生成只读结果。@author WangYunL */
    watch([() => {
        const route = router.currentRoute.value;
        return route.name === workspaceRouteNames.documents && route.query[differenceLinkQuery] === undefined
            && route.query[pdfComparisonLinkQuery] === undefined ? route.query[workbookComparisonLinkQuery] : undefined;
    }, data.documents, data.loading, data.loadError, data.session], ([value, files, loading, error, session]) => {
        const current = active.value?.workbookComparisonLink;
        if (current && current !== value) active.value = null;
        if (value === undefined) {
            attemptedWorkbookLink = undefined;
            return;
        }
        if (value === attemptedWorkbookLink) return;
        const target = parseWorkbookComparisonLink(value);
        if (!target) {
            attemptedWorkbookLink = value;
            showNotice('Excel 差异链接格式无效，请重新获取。', 'warning');
            return;
        }
        if (loading || error || !session) return;
        attemptedWorkbookLink = value;
        const [original, revised] = target.ids.map(id => files.find(file => file.id === id && file.fileType === 'xlsx'));
        if (!original || !revised) {
            showNotice('链接指向的工作簿不可读取。', 'warning');
            return;
        }
        if (target.ids.some(id => saves.pendingDocuments.value.includes(id))) {
            showNotice('比较文件正在确认保存，请稍后重新打开链接。', 'warning');
            return;
        }
        // 在同一个标签页切换 Excel 差异链接时，只替换已有的只读工作簿对照。@author WangYunL
        if (active.value?.workbookComparison) active.value = null;
        openDocument({
            title: 'Excel 工作簿对照', source: { fileId: original.id },
            workbookComparison: {
                originalFileId: original.id, revisedFileId: revised.id,
                originalRevisionId: target.revisions[0], revisedRevisionId: target.revisions[1],
                linkedDifference: target
            },
            workbookComparisonLink: value, mode: 'view', layout: 'full'
        });
    }, { immediate: true, flush: 'post' });

    onMounted(() => {
        const inPopupRoute = router.currentRoute.value.name === workspaceRouteNames.popup;
        const popupLaunch = host.restorePopup(inPopupRoute);
        popupOpen.value = Boolean(popupLaunch);
        if (inPopupRoute) active.value = popupLaunch ? withNeighbors(popupLaunch) : null;
        if (inPopupRoute && !active.value) void router.replace({ name: workspaceRouteNames.documents });
        saves.restore();
        window.addEventListener('focus', refreshOnFocus);
        host.mount();
        data.reloadWorkspace();
        void data.loadSession();
    });

    onUnmounted(() => {
        window.removeEventListener('focus', refreshOnFocus);
        stopNavigationGuard();
        host.unmount();
        saves.stop();
    });

    return {
        active, immersive, notice, session: data.session, health: data.health, healthLabel: data.healthLabel,
        pageBindings, refreshWorkspacePage, onClosed, onSettled, reopen, navigatePreview, recordDocumentOpened, changeComparisonFiles,
        compareEditorHistory, editHistoryCopy, refreshDocuments: data.loadDocuments
    };
}
