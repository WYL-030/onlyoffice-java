<template>
    <ElDialog v-model="visible" title="汇总 Word 批注" class="document-dialog"
        width="min(560px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <form class="document-dialog__stack word-comments-export" @submit.prevent="download">
            <p>已选 {{ files.length }} 份 Word 文档</p>
            <ol>
                <li v-for="file in files" :key="file.id">{{ file.name }}</li>
            </ol>
            <label>讨论状态
                <select v-model="status" :disabled="working" @change="clearFeedback">
                    <option value="ALL">全部讨论</option>
                    <option value="OPEN">仅未解决</option>
                    <option value="RESOLVED">仅已解决</option>
                </select>
            </label>
            <p class="form-help">每条批注和回复单独占一行，文件汇总保留所选文档的统计。</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!files.length || working" :loading="working">下载批注汇总 XLSX</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 固定弹窗打开时的文件顺序，按整条讨论提交状态筛选。@author WangYunL */
const visible = ref(false);
const files = shallowRef([]);
const status = ref('ALL');
const working = ref(false);
const error = ref('');
const notice = ref('');
let operation;

function clearFeedback() {
    error.value = '';
    notice.value = '';
}

function show(selection) {
    cancel();
    clearFeedback();
    files.value = [...selection];
    status.value = 'ALL';
    visible.value = true;
}

function cancel() {
    operation?.abort();
    working.value = false;
}

async function download() {
    if (working.value || !files.value.length) return;
    clearFeedback();
    const current = new AbortController();
    operation = current;
    working.value = true;
    try {
        await downloadAttachment('documents/word-comments/export', 'Word批注汇总.xlsx', current.signal,
            { method: 'POST', json: { ids: files.value.map(file => file.id), status: status.value } });
        if (!current.signal.aborted) notice.value = 'Word 批注汇总已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法导出 Word 批注汇总');
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.word-comments-export p { margin: 0; }
.word-comments-export ol { margin: 0; padding-inline-start: 26px; max-height: 24dvh; overflow: auto; }
.word-comments-export li { overflow-wrap: anywhere; padding: 4px 0; }
.word-comments-export label { display: grid; gap: 4px; }
.word-comments-export select { color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; padding: 6px; }
</style>
