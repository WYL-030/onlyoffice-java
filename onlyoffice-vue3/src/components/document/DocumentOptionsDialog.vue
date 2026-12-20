<template>
    <ElDialog v-model="visible" :title="selected?.name" class="document-dialog" width="min(660px, calc(100% - 28px))" append-to-body
        :show-close="!converting" :close-on-click-modal="!converting" :close-on-press-escape="!converting">
        <form v-if="selected" class="document-dialog__stack" @submit.prevent="openSelected">
            <div class="form-grid document-dialog__form">
                <label>打开模式<select v-model="options.mode"><option value="view">只读查看</option><option v-if="canEdit" value="edit">在线编辑</option></select></label>
                <label v-if="canEdit && options.mode === 'edit'">保存策略<select v-model="options.saveMode"><option value="overwrite">覆盖当前文档</option><option value="newVersion">保留原文件并生成新版本</option></select></label>
                <label>页面方式<select v-model="options.layout"><option value="full">独立页</option><option value="inline">内嵌</option><option value="popup">新窗口</option></select></label>
            </div>
            <p v-if="liveFile?.editLocked" class="form-help">文件编辑已锁定，可只读查看或下载各版本。</p>
            <section class="document-dialog__history" aria-labelledby="document-history-title">
                <h3 id="document-history-title">版本和保存记录</h3>
                <ElButton v-if="selected.fileManagementAllowed && canEdit" type="primary" link native-type="button"
                    :disabled="converting" @click="uploadVersion">上传本地新版本</ElButton>
                <ElButton v-if="canMarkCheckpoint" link native-type="button" :disabled="converting || loadingVersions"
                    @click="checkpointDialog.show(selected)">标记当前保存版本</ElButton>
                <DocumentRevisionCompare v-if="compareChoices.length > 1" :choices="compareChoices" :disabled="converting"
                    @compare="compareRevisions" />
                <p v-if="versionError" class="document-dialog__error" role="status">{{ versionError }}</p>
                <p v-else-if="loadingVersions" class="form-help" role="status">正在读取记录…</p>
                <p v-else-if="!versions.length" class="form-help">暂无保存记录。</p>
                <div v-if="versions.length" class="history-filters" role="group" aria-label="版本记录筛选">
                    <ElInput v-model="historyQuery" clearable aria-label="搜索版本记录" placeholder="搜索版本号、说明或人员"
                        @keydown.enter.prevent />
                    <select v-model="historyStatus" aria-label="版本记录状态">
                        <option value="">全部状态</option>
                        <option v-for="(label, code) in versionLabels" :key="code" :value="code">{{ label }}</option>
                    </select>
                    <span class="form-help" role="status">{{ matchingVersions.length }} / {{ versions.length }} 条</span>
                    <ElButton native-type="button" :disabled="!matchingVersions.length" @click="exportHistory">导出检索清单 CSV</ElButton>
                </div>
                <p v-if="versions.length && !matchingVersions.length" class="form-help" role="status">没有匹配的保存记录。</p>
                <ul v-if="visibleVersions.length" ref="historyList" class="revision-list">
                    <li v-for="version in visibleVersions" :key="version.key">
                        <strong>{{ version.checkpoint?.title || versionHeading(version) }}</strong>
                        <span>{{ checkpoint(version) ? '内容保存于' + formatDate(version.updateTime) : saveLabel(version) }}</span>
                        <span v-if="version.operatorName">{{ version.operatorName }}</span>
                        <span v-if="version.versionName" class="history-content">{{ version.versionName }}</span>
                        <span v-if="version.versionNote" class="form-help history-content">{{ version.versionNote }}</span>
                        <span v-if="version.checkpoint?.note" class="form-help history-content">{{ version.checkpoint.note }}</span>
                        <span v-if="version.errorMessage" class="form-help">{{ version.errorMessage }}</span>
                        <div v-if="version.content" class="history-actions">
                            <ElButton v-if="canMarkCheckpoint" native-type="button" link :disabled="converting"
                                @click="checkpointDialog.show(selected, version)">{{ version.checkpoint ? '修改版本标记' : '标记此版本' }}</ElButton>
                            <ElButton native-type="button" link type="primary" :disabled="converting" @click="previewVersion(version)">查看版本</ElButton>
                            <a class="document-dialog__link" :href="apiUrl(versionPath(version) + '/download')">下载此版本</a>
                            <ElButton v-if="selected.fileType === 'docx'" native-type="button" link type="primary" :disabled="converting" @click="compareArchivedVersion(version)">与当前文件比较</ElButton>
                            <ElButton v-if="previousVersions.has(version)" native-type="button" link type="primary"
                                :disabled="converting" :title="'左侧原稿 · ' + previousVersions.get(version).label"
                                @click="comparePrevious(version)">对比上一份异稿</ElButton>
                            <ElButton native-type="button" link type="primary" :disabled="converting" @click="recoverVersion(version)">恢复为新文件</ElButton>
                        </div>
                        <span v-else-if="version.verifiedHistory && version.status === 'SAVED'" class="form-help">仅有保存记录，历史内容当前不可用。</span>
                        <div v-else-if="!version.verifiedHistory && version.newFileId" class="history-actions">
                            <a class="document-dialog__link" :href="apiUrl('documents/' + encode(version.newFileId) + '/download')">下载文件</a>
                            <ElButton v-if="version.newFileId !== selected.id" native-type="button" type="primary" link @click="viewVersion(version)">查看版本</ElButton>
                            <ElButton v-if="canCompareVersion(version)" native-type="button" type="primary" link @click="compareVersion(version)">与当前文件比较</ElButton>
                        </div>
                    </li>
                </ul>
                <ElPagination v-if="matchingVersions.length > historyPageSize" v-model:current-page="historyPage"
                    :page-size="historyPageSize" :total="matchingVersions.length" layout="prev, pager, next" :pager-count="5" />
            </section>
            <p v-if="copyError" class="document-dialog__error" role="alert">{{ copyError }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="converting" @click="visible = false">关闭</ElButton>
                <ElButton v-if="copyType" native-type="button" :loading="converting" @click="createEditableCopy">另存 {{ copyType.toUpperCase() }} 并编辑</ElButton>
                <ElButton v-if="selected.fileType === 'docx'" native-type="button" @click="compareSelected">以此为原稿比较</ElButton>
                <RouterLink v-if="selected.editable" class="document-dialog__link" :to="{ name: shareRoute, query: { source: selected.id } }" @click="visible = false">限时分享</RouterLink>
                <a class="document-dialog__link" :href="pdfUrl" target="_blank" rel="noopener">打开 PDF 并打印</a>
                <ElButton type="primary" native-type="submit" :disabled="converting">打开文档</ElButton>
            </div>
        </form>
        <DocumentCheckpointDialog ref="checkpointDialog" @changed="refreshVersions" />
    </ElDialog>
</template>

<script>
import { computed, ref, watch } from 'vue';
import { ElButton, ElDialog, ElInput, ElPagination } from 'element-plus';
import { RouterLink } from 'vue-router';
import { apiUrl, encode, message, post, request } from '@/api/http.js';
import { copyRevision, promptRevisionCopyName } from '@/utils/revisionCopy.js';
import { editableCopyTargets } from '@/utils/documentFormats.js';
import { formatDate } from '@/utils/format.js';
import { comparisonExportName, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { archivedDocumentVersionChoices, versionChoice, versionHeading } from '@/utils/documentRevisionChoices.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import DocumentRevisionCompare from './DocumentRevisionCompare.vue';
import DocumentCheckpointDialog from './DocumentCheckpointDialog.vue';

/** 为已上传的文档选择打开策略，并查看该文档的保存记录与版本。@author WangYunL */
export default {
    components: { ElButton, ElDialog, ElInput, ElPagination, RouterLink, DocumentRevisionCompare, DocumentCheckpointDialog },
    props: { documents: Array, manageCheckpoints: Boolean },
    emits: ['select', 'compare', 'created', 'launch', 'upload-version'],
    setup(props, { emit, expose }) {
        const selected = ref(null);
        const visible = ref(false);
        const options = ref({ mode: 'view', layout: 'full', saveMode: 'overwrite' });
        const versions = ref([]);
        const historyStatus = ref('');
        const historyQuery = ref('');
        const historyPage = ref(1);
        const historyPageSize = 10;
        const historyList = ref(null);
        const versionLabels = { SAVED: '已保存', FAILED: '失败', NO_CHANGES: '无修改', EXPIRED: '会话过期' };
        const loadingVersions = ref(false);
        const versionError = ref('');
        const copyError = ref('');
        const converting = ref(false);
        const checkpointDialog = ref(null);
        /** 列表更新文件锁后，同步限制已打开的文档选项。@author WangYunL */
        const liveFile = computed(() => props.documents?.find(file => file.id === selected.value?.id) || selected.value);
        const canEdit = computed(() => liveFile.value?.editable && !liveFile.value.editLocked);
        const canMarkCheckpoint = computed(() => props.manageCheckpoints && liveFile.value?.fileManagementAllowed && canEdit.value);
        watch(canEdit, allowed => {
            if (!allowed) options.value.mode = 'view';
        });
        const copyType = computed(() => editableCopyTargets[selected.value?.fileType]);
        const pdfUrl = computed(() => apiUrl(`onlyoffice/conversion/${encode(selected.value.id)}/pdf`));
        const currentChoice = computed(() => ({ key: 'current', fileId: selected.value?.id, label: '当前文件' }));
        /** 筛选只作用于历史列表和清单，连续异稿仍从完整历史计算。@author WangYunL */
        const matchingVersions = computed(() => {
            const words = historyQuery.value.normalize('NFKC').toLocaleLowerCase().trim().split(/\s+/u).filter(Boolean);
            return versions.value.filter(version => {
                const state = String(version.status).toUpperCase();
                if (historyStatus.value && state !== historyStatus.value) return false;
                if (!words.length) return true;
                const content = [versionHeading(version), version.revisionNo, versionLabel(state), saveLabel(version),
                    version.operatorName, version.versionName, version.versionNote, version.errorMessage, version.content?.digest,
                    version.checkpoint?.title, version.checkpoint?.note, version.checkpoint?.operator]
                    .join(' ').normalize('NFKC').toLocaleLowerCase();
                return words.every(word => content.includes(word));
            });
        });
        const visibleVersions = computed(() => matchingVersions.value.slice(
            (historyPage.value - 1) * historyPageSize, historyPage.value * historyPageSize));
        watch([historyQuery, historyStatus], () => { historyPage.value = 1; });
        watch(historyPage, () => { if (historyList.value) historyList.value.scrollTop = 0; }, { flush: 'post' });
        const compareChoices = computed(() => {
            if (selected.value?.fileType !== 'docx') return [];
            return [currentChoice.value, ...archivedDocumentVersionChoices(versions.value)];
        });
        /** 逆序遍历可用历史，跨过只有记录的条目与连续相同摘要，左右仍使用当时的快照。@author WangYunL */
        const previousVersions = computed(() => {
            const previousByVersion = new Map();
            if (selected.value?.fileType !== 'docx') return previousByVersion;
            let nearest;
            let different;
            for (let index = versions.value.length - 1; index >= 0; index--) {
                const version = versions.value[index];
                if (!version.content) continue;
                const choice = versionChoice(version);
                if (nearest?.digest !== choice.digest) different = nearest;
                if (different) previousByVersion.set(version, different);
                nearest = choice;
            }
            return previousByVersion;
        });
        let lookupSequence = 0;

        function selectFile(file) {
            selected.value = file;
            options.value = { mode: 'view', layout: 'full', saveMode: 'overwrite' };
            versions.value = [];
            historyQuery.value = '';
            historyStatus.value = '';
            historyPage.value = 1;
            copyError.value = '';
            visible.value = true;
            return refreshVersions();
        }

        /** 只重新读取版本列表，保留打开方式及已有筛选条件。@author WangYunL */
        async function refreshVersions() {
            const file = selected.value;
            if (!file) return;
            const sequence = ++lookupSequence;
            versionError.value = '';
            loadingVersions.value = true;
            try {
                const result = await request(`documents/${encode(file.id)}/versions`);
                if (sequence === lookupSequence) versions.value = result;
            } catch (error) {
                if (sequence === lookupSequence) versionError.value = message(error, '暂时无法读取保存记录。');
            } finally {
                if (sequence === lookupSequence) loadingVersions.value = false;
            }
        }

        function openSelected() {
            if (converting.value) return;
            visible.value = false;
            const { layout, saveMode } = options.value;
            const mode = canEdit.value ? options.value.mode : 'view';
            emit('select', selected.value, mode, layout, mode === 'edit' ? saveMode : 'overwrite');
        }

        /** 转换完成后复用新建文件的列表更新与编辑入口。@author WangYunL */
        async function createEditableCopy() {
            if (converting.value || !copyType.value) return;
            converting.value = true;
            copyError.value = '';
            try {
                const file = await post(`onlyoffice/conversion/${encode(selected.value.id)}/editable-copy`, {});
                visible.value = false;
                emit('created', file, true);
            } catch (failure) {
                copyError.value = message(failure, '暂时无法生成可编辑副本。');
            } finally { converting.value = false; }
        }

        /** 将当前文件带入比较窗口，省去按文件名再次查找原稿。@author WangYunL */
        function compareSelected() {
            visible.value = false;
            emit('compare', selected.value.id);
        }

        function viewVersion(version) {
            visible.value = false;
            const file = props.documents.find((item) => item.id === version.newFileId);
            emit('select', file || { id: version.newFileId, name: selected.value.name }, 'view');
        }

        /** 原稿为可访问的独立历史文件，新版为当前选择的文件。@author WangYunL */
        function canCompareVersion(version) {
            if (String(version.status).toUpperCase() !== 'SAVED' || selected.value?.fileType !== 'docx'
                || !version.newFileId || version.newFileId === selected.value.id) return false;
            return props.documents.some(file => file.id === version.newFileId && file.fileType === 'docx');
        }

        function compareVersion(version) {
            if (!canCompareVersion(version)) return;
            const currentId = selected.value.id;
            visible.value = false;
            emit('compare', version.newFileId, currentId);
        }

        /** 历史动作携带服务端核对过的文件标识和内容摘要。@author WangYunL */
        function versionPath(version) {
            return `documents/${encode(version.content.fileId)}/versions/${encode(version.content.digest)}`;
        }

        function previewVersion(version) {
            visible.value = false;
            emit('launch', {
                title: `${selected.value.name} · ${versionHeading(version)}`, mode: 'view', layout: 'full',
                source: { fileId: version.content.fileId, revisionId: version.content.digest }
            });
        }

        function compareArchivedVersion(version) {
            compareRevisions(versionChoice(version), currentChoice.value);
        }

        function comparePrevious(version) {
            const previous = previousVersions.value.get(version);
            if (previous && !converting.value) compareRevisions(previous, versionChoice(version));
        }

        /** 两侧按所选版本打开，退出时在同一记录中继续选择。@author WangYunL */
        function compareRevisions(original, revised) {
            const current = selected.value;
            visible.value = false;
            emit('launch', {
                title: '文档版本比较', mode: 'view', layout: 'full', source: { fileId: current.id },
                returnToHistory: () => {
                    if (selected.value === current) visible.value = true;
                },
                comparison: {
                    originalFileId: original.fileId, originalRevisionId: original.digest,
                    originalName: `${original.label} · ${current.name}`,
                    revisedFileId: revised.fileId, revisedRevisionId: revised.digest,
                    revisedName: `${revised.label} · ${current.name}`,
                    fromHistory: true, outputName: current.name
                }
            });
        }

        async function recoverVersion(version) {
            const current = selected.value;
            const name = await promptRevisionCopyName(current.name);
            if (!name || !visible.value || selected.value !== current) return;
            converting.value = true;
            copyError.value = '';
            try {
                const file = await copyRevision(version.content, name);
                visible.value = false;
                emit('created', file, false);
            } catch (failure) {
                copyError.value = message(failure, '无法恢复历史文件，请重试。');
            } finally {
                converting.value = false;
            }
        }

        function saveLabel(version) {
            const labels = { newVersion: '新版本', uploadedVersion: '本地上传' };
            return `${labels[version.saveMode] || '覆盖'} · ${versionLabel(version.status)} · ${formatDate(version.updateTime)}`;
        }

        function checkpoint(version) {
            return ['checkpoint', 'uploadBaseline'].includes(version.saveMode);
        }

        /** 在版本记录里直接开始上传，保留当前原稿选择。@author WangYunL */
        function uploadVersion() {
            visible.value = false;
            emit('upload-version', selected.value);
        }

        function versionLabel(value) {
            return versionLabels[String(value).toUpperCase()] || value;
        }

        /** CSV 导出当前检索到的全部记录，附原始时间和归档摘要供核对。@author WangYunL */
        function exportHistory() {
            if (!selected.value || !matchingVersions.value.length) return;
            const rows = matchingVersions.value.map(version => [version.revisionNo, versionHeading(version), versionLabel(version.status),
                version.saveMode, version.updateTime, version.operatorName, version.versionName, version.versionNote,
                version.errorMessage, version.content?.digest, version.checkpoint?.title, version.checkpoint?.note,
                version.checkpoint?.operator, version.checkpoint?.updatedAt]);
            const columns = ['版本号', '版本类型', '状态', '保存方式', '保存时间', '操作人', '版本名称', '版本说明', '错误说明', '归档摘要',
                '标记名称', '标记说明', '标记人', '标记更新时间'];
            const csv = new Blob([encodeComparisonCsv([columns, ...rows])], { type: 'text/csv;charset=utf-8' });
            saveDownload(csv, comparisonExportName(selected.value.name, '-版本记录.csv'));
        }

        expose({ show: selectFile });
        return {
            selected, visible, options, liveFile, canEdit, openSelected, compareSelected, pdfUrl, apiUrl, encode, formatDate,
            versions, loadingVersions, versionError, versionHeading, saveLabel, viewVersion, canCompareVersion, compareVersion,
            historyQuery, historyStatus, historyPage, historyPageSize, historyList, versionLabels, matchingVersions, visibleVersions, exportHistory,
            versionPath, previewVersion, compareArchivedVersion, recoverVersion, compareChoices, compareRevisions, previousVersions, comparePrevious,
            canMarkCheckpoint, checkpointDialog, refreshVersions,
            copyError, copyType, converting, createEditableCopy, checkpoint, uploadVersion, shareRoute: workspaceRouteNames.shares
        };
    }
};
</script>

<style scoped>
/* 历史操作独占一行，窄屏换行时仍可分别点选。@author WangYunL */
.history-actions { display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px 14px; width: 100%; }
.history-actions :deep(.el-button) { margin: 0; }
.history-content { white-space: pre-wrap; overflow-wrap: anywhere; }
.history-filters { display: flex; gap: 6px 10px; flex-wrap: wrap; align-items: center; }
.history-filters :deep(.el-input) { flex: 1 1 180px; min-width: 0; }
.history-filters select { padding: 6px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
</style>
