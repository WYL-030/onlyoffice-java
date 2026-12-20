<template>
    <aside class="pdf-comment-panel" aria-label="PDF 批注清单">
        <header class="pdf-comment-panel__head">
            <strong>批注清单</strong>
            <button v-if="progress !== null" type="button" @click="stop">停止读取</button>
            <button v-else-if="!report" type="button" @click="read">重新读取</button>
        </header>
        <p v-if="progress !== null" role="status">已读取 {{ progress }} / {{ documentPdf.numPages }} 页</p>
        <p v-else-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p v-if="report.skipped" role="status">有 {{ report.skipped }} 页读取失败，清单显示已读取的批注。</p>
            <p v-if="!report.items.length" role="status">没有读取到可显示的批注。</p>
            <template v-else>
                <div class="pdf-comment-panel__filters">
                    <input v-model="query" type="search" maxlength="120" aria-label="搜索 PDF 批注" placeholder="搜索作者或批注内容" />
                    <div>
                        <select v-model="kind" aria-label="批注类型">
                            <option value="">全部类型</option>
                            <option v-for="type in kinds" :key="type" :value="type">{{ pdfCommentLabels[type] }}</option>
                        </select>
                        <label><input v-model="onlyCurrentPage" type="checkbox" />仅当前页</label>
                    </div>
                </div>
                <div class="pdf-comment-panel__summary">
                    <span role="status">匹配 {{ filtered.length }} / {{ report.items.length }} 条</span>
                    <button type="button" :disabled="!filtered.length" @click="downloadPdfComments(filtered, fileName)">导出 CSV</button>
                </div>
                <p v-if="!filtered.length">没有匹配的批注。</p>
                <ol v-else ref="list" class="pdf-comment-panel__items" aria-label="批注条目">
                    <li v-for="item in visible" :key="item.key">
                        <button type="button" :aria-pressed="active === item.key"
                            :aria-label="`定位第 ${item.page} 页的${pdfCommentLabels[item.type]} #${item.ordinal}`" @click="locate(item)">
                            <span class="pdf-comment-panel__entry"><strong>{{ pdfCommentLabels[item.type] }}</strong><span>第 {{ item.page }} 页</span></span>
                            <small v-if="item.author || item.modified">{{ item.author }}{{ item.author && item.modified ? ' · ' : '' }}{{ item.modified ? formatDate(item.modified) : '' }}</small>
                            <span v-if="item.text" class="pdf-comment-panel__text">{{ item.text }}</span>
                            <small v-if="item.parentPage">回复第 {{ item.parentPage }} 页的批注</small>
                        </button>
                    </li>
                </ol>
                <div v-if="pageCount > 1" class="pdf-comment-panel__pagination" aria-label="批注清单分页" role="group">
                    <button type="button" :disabled="index === 1" @click="index--">上一组</button>
                    <span>{{ index }} / {{ pageCount }}</span>
                    <button type="button" :disabled="index === pageCount" @click="index++">下一组</button>
                </div>
            </template>
        </template>
    </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { downloadPdfComments, pdfCommentLabels, scanPdfComments } from '@/utils/pdfComments.js';
import { formatDate } from '@/utils/format.js';

/** 打开时扫描当前快照，关闭或换稿会取消读取。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    page: { type: Number, required: true },
    fileName: { type: String, required: true }
});
const emit = defineEmits(['locate']);
const report = shallowRef(null);
const progress = ref(null);
const notice = ref('');
const query = ref('');
const kind = ref('');
const onlyCurrentPage = ref(false);
const index = ref(1);
const active = ref('');
const list = ref(null);
const pageSize = 24;
let controller;

const kinds = computed(() => [...new Set(report.value?.items.map(item => item.type) || [])]);
const filtered = computed(() => {
    const search = query.value.trim().toLocaleLowerCase();
    return (report.value?.items || []).filter(item =>
        (!kind.value || item.type === kind.value) &&
        (!onlyCurrentPage.value || props.page === item.page) &&
        (!search || `${item.author}\n${item.text}`.toLocaleLowerCase().includes(search)));
});
const pageCount = computed(() => Math.ceil(filtered.value.length / pageSize));
const visible = computed(() => filtered.value.slice((index.value - 1) * pageSize, index.value * pageSize));

function release() {
    controller?.abort();
    controller = null;
}

function stop() {
    release();
    progress.value = null;
    notice.value = '已停止读取批注。';
}

async function read() {
    release();
    report.value = null;
    progress.value = 0;
    notice.value = '';
    active.value = '';
    const current = new AbortController();
    controller = current;
    try {
        const result = await scanPdfComments(props.documentPdf, current.signal, done => {
            if (!current.signal.aborted) progress.value = done;
        });
        if (!current.signal.aborted) report.value = result;
    } catch {
        if (!current.signal.aborted) notice.value = '暂时无法读取 PDF 批注。';
    } finally {
        if (controller === current) {
            controller = null;
            progress.value = null;
        }
    }
}

function locate(item) {
    active.value = item.key;
    emit('locate', item);
}

watch(() => props.documentPdf, read, { immediate: true });
watch([query, kind, () => onlyCurrentPage.value ? props.page : 0, report], () => { index.value = 1; });
/** 翻组和筛选后从新清单的首条开始阅读。@author WangYunL */
watch(visible, () => { if (list.value) list.value.scrollTop = 0; }, { flush: 'post' });
onBeforeUnmount(release);
</script>

<style scoped>
/* 列表可独立滚动，PDF 页面始终占用剩余横向空间。@author WangYunL */
.pdf-comment-panel { min-width: 0; padding: 9px; border-inline-end: 1px solid var(--office-line); max-height: min(56dvh, 780px); overflow: auto; display: flex; flex-direction: column; }
.pdf-comment-panel > :not(.pdf-comment-panel__items) { flex-shrink: 0; }
.pdf-comment-panel p { margin: 7px 0; color: var(--office-muted); font-size: 13px; overflow-wrap: anywhere; }
.pdf-comment-panel__head, .pdf-comment-panel__summary, .pdf-comment-panel__pagination, .pdf-comment-panel__entry { display: flex; flex-wrap: wrap; gap: 4px 7px; align-items: center; justify-content: space-between; }
.pdf-comment-panel__filters { display: grid; gap: 6px; margin: 8px 0; }
.pdf-comment-panel__filters > input { min-width: 0; width: 100%; box-sizing: border-box; }
.pdf-comment-panel__filters > div { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.pdf-comment-panel__filters label { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
.pdf-comment-panel__summary { color: var(--office-muted); font-size: 13px; margin-bottom: 6px; }
.pdf-comment-panel__items { min-height: 0; overflow-y: auto; padding: 0; margin: 0; list-style: none; }
.pdf-comment-panel__items li + li { margin-top: 5px; }
.pdf-comment-panel__items button { display: grid; gap: 3px; text-align: left; width: 100%; overflow-wrap: anywhere; }
.pdf-comment-panel__items button:hover { background: var(--office-table-head); }
.pdf-comment-panel__items button[aria-pressed="true"] { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.pdf-comment-panel__entry span, .pdf-comment-panel__items small { color: var(--office-muted); font-size: 12px; }
.pdf-comment-panel__text { white-space: pre-wrap; }
.pdf-comment-panel__pagination { margin-top: 8px; }
.pdf-comment-panel button, .pdf-comment-panel input, .pdf-comment-panel select {
    padding: 5px 7px; border-radius: 6px; border: 1px solid var(--office-line);
    color: var(--office-ink); background: var(--office-surface); font: inherit;
}
.pdf-comment-panel button:disabled { opacity: .5; }
@media (max-width: 640px) {
    .pdf-comment-panel { max-height: 35dvh; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
    .pdf-comment-panel__items { min-height: 60px; }
}
</style>
