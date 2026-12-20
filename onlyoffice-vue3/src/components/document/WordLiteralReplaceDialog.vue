<template>
    <ElDialog v-model="visible" title="正文文字替换副本" class="document-dialog"
        width="min(700px, calc(100% - 24px))" append-to-body destroy-on-close @close="reset">
        <p v-if="file" class="literal-source">{{ file.name }}</p>
        <form class="literal-form" @submit.prevent="preview">
            <label>查找文字 <input v-model="find" maxlength="200" @input="reset"></label>
            <label>替换为 <input v-model="replacement" maxlength="200" placeholder="留空表示删除" @input="reset"></label>
            <ElButton native-type="submit" type="primary" :loading="loading" :disabled="!canPreview">预览替换</ElButton>
        </form>
        <p class="form-help">按原样匹配，区分大小写。仅处理正文和普通表格文字，页眉页脚、超链接、域、控件和修订内容保持原样。</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p role="status">
                {{ report.count ? '共 ' + report.count + ' 处匹配' : '没有匹配的正文文字' }}
                <span v-if="report.count > report.matches.length"> · 显示前 {{ report.matches.length }} 处</span>
            </p>
            <ol v-if="report.matches.length" class="literal-results" aria-label="替换前后文字">
                <li v-for="(item, index) in report.matches" :key="index">
                    <strong>第 {{ item.paragraph }} 段</strong>
                    <div><span>替换前</span><p>{{ item.prefix }}<mark>{{ find }}</mark>{{ item.suffix }}</p></div>
                    <div><span>替换后</span><p>{{ item.prefix }}<mark v-if="replacement">{{ replacement }}</mark>{{ item.suffix }}</p></div>
                </li>
            </ol>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="report?.count" :loading="downloading" :disabled="loading || downloading"
                @click="download">替换全部 {{ report.count }} 处并下载 DOCX</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 只有完成本次预览的查找条件和版本可以用于下载。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const find = ref('');
const replacement = ref('');
const loading = ref(false);
const downloading = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const canPreview = computed(() => !!find.value.trim() && find.value !== replacement.value && !loading.value && !downloading.value);

function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
    report.value = null;
    error.value = '';
    notice.value = '';
}

function show(source) {
    reset();
    file.value = source;
    find.value = '';
    replacement.value = '';
    visible.value = true;
}

function endpoint(action) {
    return 'documents/' + encode(file.value.id) + '/word-outline/text-replacement/' + action;
}

async function preview() {
    if (!canPreview.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const data = await request(endpoint('preview'), { method: 'POST', signal: current.signal,
            json: { find: find.value, replacement: replacement.value } });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法预览文字替换。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

async function download() {
    if (!report.value?.count || loading.value || downloading.value) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    notice.value = '';
    error.value = '';
    try {
        await downloadAttachment(endpoint('copy'), 'Word-文字替换副本.docx', current.signal,
            { method: 'POST', json: { find: find.value, replacement: replacement.value, revision: report.value.revision } });
        if (!current.signal.aborted) notice.value = '文字替换副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            if (failure?.status === 409) report.value = null;
            error.value = message(failure, '暂时无法下载文字替换副本。');
        }
    } finally {
        if (operation === current) downloading.value = false;
    }
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.literal-source, .literal-results { overflow-wrap: anywhere; }
.literal-form { display: flex; align-items: flex-end; flex-wrap: wrap; gap: 8px; }
.literal-form label { display: grid; gap: 4px; flex: 1 1 170px; min-width: 0; }
.literal-form input { box-sizing: border-box; width: 100%; min-height: 32px; padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.literal-results { max-height: 42dvh; margin: 0; padding: 0; list-style: none; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.literal-results li { padding: 8px; }
.literal-results li + li { border-top: 1px solid var(--office-line); }
.literal-results li div { display: grid; grid-template-columns: 4em minmax(0, 1fr); gap: 6px; margin-top: 4px; }
.literal-results li span { color: var(--office-muted); }
.literal-results p { margin: 0; white-space: pre-wrap; }
</style>
