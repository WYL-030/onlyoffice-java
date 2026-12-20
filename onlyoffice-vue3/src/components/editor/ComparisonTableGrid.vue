<template>
    <section class="table-detail" :aria-label="label">
        <header class="table-detail__heading">
            <strong>{{ label }}</strong>
            <span>{{ name }}</span>
            <small v-if="grid">表格 {{ grid.number }} · {{ grid.rows }} 行 × {{ grid.columns }} 列</small>
            <small v-if="grid?.focus" class="table-detail__focus" :class="{ 'is-reference': grid.focus.reference }">
                {{ grid.focus.reference ? '参照单元格' : '变动单元格' }} · 第 {{ grid.focus.row }} 行，第 {{ grid.focus.column }} 列
            </small>
        </header>
        <div v-if="grid?.focus && textContext" class="table-detail__context" aria-label="所在段落的改动前后文">
            <span>{{ textContext.leadingClipped ? '…' : '' }}{{ textContext.leading }}</span><mark v-if="textContext.changed">{{ textContext.changed }}{{ textContext.changedClipped ? '…' : '' }}</mark><span>{{ textContext.trailing }}{{ textContext.trailingClipped ? '…' : '' }}</span>
        </div>
        <div v-if="grid && rows.length && columns.length" class="table-detail__scroll" tabindex="0" :aria-label="`${label}表格网格`">
            <table class="table-detail__grid">
                <thead><tr>
                    <th scope="col" class="table-detail__row-index">行/列</th>
                    <th v-for="column in columns" :key="column" scope="col">{{ column }}</th>
                </tr></thead>
                <tbody><tr v-for="row in rows" :key="row.number" :class="{ 'is-changed': changedRows.has(row.number) }">
                    <th scope="row" class="table-detail__row-index">{{ row.number }}</th>
                    <td v-for="cell in row.cells" :key="cell.column" :rowspan="cell.height" :colspan="cell.width"
                        :class="{ 'is-changed': cell.changed, 'is-reference': cell.reference, 'is-focus': cell.selected,
                            'is-merged': cell.rowSpan > 1 || cell.columnSpan > 1, 'is-empty': cell.empty,
                            'is-search-hit': matched && cell.sourceRow === matched.row && cell.sourceColumn === matched.column }">
                        <span v-if="cell.text" class="table-detail__text">{{ cell.text }}</span>
                        <small v-if="cell.rowSpan > 1 || cell.columnSpan > 1" class="table-detail__span">
                            {{ spanText(cell) }}
                        </small>
                    </td>
                </tr></tbody>
            </table>
        </div>
        <p v-else class="table-detail__empty">{{ grid ? '此表格没有可显示的网格。' : (textMode ? '该侧没有可定位的对应单元格。' : '该侧没有对应表格。') }}</p>
        <nav v-if="grid && (grid.rows > rowPageSize || grid.columns > columnPageSize)" class="table-detail__paging" :aria-label="`${label}表格分页`">
            <div v-if="grid.rows > rowPageSize">
                <button type="button" :disabled="busy || grid.firstRow <= 1" @click="emit('page', { row: Math.max(1, grid.firstRow - rowPageSize) })">前几行</button>
                <span>第 {{ grid.firstRow }}–{{ grid.lastRow }} 行</span>
                <button type="button" :disabled="busy || grid.lastRow >= grid.rows" @click="emit('page', { row: grid.lastRow + 1 })">后几行</button>
            </div>
            <div v-if="grid.columns > columnPageSize">
                <button type="button" :disabled="busy || grid.firstColumn <= 1" @click="emit('page', { column: Math.max(1, grid.firstColumn - columnPageSize) })">前几列</button>
                <span>第 {{ grid.firstColumn }}–{{ grid.lastColumn }} 列</span>
                <button type="button" :disabled="busy || grid.lastColumn >= grid.columns" @click="emit('page', { column: grid.lastColumn + 1 })">后几列</button>
            </div>
            <button v-if="grid.focus && !focusVisible" type="button" :disabled="busy" @click="emit('page', { focus: true })">返回定位单元格</button>
        </nav>
    </section>
</template>

<script setup>
import { computed } from 'vue';

/** 按网格编号补齐行首留白，使用真实 colspan 和 rowspan 表现合并。@author WangYunL */
const props = defineProps({
    label: { type: String, required: true },
    name: { type: String, required: true },
    grid: Object,
    matched: Object,
    textMode: Boolean,
    textContext: Object,
    busy: Boolean
});
const emit = defineEmits(['page']);
const rowPageSize = 12;
const columnPageSize = 10;
const changedRows = computed(() => new Set(props.grid?.changedRows || []));
// 用当前焦点判断是否可返回，其他高亮格可能位于当前这一页。@author WangYunL
const focusVisible = computed(() => props.grid?.cells.some(cell => cell.selected ?? (cell.changed || cell.reference)));

const columns = computed(() => {
    const grid = props.grid;
    return grid ? Array.from({ length: Math.max(0, grid.lastColumn - grid.firstColumn + 1) }, (_, i) => grid.firstColumn + i) : [];
});

const rows = computed(() => {
    const grid = props.grid;
    if (!grid || !columns.value.length) return [];
    const rowCount = Math.max(0, grid.lastRow - grid.firstRow + 1);
    const slots = Array.from({ length: rowCount }, () => Array(columns.value.length).fill(null));
    for (const cell of grid.cells) {
        const firstRow = cell.row - grid.firstRow;
        const firstColumn = cell.column - grid.firstColumn;
        for (let y = 0; y < cell.height; y++) {
            for (let x = 0; x < cell.width; x++) {
                slots[firstRow + y][firstColumn + x] = y === 0 && x === 0 ? cell : false;
            }
        }
    }
    return slots.map((cells, number) => ({
        number: grid.firstRow + number,
        cells: cells.map((cell, index) => cell ?? { column: columns.value[index], empty: true }).filter(cell => cell !== false)
    }));
});

function spanText(cell) {
    const size = [cell.rowSpan > 1 ? `跨 ${cell.rowSpan} 行` : '', cell.columnSpan > 1 ? `跨 ${cell.columnSpan} 列` : '']
        .filter(Boolean).join(' · ');
    return cell.row === cell.sourceRow && cell.column === cell.sourceColumn
        ? size : `起于第 ${cell.sourceRow} 行第 ${cell.sourceColumn} 列 · ${size}`;
}
</script>

<style scoped>
/* 表格各自滚动并保留行列编号，结构变化通过颜色和明确尺寸显示。@author WangYunL */
.table-detail { min-width: 0; border: 1px solid var(--office-line); border-radius: 8px; overflow: hidden; }
.table-detail__heading { display: grid; padding: 8px 10px; gap: 2px; overflow-wrap: anywhere; }
.table-detail__heading small, .table-detail__empty { color: var(--office-muted); }
.table-detail__heading .table-detail__focus { color: var(--table-change-ink); font-weight: 600; }
.table-detail__heading .table-detail__focus.is-reference { color: var(--office-accent); }
.table-detail__context { padding: 6px 10px; border-top: 1px solid var(--office-line); overflow-wrap: anywhere; white-space: pre-wrap; max-height: 8rem; overflow: auto; }
.table-detail__context mark { color: var(--table-change-ink); font-weight: 600; background: color-mix(in srgb, var(--table-change-ink) 13%, var(--office-surface)); }
.table-detail__scroll { max-height: 46vh; overflow: auto; border-top: 1px solid var(--office-line); }
.table-detail__grid { width: 100%; border-collapse: separate; border-spacing: 0; font-size: 13px; }
.table-detail__grid :is(th, td) { padding: 6px 8px; border: 0 solid var(--office-line); border-width: 0 1px 1px 0; text-align: start; }
.table-detail__grid th { background: var(--office-table-head); color: var(--office-muted); font-weight: 500; }
.table-detail__grid thead th { position: sticky; top: 0; z-index: 1; }
.table-detail__grid th.table-detail__row-index { min-width: 42px; }
.table-detail__grid td { min-width: 72px; background: var(--office-surface); vertical-align: top; }
.table-detail__grid td.is-empty { background: var(--office-table-head); }
.table-detail__grid .is-changed > :is(td, th), .table-detail__grid td.is-changed {
    background: color-mix(in srgb, var(--table-change-ink) 13%, var(--office-surface)); color: var(--table-change-ink);
}
.table-detail__grid td.is-reference { background: var(--office-accent-soft); box-shadow: inset 0 0 0 1px var(--office-accent); }
.table-detail__grid td.is-focus { outline: 2px solid currentColor; outline-offset: -2px; }
.table-detail__grid td.is-reference.is-focus { outline-color: var(--office-accent); }
.table-detail__grid td.is-search-hit { outline: 2px solid var(--office-accent); outline-offset: -2px; }
.table-detail__text { overflow-wrap: anywhere; }
.table-detail__span { display: block; color: var(--office-muted); }
.table-detail__paging { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; padding: 7px 8px; color: var(--office-muted); font-size: 12px; }
.table-detail__paging div { display: flex; align-items: center; gap: 6px; }
.table-detail__paging button { padding: 3px 6px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); }
.table-detail__paging button:disabled { opacity: .45; }
.table-detail__paging button:focus-visible { outline: 2px solid var(--office-accent); }
.table-detail__empty { margin: 0; padding: 14px 10px; border-top: 1px solid var(--office-line); }
</style>
