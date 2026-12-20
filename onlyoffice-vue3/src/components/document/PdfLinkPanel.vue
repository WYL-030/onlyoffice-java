<template>
    <aside class="pdf-link-panel" aria-label="PDF 链接检查">
        <div class="pdf-link-panel__bar">
            <strong>链接检查</strong>
            <button v-if="progress !== null" type="button" @click="stop">停止读取</button>
            <button v-else-if="!report" type="button" @click="read">重新读取</button>
        </div>
        <p v-if="progress !== null" role="status">已读取 {{ progress }} / {{ documentPdf.numPages }} 页</p>
        <p v-else-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p v-if="report.skipped" role="status">有 {{ report.skipped }} 页读取失败。</p>
            <p v-if="report.truncated" role="status">清单显示前 2,000 条链接。</p>
            <div class="pdf-link-panel__bar">
                <select v-model="kind" aria-label="筛选链接类型">
                    <option value="">全部类型</option>
                    <option v-for="(label, value) in pdfLinkLabels" :key="value" :value="value">{{ label }}</option>
                </select>
                <button type="button" :disabled="!filtered.length" @click="downloadPdfLinks(filtered, fileName, pageLabels)">导出 CSV</button>
            </div>
            <p role="status">匹配 {{ filtered.length }} / {{ report.items.length }} 条</p>
            <p v-if="!filtered.length">没有匹配的链接。</p>
            <ol v-else :key="index + ':' + kind" class="pdf-link-panel__items">
                <li v-for="item in visible" :key="item.ordinal">
                    <strong>{{ pdfLinkLabels[item.type] }}</strong>
                    <span>第 {{ item.page }} 页{{ pageLabels[item.page - 1] ? ' · 标签 ' + pageLabels[item.page - 1] : '' }} · #{{ item.ordinal }}</span>
                    <span v-if="item.targetPage && pageLabels[item.targetPage - 1]">目标标签 {{ pageLabels[item.targetPage - 1] }}</span>
                    <div class="pdf-link-panel__bar">
                        <button type="button" :aria-label="'定位第 ' + item.page + ' 页链接 #' + item.ordinal"
                            @click="emit('locate', item)">定位来源</button>
                        <button v-if="item.targetPage" type="button" @click="emit('target', item.targetPage)">查看第 {{ item.targetPage }} 页</button>
                    </div>
                </li>
            </ol>
            <div v-if="pageCount > 1" class="pdf-link-panel__bar" role="group" aria-label="链接清单分页">
                <button type="button" :disabled="index === 1" @click="index--">上一组</button>
                <span>{{ index }} / {{ pageCount }}</span>
                <button type="button" :disabled="index === pageCount" @click="index++">下一组</button>
            </div>
        </template>
    </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { downloadPdfLinks, pdfLinkLabels, scanPdfLinks } from '@/utils/pdfLinks.js';

/** 在已授权的预览中扫描，切换快照或关闭清单时撤回当前任务。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    fileName: { type: String, required: true },
    pageLabels: { type: Array, default: () => [] }
});
const emit = defineEmits(['locate', 'target']);
const report = shallowRef(null);
const progress = ref(null);
const notice = ref('');
const kind = ref('');
const index = ref(1);
const groupSize = 24;
let controller;

const filtered = computed(() => (report.value?.items || []).filter(item => !kind.value || item.type === kind.value));
const pageCount = computed(() => Math.ceil(filtered.value.length / groupSize));
const visible = computed(() => filtered.value.slice((index.value - 1) * groupSize, index.value * groupSize));

function stop() {
    controller?.abort();
    progress.value = null;
    notice.value = '已停止读取链接。';
}

async function read() {
    controller?.abort();
    const current = new AbortController();
    controller = current;
    report.value = null;
    progress.value = 0;
    notice.value = '';
    try {
        const result = await scanPdfLinks(props.documentPdf, current.signal, number => { progress.value = number; });
        if (!current.signal.aborted) report.value = result;
    } catch {
        if (!current.signal.aborted) notice.value = '暂时无法读取 PDF 链接。';
    } finally {
        if (current === controller) {
            progress.value = null;
            controller = undefined;
        }
    }
}

watch(() => props.documentPdf, read, { immediate: true });
watch([kind, report], () => { index.value = 1; });
onBeforeUnmount(() => controller?.abort());
</script>

<style scoped>
/* 保持页面与清单独立滚动，窄屏将清单放到页面上方。@author WangYunL */
.pdf-link-panel { min-width: 0; max-height: min(56dvh, 780px); overflow: auto; padding: 9px; border-inline-end: 1px solid var(--office-line); }
.pdf-link-panel__bar { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 6px; }
.pdf-link-panel__bar > strong { margin-inline-end: auto; }
.pdf-link-panel__items { display: grid; gap: 4px; list-style: none; margin: 0 0 8px; padding: 0; }
.pdf-link-panel__items li { display: grid; gap: 4px; padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; }
.pdf-link-panel p, .pdf-link-panel__items span { color: var(--office-muted); font-size: 13px; overflow-wrap: anywhere; }
@media (max-width: 640px) {
    .pdf-link-panel { max-height: 35dvh; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
