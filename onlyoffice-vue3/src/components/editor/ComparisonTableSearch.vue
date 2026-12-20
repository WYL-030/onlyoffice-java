<template>
    <div class="table-search">
        <ElButton :aria-expanded="expanded" :aria-controls="id" @click="toggle">{{ expanded ? '收起表格查找' : '查找表格文字' }}</ElButton>
        <div v-if="expanded" :id="id" class="table-search__result">
            <form class="table-search__form" @submit.prevent="search">
                <label>关键词 <input ref="field" v-model.trim="query" type="search" maxlength="160" /></label>
                <label v-if="sides.length > 1">范围
                    <select v-model="side"><option value="all">两侧表格</option><option value="original">原稿</option><option value="revised">新版</option></select>
                </label>
                <ElButton native-type="submit" :disabled="!query" :loading="loading">查找</ElButton>
            </form>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="result" class="form-help" role="status">
                {{ result.count ? '共 ' + result.count + ' 个命中单元格' : '没有符合关键词的单元格。' }}
                <template v-if="result.count > result.hits.length">，显示前 {{ result.hits.length }} 个</template>
            </p>
            <ol v-if="result?.hits.length" class="table-search__hits">
                <li v-for="hit in result.hits" :key="hit.side + '-' + hit.row + '-' + hit.column">
                    <button type="button" :aria-current="hit === selected ? 'true' : undefined" :disabled="busy" @click="selectHit(hit)">
                        <strong>{{ position(hit) }}</strong>
                        <small>{{ hit.snippet }}</small>
                    </button>
                </li>
            </ol>
            <section v-if="selected" class="table-search__cell" aria-label="命中单元格全文">
                <div>
                    <strong>{{ position(selected) }}</strong>
                    <ElButton link @click="copyCell">复制单元格全文</ElButton>
                </div>
                <textarea ref="cellText" :value="fullText" readonly rows="4" aria-label="单元格完整文本"></textarea>
                <p v-if="copyNotice" class="form-help" role="status">{{ copyNotice }}</p>
            </section>
        </div>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, useId, watch } from 'vue';
import { ElButton } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 按需加载同一快照的整表网格，搜索可超出当前对照分页。@author WangYunL */
const props = defineProps({
    snapshotRequest: { type: Object, required: true }, changeId: { type: String, required: true },
    sides: { type: Array, required: true }, busy: Boolean
});
const emit = defineEmits(['locate', 'clear']);
const id = useId();
const expanded = ref(false);
const field = ref(null);
const query = ref('');
const side = ref('all');
const loading = ref(false);
const error = ref('');
const result = shallowRef(null);
const selected = shallowRef(null);
const cellText = ref(null);
const copyNotice = ref('');
const labels = { original: '原稿', revised: '新版' };
const cached = new Map();
const fullText = computed(() => {
    const hit = selected.value;
    return hit ? cached.get(hit.side)?.[hit.row - 1]?.[hit.column - 1] || '' : '';
});
let operation;

async function toggle() {
    expanded.value = !expanded.value;
    if (!expanded.value) {
        stop();
        clearSelected();
        return;
    }
    await nextTick();
    field.value?.focus();
}

function position(hit) {
    return labels[hit.side] + ' · 第 ' + hit.row + ' 行，第 ' + hit.column + ' 列';
}

function selectHit(hit) {
    selected.value = hit;
    copyNotice.value = '';
    emit('locate', hit);
}

function clearSelected() {
    selected.value = null;
    copyNotice.value = '';
    emit('clear');
}

/** 复制整表缓存中的原始文字，剪贴板不可用时选中同一只读内容。@author WangYunL */
async function copyCell() {
    const current = selected.value;
    copyNotice.value = '';
    try {
        await navigator.clipboard.writeText(fullText.value);
        if (current === selected.value) copyNotice.value = '已复制单元格全文。';
    } catch {
        if (current !== selected.value) return;
        cellText.value?.focus();
        cellText.value?.select();
        copyNotice.value = '已选中单元格全文，可按 Ctrl+C 复制。';
    }
}

function stop() {
    operation?.abort();
    operation = null;
    loading.value = false;
}

async function rowsFor(key, current) {
    if (cached.has(key)) return cached.get(key);
    const rows = await request('onlyoffice/compare/table/export-rows', {
        method: 'POST', signal: current.signal,
        json: { ...props.snapshotRequest, changeId: props.changeId, side: key }
    });
    if (!Array.isArray(rows)) throw new Error('未取得整表内容，请重试。');
    if (!current.signal.aborted) cached.set(key, rows);
    return rows;
}

function findInTables(keys, grids, term) {
    const hits = [];
    let count = 0;
    for (const [index, rows] of grids.entries()) {
        for (const [row, cells] of rows.entries()) {
            for (const [column, text] of cells.entries()) {
                const matched = text.toLowerCase().indexOf(term);
                if (matched < 0) continue;
                count++;
                if (hits.length >= 50) continue;
                const first = Math.max(0, matched - 24);
                const last = Math.min(text.length, matched + term.length + 48);
                const snippet = (first ? '…' : '') + text.slice(first, last) + (last < text.length ? '…' : '');
                hits.push({ side: keys[index], row: row + 1, column: column + 1, snippet });
            }
        }
    }
    return { hits, count };
}

async function search() {
    if (!query.value || loading.value) return;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    error.value = '';
    result.value = null;
    clearSelected();
    const term = query.value.toLowerCase();
    const keys = side.value === 'all' ? props.sides : [side.value];
    try {
        const grids = await Promise.all(keys.map(key => rowsFor(key, current)));
        if (!current.signal.aborted) result.value = findInTables(keys, grids, term);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法查找表格文字。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

watch([query, side], () => {
    stop();
    error.value = '';
    result.value = null;
    clearSelected();
});
onBeforeUnmount(stop);
</script>

<style scoped>
.table-search { display: grid; justify-items: start; gap: 8px; }
.table-search__result { display: grid; gap: 6px; width: 100%; min-width: 0; }
.table-search__form, .table-search__form label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.table-search__form input, .table-search__form select {
    max-width: 180px; padding: 5px 7px; color: inherit; background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px;
}
.table-search__hits { list-style: none; max-height: 155px; overflow: auto; margin: 0; padding: 0; border: 1px solid var(--office-line); }
.table-search__hits button { display: grid; width: 100%; padding: 6px 8px; text-align: left; overflow-wrap: anywhere; }
.table-search__hits li + li { border-top: 1px solid var(--office-line); }
.table-search__hits button[aria-current=true] { background: var(--office-accent-soft); }
.table-search__cell { display: grid; min-width: 0; gap: 5px; }
.table-search__cell > div { display: flex; align-items: center; flex-wrap: wrap; gap: 5px 10px; }
.table-search__cell textarea {
    box-sizing: border-box; width: 100%; min-width: 0; resize: vertical; padding: 6px 8px;
    background: var(--office-surface); color: inherit; border: 1px solid var(--office-line); border-radius: 5px;
}
</style>
