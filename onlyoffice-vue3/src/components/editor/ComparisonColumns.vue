<template>
    <div class="columns-view">
        <div class="columns-tools">
            <p>此视图对照正文和表格文字。查看图片和页面版式可切换「原位标记」。</p>
            <div v-if="pageCount > 1" class="columns-pages" role="group" aria-label="对照分页">
                <button type="button" :disabled="page === 0" @click="changePage(-1)">上一页</button>
                <span aria-live="polite">{{ page + 1 }} / {{ pageCount }}</span>
                <button type="button" :disabled="page + 1 === pageCount" @click="changePage(1)">下一页</button>
            </div>
        </div>
        <div ref="scrollArea" class="columns-scroll" tabindex="0" role="region" aria-label="原稿和新版文字对照">
            <table class="compare-grid" aria-label="原稿和新版逐行对照">
                <thead><tr>
                    <th v-for="side in sides" :key="side.key" scope="col" :class="'head-' + side.key">
                        <span class="columns-label">{{ side.label }}</span>
                        <span class="columns-name">{{ comparison[side.key + 'Name'] }}</span>
                        <span class="columns-legend">{{ side.mark }}</span>
                    </th>
                </tr></thead>
                <tbody>
                    <tr v-for="(row, index) in visibleRows" :key="page * pageSize + index">
                        <td v-for="side in sides" :key="side.key" :class="{ 'empty-side': !row[side.key].length }">
                            <component :is="part.changed ? side.markup : 'span'" v-for="(part, i) in row[side.key]" :key="i">{{ part.text }}</component>
                        </td>
                    </tr>
                </tbody>
            </table>
            <p v-if="!rows.length" class="columns-empty">没有可对照的文字，可切换「原位标记」查看文档。</p>
        </div>
    </div>
</template>

<script setup>
import { computed, ref } from 'vue';

/** 比较结果按行共享高度和滚动位置，大文档分段呈现以控制页面节点数。@author WangYunL */
const props = defineProps({
    rows: { type: Array, required: true },
    comparison: { type: Object, required: true }
});
const sides = [
    { key: 'original', label: '原稿', mark: '删除', markup: 'del' },
    { key: 'revised', label: '新版', mark: '新增', markup: 'ins' }
];
const pageSize = 150;
const page = ref(0);
const scrollArea = ref(null);
const pageCount = computed(() => Math.ceil(props.rows.length / pageSize));
const visibleRows = computed(() => props.rows.slice(page.value * pageSize, (page.value + 1) * pageSize));

function changePage(offset) {
    page.value += offset;
    scrollArea.value.scrollTop = 0;
}
</script>

<style scoped>
/* 表头与正文共享列宽，窄屏仅在表格内部横向滚动。@author WangYunL */
.columns-view { display: flex; flex-direction: column; min-width: 0; min-height: 0; }
.columns-tools { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 6px 16px; padding: 8px 18px; background: var(--office-page); border-bottom: 1px solid var(--office-line); color: var(--office-muted); font-size: 13px; }
.columns-tools p { margin: 0; }
.columns-pages { display: flex; align-items: center; gap: 10px; }
.columns-pages button { background: var(--office-surface); border: 1px solid var(--office-line); border-radius: var(--office-control-radius); padding: 3px 8px; }
.columns-pages button:disabled { opacity: .45; }
.columns-scroll { flex: 1; min-height: 0; overflow: auto; overscroll-behavior: contain; }
.columns-scroll:focus-visible { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.compare-grid { width: 100%; min-width: 26rem; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.compare-grid th, .compare-grid td { width: 50%; text-align: start; border-bottom: 1px solid var(--office-line); }
.compare-grid tr > :first-child { border-inline-end: 1px solid var(--office-line); }
.compare-grid th { position: sticky; top: 0; z-index: 1; padding: 12px clamp(12px, 2.2vw, 36px); background: var(--office-surface); vertical-align: top; font-size: 14px; }
.columns-label { margin-inline-end: 8px; font-weight: 700; }
.columns-name { overflow-wrap: anywhere; font-weight: 500; }
.columns-legend { display: inline-block; margin-inline-start: 10px; font-size: 12px; }
.head-original .columns-legend, .compare-grid del { color: var(--diff-deleted-ink, #963446); text-decoration: line-through; background: var(--diff-deleted-bg, #fff0f1); }
.head-revised .columns-legend, .compare-grid ins { color: var(--diff-added-ink, #106443); text-decoration: underline; text-underline-offset: 3px; background: var(--diff-added-bg, #e6f6ec); }
.columns-legend { padding: 1px 5px; border-radius: 3px; }
.compare-grid td { padding: 12px clamp(12px, 2.2vw, 36px); vertical-align: top; line-height: 1.75; font-size: 15px; white-space: pre-wrap; overflow-wrap: anywhere; tab-size: 4; }
.compare-grid td.empty-side { background: var(--office-page); }
.columns-empty { margin: 24px; color: var(--office-muted); }
:global(.dark .compare-grid) { --diff-deleted-ink: #ffb7c1; --diff-deleted-bg: #532e39; --diff-added-ink: #a6e7c0; --diff-added-bg: #204638; }
@media (max-width: 600px) {
    .columns-tools { padding-inline: 12px; }
    .compare-grid th, .compare-grid td { padding: 10px 12px; }
}
</style>
