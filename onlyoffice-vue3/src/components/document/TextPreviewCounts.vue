<template>
    <section class="text-counts" aria-label="字数统计">
        <div class="text-counts__bar">
            <strong>字数统计</strong>
            <span role="status">{{ part ? '已统计选中文字' : '在下方原文中拖选文字，可同时查看选区统计。' }}</span>
            <button type="button" @mousedown.prevent @click="download">下载统计 CSV</button>
        </div>
        <div class="text-counts__table">
            <table>
                <thead>
                    <tr><th scope="col">范围</th><th v-for="[key, label] in metrics" :key="key" scope="col">{{ label }}</th></tr>
                </thead>
                <tbody>
                    <tr><th scope="row">全文</th><td v-for="[key] in metrics" :key="key">{{ full[key] }}</td></tr>
                    <tr><th scope="row">选区</th><td v-for="[key] in metrics" :key="key">{{ part?.[key] ?? '—' }}</td></tr>
                </tbody>
            </table>
        </div>
        <p>每个汉字计 1 字，其他连续字母或数字计 1 个词。字符数不计换行符，行数包含空行。</p>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, shallowRef, watch } from 'vue';
import { textPreviewCounts } from '@/utils/textPreviewCounts.js';
import { encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { saveDownload } from '@/utils/attachmentDownload.js';

/** 只接受当前原文内部的选区，查找高亮节点不影响原始文本统计。@author WangYunL 2026-12-20 */
const props = defineProps({ content: { type: String, required: true }, viewport: { type: Object, required: true } });
const metrics = [
    ['words', '字数'], ['hanCharacters', '汉字'], ['otherWords', '其他词组'],
    ['characters', '字符（含空白）'], ['nonWhitespace', '字符（不含空白）'], ['lines', '行数']
];
const full = computed(() => textPreviewCounts(props.content));
const part = shallowRef(null);
let timer;

/**
 * 读取跨高亮节点的实际 DOM 文字，忽略工具栏、其他页面和跨界选区。
 * @returns {void} 更新当前选区指标。
 * @author WangYunL 2026-12-20
 */
function update() {
    window.clearTimeout(timer);
    const selection = window.getSelection();
    const range = selection?.rangeCount === 1 && !selection.isCollapsed ? selection.getRangeAt(0) : null;
    const text = range && props.viewport.contains(range.commonAncestorContainer) ? range.toString() : '';
    part.value = text ? textPreviewCounts(text) : null;
}

/**
 * 拖动时合并连续事件，避免每次移动都扫描长选区。
 * @returns {void} 安排下一次统计。
 * @author WangYunL 2026-12-20
 */
function schedule() {
    window.clearTimeout(timer);
    timer = window.setTimeout(update, 100);
}

/**
 * 导出前同步选区，仅写入统计值，不写入原文或所选片段。
 * @returns {void} 发起本机 CSV 下载。
 * @author WangYunL 2026-12-20
 */
function download() {
    update();
    const rows = [['范围', ...metrics.map(([, label]) => label)], ['全文', ...metrics.map(([key]) => full.value[key])]];
    if (part.value) rows.push(['选区', ...metrics.map(([key]) => part.value[key])]);
    saveDownload(new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' }), '原文字数统计.csv');
}

watch(() => props.content, update, { flush: 'post' });
onMounted(() => {
    update();
    document.addEventListener('selectionchange', schedule);
});
onBeforeUnmount(() => {
    document.removeEventListener('selectionchange', schedule);
    window.clearTimeout(timer);
});
</script>

<style scoped>
/* 窄屏只滚动统计表，原文和工具栏保持当前宽度。@author WangYunL 2026-12-20 */
.text-counts { display: grid; grid-template-columns: minmax(0, 1fr); gap: 9px; margin-bottom: 10px; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.text-counts__bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.text-counts__bar button { margin-inline-start: auto; border: 0; background: transparent; color: var(--office-accent); }
.text-counts__table { overflow: auto; }
.text-counts table { width: 100%; border-collapse: collapse; white-space: nowrap; font-variant-numeric: tabular-nums; }
.text-counts :is(th, td) { padding: 6px 9px; text-align: right; }
.text-counts tr > :first-child { position: sticky; left: 0; text-align: left; background: var(--office-surface); }
.text-counts thead tr > * { background: var(--office-table-head); font-weight: 500; }
.text-counts tbody tr + tr { border-top: 1px solid var(--office-line); }
.text-counts p, .text-counts__bar span { margin: 0; font-size: 13px; color: var(--office-muted); }
</style>
