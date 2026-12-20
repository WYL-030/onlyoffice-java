<template>
    <main class="share-reader">
        <header>
            <div>
                <h1>{{ share?.name || '文档分享' }}</h1>
                <p v-if="share">只读阅览 · 链接到期于 {{ formatDate(share.expiresAt) }}</p>
            </div>
            <button v-if="share?.downloadAllowed" type="button" :disabled="downloading" @click="download">
                {{ downloading ? '正在下载…' : '下载水印 PDF' }}
            </button>
        </header>
        <p v-if="loading && !share" role="status">正在检查分享链接…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <form v-if="needsCode" class="share-reader__unlock" @submit.prevent="unlock">
            <label for="share-visitor-code">访问口令</label>
            <input id="share-visitor-code" v-model.trim="codeDraft" type="password" maxlength="24"
                autocomplete="off" :disabled="loading" required>
            <button type="submit" :disabled="loading || !codeDraft">{{ loading ? '正在验证…' : '打开分享' }}</button>
        </form>
        <button v-if="retryable && !share && !loading" type="button" @click="load">重试</button>
        <PortablePdfPreview v-if="share" :key="token" :url="previewUrl" :request-headers="headers" />
    </main>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { apiUrl, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import PortablePdfPreview from '@/components/document/PortablePdfPreview.vue';

/** 访客凭证只从 URL 片段读取，HTTP 取件使用请求头并重新检查授权。@author WangYunL */
const route = 'public/document-share';
const previewUrl = apiUrl(`${route}/pdf`);
const token = ref('');
const accessCode = ref('');
const codeDraft = ref('');
const needsCode = ref(false);
const headers = computed(() => ({
    'X-Share-Token': token.value,
    ...(accessCode.value ? { 'X-Share-Code': accessCode.value } : {})
}));
const share = ref(null);
const loading = ref(false);
const error = ref('');
const retryable = ref(false);
const downloading = ref(false);
let pending;
let downloadRequest;
let expiry;
let refresh;

function unavailable() {
    downloadRequest?.abort();
    downloading.value = false;
    share.value = null;
    retryable.value = false;
    needsCode.value = false;
    accessCode.value = '';
    codeDraft.value = '';
    error.value = '分享链接不存在、已撤销或已到期。';
}

async function load() {
    if (loading.value || !token.value) return;
    const controller = new AbortController();
    pending = controller;
    loading.value = true;
    try {
        const current = await request(route, { requestHeaders: headers.value, credentials: 'omit', signal: controller.signal });
        if (controller.signal.aborted) return;
        const remaining = Date.parse(current.expiresAt) - Date.now();
        if (remaining <= 0) {
            unavailable();
            return;
        }
        share.value = current;
        needsCode.value = false;
        codeDraft.value = '';
        error.value = '';
        retryable.value = false;
        window.clearTimeout(expiry);
        expiry = window.setTimeout(unavailable, remaining);
    } catch (failure) {
        if (controller.signal.aborted) return;
        if (failure.status === 412) {
            share.value = null;
            needsCode.value = true;
            retryable.value = false;
            error.value = accessCode.value ? '口令不正确，请重新输入。' : '';
            accessCode.value = '';
        } else if (failure.status === 404 || failure.status === 403) unavailable();
        else {
            retryable.value = true;
            error.value = message(failure, '暂时无法检查链接，请重试。');
        }
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

/** 口令仅保存在本页内存，由同源请求头传给预览和下载端点。@author WangYunL */
function unlock() {
    if (loading.value || !codeDraft.value) return;
    if (!/^[A-Za-z0-9_-]{16}$/u.test(codeDraft.value)) {
        error.value = '请输入创建人提供的 16 位访问口令。';
        return;
    }
    accessCode.value = codeDraft.value;
    error.value = '';
    void load();
}

function changeLink() {
    pending?.abort();
    downloadRequest?.abort();
    window.clearTimeout(expiry);
    loading.value = false;
    downloading.value = false;
    error.value = '';
    share.value = null;
    token.value = '';
    accessCode.value = '';
    codeDraft.value = '';
    needsCode.value = false;
    retryable.value = false;
    const value = window.location.hash.slice(1);
    if (/^[A-Za-z0-9_-]{43}$/u.test(value)) {
        token.value = value;
        void load();
    } else unavailable();
}

/** 下载端点独立校验权限，文件仍是同一份含水印的 PDF。@author WangYunL */
async function download() {
    if (downloading.value || !share.value?.downloadAllowed) return;
    const name = share.value.name;
    const controller = new AbortController();
    downloadRequest = controller;
    downloading.value = true;
    try {
        const blob = await request(`${route}/download`, { requestHeaders: headers.value, credentials: 'omit',
            binary: true, signal: controller.signal });
        if (controller.signal.aborted) return;
        const url = URL.createObjectURL(blob);
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = name;
        anchor.click();
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '暂时无法下载，请重试。');
    } finally {
        if (!controller.signal.aborted) downloading.value = false;
    }
}

function refreshShare() {
    if (share.value) void load();
}

onMounted(() => {
    changeLink();
    window.addEventListener('hashchange', changeLink);
    window.addEventListener('focus', refreshShare);
    refresh = window.setInterval(refreshShare, 30000);
});
onBeforeUnmount(() => {
    pending?.abort();
    downloadRequest?.abort();
    window.removeEventListener('hashchange', changeLink);
    window.removeEventListener('focus', refreshShare);
    window.clearInterval(refresh);
    window.clearTimeout(expiry);
});
</script>

<style>
/* 分享页保留独立的阅读布局及 PDF 组件配色。@author WangYunL */
body { margin: 0; background: #f4f6fa; color: #19243a; font: 15px/1.55 system-ui, sans-serif; }
.share-reader { --office-ink: #19243a; --office-muted: #4a5b72; --office-line: #cdd7e5; --office-surface: #fff; --office-table-head: #edf1f7; width: min(1200px, calc(100% - 32px)); margin: 28px auto; }
.share-reader header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 16px; }
.share-reader h1 { margin: 0; font-size: 23px; overflow-wrap: anywhere; }
.share-reader header p { margin: 4px 0 0; color: var(--office-muted); }
.share-reader > button, .share-reader header button, .share-reader__unlock button { padding: 8px 13px; border: 1px solid #2855aa; border-radius: 7px; background: #2855aa; color: white; font: inherit; }
.share-reader__unlock { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.share-reader__unlock input { min-width: 0; max-width: 100%; padding: 8px; border: 1px solid var(--office-line); border-radius: 7px; font: inherit; }
.share-reader .document-dialog__error { color: #a4282d; }
.share-reader .portable-pdf__stage, .share-reader .portable-pdf__outline { height: min(73dvh, 1050px); max-height: none; }
@media (max-width: 640px) {
    .share-reader .portable-pdf__outline { height: auto; max-height: 23dvh; }
}
</style>
