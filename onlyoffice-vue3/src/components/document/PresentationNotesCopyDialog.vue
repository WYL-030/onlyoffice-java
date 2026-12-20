<template>
    <ElDialog v-model="visible" title="去除演讲者备注" class="document-dialog"
        width="min(520px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="notes-copy__filename">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取备注页…</p>
        <template v-if="summary">
            <p v-if="summary.notesPages" role="status">发现 {{ summary.notesPages }} 个备注页部件。</p>
            <p v-else role="status">这份演示文稿没有备注页。</p>
            <p v-if="summary.signed" class="form-help">演示文稿含包级数字签名，当前文件无法生成无备注副本。</p>
            <p v-else-if="summary.notesPages" class="form-help">副本会移除全部备注页。隐藏幻灯片、审阅批注和媒体资源仍随副本保留。</p>
        </template>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error" :disabled="loading || downloading" @click="load">重新检查</ElButton>
            <ElButton type="primary" :disabled="!summary?.notesPages || summary.signed || loading || stale"
                :loading="downloading" @click="download">下载无备注 PPTX</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 摘要与下载使用同一版本，关闭弹窗时取消当前请求。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const summary = shallowRef(null);
const loading = ref(false);
const downloading = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let current;

function endpoint() {
    return 'onlyoffice/conversion/' + encode(file.value.id) + '/presentation-notes-copy';
}

function cancel() {
    current?.abort();
    current = undefined;
    loading.value = false;
    downloading.value = false;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    summary.value = null;
    error.value = '';
    notice.value = '';
    stale.value = false;
    loading.value = true;
    const operation = new AbortController();
    current = operation;
    try {
        const result = await request(endpoint(), { signal: operation.signal });
        operation.signal.throwIfAborted();
        summary.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '暂时无法读取演讲者备注。');
    } finally {
        if (current === operation) loading.value = false;
    }
}

async function download() {
    if (!summary.value?.notesPages || summary.value.signed || stale.value || downloading.value) return;
    error.value = '';
    notice.value = '';
    downloading.value = true;
    const operation = new AbortController();
    current = operation;
    try {
        await downloadAttachment(endpoint(), '演示文稿-无演讲者备注.pptx', operation.signal,
            { method: 'POST', json: { revision: summary.value.revision } });
        if (!operation.signal.aborted) notice.value = '无备注 PPTX 已开始下载。';
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载无备注 PPTX。');
        }
    } finally {
        if (current === operation) downloading.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.notes-copy__filename { overflow-wrap: anywhere; }
</style>
