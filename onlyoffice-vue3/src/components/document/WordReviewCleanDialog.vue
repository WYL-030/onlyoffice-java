<template>
    <ElDialog v-model="visible" title="生成 Word 清稿" width="min(620px, calc(100% - 24px))" class="document-dialog"
        append-to-body destroy-on-close @close="cancel">
        <form v-if="source" class="document-dialog__stack review-clean" @submit.prevent="download">
            <p class="review-clean__name">{{ source.name }}</p>
            <p v-if="loading" class="form-help" role="status">正在检查修订和批注…</p>
            <template v-if="summary">
                <dl class="review-clean__summary">
                    <div><dt>修订标记</dt><dd>{{ summary.revisionMarks }}</dd></div>
                    <div><dt>批注记录</dt><dd>{{ summary.comments }}</dd></div>
                    <div><dt>修订跟踪</dt><dd>{{ summary.tracking ? '已开启' : '已关闭' }}</dd></div>
                </dl>
                <p v-if="locations" class="form-help">{{ locations }}</p>
                <p v-if="summary.protectedReview" class="document-dialog__error" role="status">文件启用了编辑限制，请在 Word 中核对保护设置后重新检查。</p>
                <WordReviewCleanOptions v-model:action="action" v-model:remove-comments="removeComments"
                    :disabled="working || stale || summary.protectedReview" />
                <p class="form-help">清稿会关闭修订跟踪，并以独立 DOCX 下载。原文件保留。</p>
            </template>
            <p v-if="working" class="form-help" role="status">正在生成并核对清稿…</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ working ? '取消下载' : '关闭' }}</ElButton>
                <ElButton v-if="stale || (error && !summary)" :disabled="loading || working" @click="inspect">重新检查</ElButton>
                <ElButton type="primary" native-type="submit" :disabled="!summary || stale || loading || summary.protectedReview"
                    :loading="working">下载清稿</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import WordReviewCleanOptions from './WordReviewCleanOptions.vue';

/** 每次生成绑定到当前检查的已保存版本，关闭时结束浏览器请求。@author WangYunL */
const visible = ref(false);
const source = shallowRef(null);
const summary = shallowRef(null);
const action = ref('accept');
const removeComments = ref(true);
const loading = ref(false);
const working = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let transfer;

const locations = computed(() => Object.entries(summary.value?.revisionLocations || {})
    .map(([name, value]) => name + ' ' + value + ' 处').join(' · '));
const path = () => 'documents/' + encode(source.value.id) + '/review-clean';

function show(file) {
    source.value = file;
    action.value = 'accept';
    removeComments.value = true;
    visible.value = true;
    void inspect();
}

async function inspect() {
    cancel();
    const current = new AbortController();
    transfer = current;
    summary.value = null;
    stale.value = false;
    error.value = '';
    notice.value = '';
    loading.value = true;
    try {
        const result = await request(path(), { signal: current.signal });
        current.signal.throwIfAborted();
        summary.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法检查 Word 审阅标记。');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function download() {
    if (!summary.value || summary.value.protectedReview || working.value || stale.value) return;
    const current = new AbortController();
    transfer = current;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        const blob = await request(path(), {
            method: 'POST', json: { revision: summary.value.revision, action: action.value, removeComments: removeComments.value },
            binary: true, signal: current.signal
        });
        current.signal.throwIfAborted();
        downloadComparisonBlob(blob, comparisonExportName(source.value.name, '-清稿.docx'));
        notice.value = '已校验清稿，开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '无法下载清稿，请重试。');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

function cancel() {
    transfer?.abort();
    working.value = false;
    loading.value = false;
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.review-clean__name { font-weight: 650; margin: 0; overflow-wrap: anywhere; }
.review-clean__summary { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; margin: 0; }
.review-clean__summary > div { padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.review-clean__summary dt { color: var(--office-muted); }
.review-clean__summary dd { margin: 4px 0 0; font-weight: 650; }
@media (max-width: 470px) {
    .review-clean__summary > div { padding: 8px 6px; }
}
</style>
