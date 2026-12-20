<template>
<section class="workspace-content report-page" aria-labelledby="report-page-title">
    <WorkspacePageHeader heading-id="report-page-title" title="报告管理" icon="review" description="书写、签名与复核报告。">
        <el-button v-if="writingRole" type="primary" @click="createDialog.open()">
            <WorkspaceIcon name="plus" />新建报告
        </el-button>
    </WorkspacePageHeader>

    <section class="art-card-sm report-card" aria-labelledby="report-list-title" :aria-busy="loading">
        <header class="report-card__toolbar workspace-list-bar">
            <div class="workspace-list-heading">
                <h2 id="report-list-title" tabindex="-1">报告列表</h2>
                <span v-if="!loading && !loadError" class="workspace-list-count">{{ filtered.length }} 份</span>
            </div>
            <div class="report-toolbar__actions workspace-actions">
                <label class="report-filter">状态
                    <select v-model="filter">
                        <option value="">全部</option>
                        <option v-for="(label, value) in statusLabels" :key="value" :value="value">{{ label }}</option>
                    </select>
                </label>
                <el-button v-if="checked.length" type="primary" plain class="workspace-action" @click="openBatch()">
                    <WorkspaceIcon name="review" />批量复核 ({{ checked.length }})
                </el-button>
                <el-button :loading="loading" class="workspace-action" @click="load"><WorkspaceIcon v-if="!loading" name="refresh" />刷新</el-button>
            </div>
        </header>
        <div v-if="loadError" class="report-card__notice"><el-alert :title="loadError" type="error" :closable="false" show-icon /></div>
        <div v-if="!filtered.length && !loadError" class="report-card__empty" role="status">
            <WorkspaceIcon name="file" />
            <span>{{ loading ? '正在读取报告…' : '没有符合条件的报告。' }}</span>
        </div>
        <div v-if="filtered.length" class="report-table-scroll" role="region" aria-label="报告列表" tabindex="0">
            <table class="report-table">
                <thead>
                    <tr><th v-if="reviewRole" scope="col" class="report-select-cell">复核</th><th scope="col">报告</th><th scope="col" class="report-desktop-column">状态</th><th scope="col" class="report-desktop-column">签名</th><th scope="col" class="report-desktop-column">更新时间</th><th scope="col" class="report-action-cell">操作</th></tr>
                </thead>
                <tbody id="report-rows">
                    <tr v-for="{ row, primary, secondary } in rowsWithActions" :key="row.id">
                        <td v-if="reviewRole" class="report-select-cell"><input v-if="canReview(row)" v-model="checked" type="checkbox" :aria-label="'选择 ' + row.title" :value="row.id"></td>
                        <td class="report-name-cell">
                            <span class="report-record-name">{{ row.title }}</span>
                            <span class="report-record-detail">{{ row.reportType === 'ngs' ? 'NGS' : '普通报告' }} · 版本 {{ row.currentVersion || row.version || 1 }}</span>
                            <div class="report-mobile-meta">
                                <el-tag :type="statusTones[row.status] || 'info'" effect="light" size="small">{{ statusLabels[row.status] || row.status }}</el-tag>
                                <span v-if="row.detectorName">检测 {{ row.detectorName }}</span>
                                <span v-if="row.reviewerName">复核 {{ row.reviewerName }}</span>
                                <span v-if="row.updatedAt">{{ formatDate(row.updatedAt) }}</span>
                            </div>
                        </td>
                        <td class="report-desktop-column"><el-tag :type="statusTones[row.status] || 'info'" effect="light" size="small">{{ statusLabels[row.status] || row.status }}</el-tag></td>
                        <td class="report-desktop-column report-signature-cell">
                            <span v-if="row.detectorName" class="signature-name">检测 {{ row.detectorName }}</span>
                            <span v-if="row.reviewerName" class="signature-name">复核 {{ row.reviewerName }}</span>
                            <span v-if="!row.detectorName && !row.reviewerName" class="report-record-detail">—</span>
                        </td>
                        <td class="report-desktop-column report-record-date">{{ formatDate(row.updatedAt) }}</td>
                        <td class="report-action-cell">
                            <el-tag v-if="pending.includes(row.documentId)" type="info" effect="light" size="small">正在确认保存…</el-tag>
                            <div v-else class="report-row-actions">
                                <el-button link type="primary" class="workspace-action" :disabled="working" @click="preview(row)"><WorkspaceIcon name="eye" />查看</el-button>
                                <el-button v-if="primary" link type="primary" class="workspace-action" :disabled="working" @click="openRowAction(row, primary.key)">
                                    <WorkspaceIcon :name="primary.icon" />{{ primary.label }}
                                </el-button>
                                <WorkspaceActionMenu @command="openRowAction(row, $event)">
                                    <el-button link type="primary" :aria-label="'更多操作 ' + row.title">更多<WorkspaceIcon name="chevron-down" /></el-button>
                                    <template #items>
                                        <el-dropdown-item v-for="item in secondary" :key="item.key" :command="item.key" :disabled="working && item.needsIdle">
                                            <WorkspaceIcon :name="item.icon" />{{ item.label }}
                                        </el-dropdown-item>
                                    </template>
                                </WorkspaceActionMenu>
                            </div>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
    </section>

    <div v-if="writingRole || (clinicalAccount && reviewRole)" class="report-utilities">
        <DoctorProfilePanel v-if="clinicalAccount && (writingRole || reviewRole)" @notice="forwardNotice" />
        <ReportTemplatePanel v-if="writingRole" :documents="documents" @templates="templates = $event" @notice="forwardNotice" />
    </div>
    <ReportCreateDialog ref="createDialog" :documents="documents" :templates="templates" :session="session"
        @created="refreshAfterChange" @notice="forwardNotice" />
    <ReportActionDialog ref="actionDialog" @changed="onReportChanged" @notice="forwardNotice" />
    <ReportBatchReviewDialog ref="batchDialog" @reviewed="onBatchReviewed" />
    <ReportHistoryDialog ref="historyDialog" @open="$emit('open', $event)" />
</section>
</template>

<script>
import { computed, onMounted, ref, watch } from 'vue';
import { formatDate } from '@/utils/format.js';
import { apiUrl, message, post, request } from '@/api/http.js';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import DoctorProfilePanel from '@/components/report/DoctorProfilePanel.vue';
import ReportActionDialog from '@/components/report/ReportActionDialog.vue';
import ReportBatchReviewDialog from '@/components/report/ReportBatchReviewDialog.vue';
import ReportCreateDialog from '@/components/report/ReportCreateDialog.vue';
import ReportHistoryDialog from '@/components/report/ReportHistoryDialog.vue';
import ReportTemplatePanel from '@/components/report/ReportTemplatePanel.vue';
import { reportEditLaunch, reportPath, statusLabels } from '@/utils/reportModel.js';
import '@/assets/styles/reports.css';

const statusTones = {
    draft: 'info', uploaded: 'primary', writing: 'primary', pending: 'warning',
    passed: 'success', rejected: 'danger', withdrawn: 'info'
};

/** 报告工作台负责列表、入口权限与编辑器导航。各项操作由子组件管理。@author WangYunL */
export default {
    name: "ReportView",
    components: { DoctorProfilePanel, ReportActionDialog, ReportBatchReviewDialog, ReportCreateDialog, ReportHistoryDialog,
        ReportTemplatePanel, WorkspaceActionMenu, WorkspaceIcon, WorkspacePageHeader },
    props: {
        documents: { type: Array, default: () => [] }, session: Object,
        pending: { type: Array, default: () => [] }, revision: Number, action: Object
    },
    emits: ['open', 'notice', 'reload', 'action-read'],
    setup(props, { emit }) {
        const reports = ref([]);
        const templates = ref([]);
        const filter = ref('');
        const checked = ref([]);
        const loading = ref(false);
        const working = ref(false);
        const loadError = ref('');
        const createDialog = ref(null);
        const actionDialog = ref(null);
        const historyDialog = ref(null);
        const batchDialog = ref(null);
        const admin = computed(() => props.session?.roles?.includes('ADMIN'));
        const writingRole = computed(() => admin.value || props.session?.roles?.includes('WRITER'));
        const reviewRole = computed(() => admin.value || props.session?.roles?.includes('REVIEWER'));
        // 自动本地工作区可书写报告，签名入口仅向已认证账号展示。@author WangYunL
        const clinicalAccount = computed(() => !!props.session?.username && props.session.accessMode !== 'local');
        const filtered = computed(() => reports.value.filter((item) => !filter.value || item.status === filter.value));
        let loadSequence = 0;

        function roleMatch(username) {
            return !username || username === props.session?.username;
        }

        function canWrite(row) {
            return writingRole.value && roleMatch(row.writerUsername) && ['draft', 'uploaded', 'writing', 'rejected'].includes(row.status);
        }

        function canSubmit(row) {
            return canWrite(row) && row.status !== 'rejected' && (row.reportType !== 'ngs' || !!row.detectorName);
        }

        function canSign(row) {
            return clinicalAccount.value && canWrite(row) && row.reportType === 'ngs';
        }

        function canReplace(row) {
            return canWrite(row) && props.session?.username === row.writerUsername && ['uploaded', 'rejected'].includes(row.status);
        }

        function canReview(row) {
            return reviewRole.value && roleMatch(row.reviewerUsername) && ['pending', 'withdrawn'].includes(row.status);
        }

        function canWithdraw(row) {
            return reviewRole.value && roleMatch(row.reviewerUsername) && row.status === 'passed';
        }

        function canWithdrawSubmission(row) {
            return writingRole.value && roleMatch(row.writerUsername) && row.status === 'pending';
        }

        function isWord(row) {
            return (row.fileType || props.documents.find((item) => item.id === row.documentId)?.fileType) !== 'pdf';
        }

        /** 主操作和更多菜单使用同一份带图标的权限过滤结果。@author WangYunL */
        const rowsWithActions = computed(() => filtered.value.map((row) => {
            const available = [
                { key: 'review', label: '复核', icon: 'review', allowed: canReview(row) },
                { key: 'write', label: '书写', icon: 'edit', allowed: canWrite(row) && isWord(row) },
                { key: 'sign', label: '签名', icon: 'sign', allowed: canSign(row) },
                { key: 'submit', label: '提交', icon: 'send', allowed: canSubmit(row) },
                { key: 'replace', label: '替换原件', icon: 'replace', allowed: canReplace(row) },
                { key: 'withdrawSubmission', label: '撤回送审', icon: 'undo', allowed: canWithdrawSubmission(row) },
                { key: 'withdraw', label: '撤回', icon: 'undo', allowed: canWithdraw(row) }
            ].filter((item) => item.allowed);
            const [primary, ...remaining] = available;
            return { row, primary, secondary: [
                ...remaining.map(({ key, label, icon }) => ({ key, label, icon, needsIdle: true })),
                { key: 'pdf', label: 'PDF 预览', icon: 'pdf' },
                { key: 'history', label: '历史', icon: 'history' }
            ] };
        }));

        function openRowAction(row, key) {
            if (key === 'write') return write(row);
            if (key === 'history') return historyDialog.value.open(row);
            if (key === 'pdf') return window.open(apiUrl(`${reportPath(row.id)}/print`), '_blank', 'noopener');
            return actionDialog.value.open(row, key);
        }

        async function load() {
            const sequence = ++loadSequence;
            loading.value = true;
            loadError.value = '';
            try {
                const records = await request('reports');
                if (sequence !== loadSequence) return;
                reports.value = records;
                checked.value = checked.value.filter((id) => records.some((row) => row.id === id && canReview(row)));
            } catch (error) {
                if (sequence === loadSequence) loadError.value = message(error, '无法读取报告列表。');
            } finally {
                if (sequence === loadSequence) loading.value = false;
            }
        }

        function forwardNotice(text, tone) {
            emit('notice', text, tone);
        }

        function refreshAfterChange() {
            emit('reload');
            return load();
        }

        async function onReportChanged(updated, type) {
            await refreshAfterChange();
            if (type === 'sign' && updated?.documentId) emit('open', reportEditLaunch(updated));
        }

        async function preview(row) {
            if (working.value) return;
            working.value = true;
            try {
                const current = await request(reportPath(row.id));
                const queue = filtered.value.filter((item) => item.documentId).map((item) => ({ reportId: item.id, title: item.title }));
                emit('open', {
                    title: current.title, source: { fileId: current.documentId }, mode: 'view', reportId: current.id,
                    canSubmit: canSubmit(current), queue, layout: 'full'
                });
            } catch (error) {
                emit('notice', message(error, '无法读取报告文件。'), 'error');
            } finally {
                working.value = false;
            }
        }

        async function write(row) {
            if (working.value) return;
            working.value = true;
            try {
                const current = row.status === 'writing' ? row : await post(`${reportPath(row.id)}/start-writing`);
                emit('open', { ...reportEditLaunch(current), canSign: canSign(current) });
            } catch (error) {
                emit('notice', message(error, '暂时无法进入书写。'), 'error');
            } finally {
                working.value = false;
            }
        }

        function openBatch() {
            const rows = reports.value.filter((row) => checked.value.includes(row.id) && canReview(row));
            batchDialog.value.open(rows);
        }

        function onBatchReviewed() {
            checked.value = [];
            return refreshAfterChange();
        }

        watch(() => props.revision, load);
        watch(() => props.action, async (action) => {
            if (!action) return;
            try {
                if (action.type === 'sign' && !clinicalAccount.value) return;
                const row = await request(reportPath(action.reportId));
                if (props.action === action) await actionDialog.value?.open(row, action.type);
            } catch (error) {
                if (props.action === action) emit('notice', message(error, '无法继续报告操作。'), 'error');
            } finally {
                if (props.action === action) emit('action-read');
            }
        }, { immediate: true, flush: 'post' });
        onMounted(load);

        return {
            statusLabels, statusTones, templates, formatDate, checked, filter, filtered, rowsWithActions, loading, loadError, working,
            writingRole, reviewRole, clinicalAccount, canReview, openRowAction,
            preview, load, createDialog, actionDialog, historyDialog, batchDialog,
            forwardNotice, refreshAfterChange, onReportChanged, openBatch, onBatchReviewed
        };
    }
};
</script>
