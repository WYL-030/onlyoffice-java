<template>
<dialog ref="versionDialog" class="workspace-dialog report-dialog" aria-labelledby="report-history-title">
    <section v-if="selected" class="dialog-content">
        <header class="dialog-header"><h2 id="report-history-title">{{ selected.title }} · 历史版本</h2><el-button @click="versionDialog.close()">关闭</el-button></header>
        <p v-if="versionError || !versions.length" class="form-help" role="status">{{ versionError || '正在读取历史记录或暂无版本。' }}</p>
        <ul v-else class="revision-list">
            <li v-for="item in versions" :key="item.version">
                <strong>版本 {{ item.version }}</strong><span>{{ item.creator || '' }} {{ formatDate(item.createdAt) }}</span>
                <el-button link type="primary" @click="previewVersion(item)">查看</el-button>
                <a class="report-inline-link" :href="apiUrl('documents/' + encode(item.documentId) + '/download')">下载</a>
                <a class="report-inline-link" :href="apiUrl(reportPath(selected.id) + '/print?version=' + encode(item.version))" target="_blank" rel="noopener">PDF 预览</a>
            </li>
        </ul>
        <h3>复核记录</h3>
        <p v-if="auditError || !audits.length" class="form-help" role="status">{{ auditError || '暂无复核记录。' }}</p>
        <ul v-else class="revision-list">
            <li v-for="item in audits" :key="item.createdAt + item.action">
                <strong>{{ auditLabels[item.action] || item.action }}</strong><span>{{ item.username }} {{ formatDate(item.createdAt) }}</span>
                <span v-if="item.comment" class="form-help">{{ item.comment }}</span>
            </li>
        </ul>
    </section>
</dialog>
</template>

<script>
import { nextTick, onBeforeUnmount, ref } from 'vue';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { reportPath } from '@/utils/reportModel.js';

const auditLabels = {
    submit: '提交复核',
    pass: '复核通过',
    reject: '驳回',
    withdraw_submission: '撤回送审',
    withdraw_review: '撤回复核'
};

/** 读取报告版本与复核记录，并通过既有编辑器入口预览指定版本。@author WangYunL */
export default {
    name: "ReportHistoryDialog",
    emits: ['open'],
    setup(_, { emit, expose }) {
        const versionDialog = ref(null);
        const selected = ref(null);
        const versions = ref([]);
        const audits = ref([]);
        const versionError = ref('');
        const auditError = ref('');
        let openSequence = 0;

        async function open(row) {
            const sequence = ++openSequence;
            selected.value = row;
            versions.value = [];
            audits.value = [];
            versionError.value = '';
            auditError.value = '';
            await nextTick();
            if (sequence !== openSequence || !versionDialog.value) return;
            if (!versionDialog.value.open) versionDialog.value.showModal();

            const path = reportPath(row.id);
            const [documents, reviews] = await Promise.allSettled([
                request(`${path}/versions`),
                request(`${path}/review-history`)
            ]);
            if (sequence !== openSequence || !versionDialog.value?.open) return;
            if (documents.status === 'fulfilled') versions.value = documents.value;
            else versionError.value = message(documents.reason, '无法读取历史版本。');
            if (reviews.status === 'fulfilled') audits.value = reviews.value;
            else auditError.value = message(reviews.reason, '无法读取复核记录。');
        }

        function previewVersion(item) {
            versionDialog.value.close();
            emit('open', { title: `${selected.value.title} · 版本 ${item.version}`, source: { fileId: item.documentId }, mode: 'view', layout: 'full' });
        }

        onBeforeUnmount(() => { openSequence++; });
        expose({ open });
        return { versionDialog, selected, versions, audits, versionError, auditError, auditLabels, formatDate, previewVersion, apiUrl, reportPath, encode };
    }
};
</script>
