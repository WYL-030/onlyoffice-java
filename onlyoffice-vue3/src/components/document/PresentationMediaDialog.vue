<template>
    <ElDialog v-model="visible" title="提取 PPTX 内嵌音视频" class="document-dialog"
        width="min(660px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <div v-if="file" class="document-dialog__stack presentation-media">
            <strong>{{ file.name }}</strong>
            <p v-if="loading" role="status">正在读取幻灯片的媒体引用…</p>
            <template v-if="report">
                <p class="form-help" role="status">共 {{ report.entries.length }} 项内嵌音视频 · 已选 {{ selected.size }} 项</p>
                <p v-if="report.externalReferences || report.unavailableReferences" class="form-help">
                    外链 {{ report.externalReferences }} 处 · 缺失或格式未识别 {{ report.unavailableReferences }} 处
                </p>
                <template v-if="report.entries.length">
                    <div class="presentation-media__toolbar">
                        <label>媒体类型
                            <select v-model="kind" :disabled="working">
                                <option value="">全部</option>
                                <option value="audio">音频</option>
                                <option value="video">视频</option>
                            </select>
                        </label>
                        <ElButton link :disabled="working || stale || !filtered.length" @click="selectFiltered">勾选当前结果</ElButton>
                        <ElButton link :disabled="working || !selected.size" @click="selected = new Set()">清空勾选</ElButton>
                    </div>
                    <ul v-if="filtered.length" aria-label="可下载音视频">
                        <li v-for="entry in filtered" :key="entry.id">
                            <label>
                                <input v-model="selected" type="checkbox" :value="entry.id" :disabled="working || stale">
                                <span>
                                    <strong>{{ entry.sourceName }}</strong>
                                    <small>{{ entry.kind === 'audio' ? '音频' : '视频' }} · 第 {{ entry.pages.join('、') }} 张幻灯片</small>
                                </span>
                            </label>
                        </li>
                    </ul>
                    <p v-else class="form-help">当前类型没有可下载的媒体。</p>
                </template>
                <p v-else class="form-help">此文件没有可单独导出的内嵌音视频。</p>
            </template>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="error && (!report || stale)" :disabled="loading || working" @click="load">重新读取清单</ElButton>
                <ElButton type="primary" :loading="working" :disabled="loading || stale || !selected.size" @click="download">下载音视频 ZIP</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 清单和选集绑定到同一份 PPTX 保存内容。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const selected = ref(new Set());
const kind = ref('');
const loading = ref(false);
const working = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
const filtered = computed(() => (report.value?.entries || []).filter(entry => !kind.value || entry.kind === kind.value));
let operation;

function endpoint() {
    return 'documents/' + encode(file.value.id) + '/presentation-media';
}

function cancel() {
    operation?.abort();
    loading.value = false;
    working.value = false;
}

function show(source) {
    file.value = source;
    kind.value = '';
    visible.value = true;
    void load();
}

function selectFiltered() {
    selected.value = new Set([...selected.value, ...filtered.value.map(entry => entry.id)]);
}

async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    report.value = null;
    selected.value = new Set();
    stale.value = false;
    error.value = '';
    notice.value = '';
    loading.value = true;
    try {
        const result = await request(endpoint(), { signal: current.signal });
        current.signal.throwIfAborted();
        report.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取 PPTX 音视频');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function download() {
    if (!report.value || !selected.value.size || stale.value || working.value) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        await downloadAttachment(endpoint() + '/download', 'PPTX-内嵌音视频.zip', current.signal,
            { method: 'POST', json: { revision: report.value.revision, ids: [...selected.value] } });
        if (!current.signal.aborted) notice.value = '音视频 ZIP 已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载音视频 ZIP');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.presentation-media :is(p, ul) { margin: 0; }
.presentation-media strong { overflow-wrap: anywhere; }
.presentation-media ul { padding: 0; list-style: none; max-height: 38dvh; overflow: auto; border: 1px solid var(--office-line); border-radius: 6px; }
.presentation-media li + li { border-top: 1px solid var(--office-line); }
.presentation-media li label { display: flex; gap: 8px; align-items: flex-start; padding: 8px; }
.presentation-media li small { display: block; color: var(--office-muted); overflow-wrap: anywhere; }
.presentation-media__toolbar, .presentation-media__toolbar label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 8px; }
.presentation-media__toolbar select { color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; padding: 5px; }
</style>
