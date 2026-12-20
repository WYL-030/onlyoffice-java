<template>
    <ElDialog v-model="visible" title="下载 Word 对照清稿" width="min(620px, calc(100% - 24px))" class="document-dialog"
        append-to-body destroy-on-close @close="cancel">
        <form v-if="snapshot" class="document-dialog__stack comparison-clean" @submit.prevent="download">
            <dl class="comparison-clean__sources">
                <div><dt>原稿</dt><dd>{{ snapshot.originalName }}</dd></div>
                <div><dt>新版</dt><dd>{{ snapshot.revisedName }}</dd></div>
            </dl>
            <WordReviewCleanOptions v-model:action="action" v-model:remove-comments="removeComments" :disabled="working || expired" />
            <p class="form-help">处理当前原生比较稿中的全部修订，关闭修订跟踪后下载独立 DOCX。</p>
            <p v-if="working" class="form-help" role="status">正在生成原生比较稿与清稿…</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ working ? '取消下载' : '关闭' }}</ElButton>
                <ElButton v-if="expired" type="primary" @click="reopen">重新建立比较</ElButton>
                <ElButton v-else type="primary" native-type="submit" :loading="working">生成并下载</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import WordReviewCleanOptions from '@/components/document/WordReviewCleanOptions.vue';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 弹窗提交时只使用打开时的快照；会话替换会取消待下载的旧请求。@author WangYunL */
const props = defineProps({ comparison: Object });
const emit = defineEmits(['reopen']);
const snapshot = shallowRef(null);
const visible = ref(false);
const working = ref(false);
const expired = ref(false);
const notice = ref('');
const error = ref('');
const action = ref('accept');
const removeComments = ref(true);
let operation;

function show() {
    if (!props.comparison?.previewKey) return;
    snapshot.value = { ...props.comparison };
    action.value = 'accept';
    removeComments.value = true;
    expired.value = false;
    error.value = '';
    notice.value = '';
    visible.value = true;
}

function cancel() {
    operation?.abort();
    working.value = false;
}

function reopen() {
    visible.value = false;
    emit('reopen');
}

async function download() {
    if (working.value || expired.value || snapshot.value?.previewKey !== props.comparison?.previewKey) return;
    const {
        originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, previewKey, revisedName
    } = snapshot.value;
    const current = new AbortController();
    operation = current;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        const blob = await request('onlyoffice/compare/download-clean', {
            method: 'POST',
            json: { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, previewKey,
                action: action.value, removeComments: removeComments.value },
            binary: true,
            signal: current.signal
        });
        current.signal.throwIfAborted();
        downloadComparisonBlob(blob, comparisonExportName(revisedName, '-对照清稿.docx'));
        notice.value = '已校验对照清稿，开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            expired.value = failure?.status === 409;
            error.value = message(failure, '无法生成对照清稿，请重试。');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

watch(() => props.comparison?.previewKey, () => {
    cancel();
    visible.value = false;
});
onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.comparison-clean__sources { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin: 0; }
.comparison-clean__sources div { padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.comparison-clean__sources dt { color: var(--office-muted); }
.comparison-clean__sources dd { margin: 4px 0 0; overflow-wrap: anywhere; font-weight: 650; }
</style>
