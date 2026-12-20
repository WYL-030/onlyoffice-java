<template>
    <ElDialog v-model="visible" title="PPTX 字体清单" class="document-dialog" width="min(830px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="font-inventory__filename">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取已保存的字体声明…</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <template v-if="report">
            <div class="font-inventory__filters">
                <label>搜索字体 <input v-model.trim="query" type="search" maxlength="160"></label>
                <label>幻灯片
                    <select v-model.number="page" aria-label="字体声明所在幻灯片">
                        <option :value="0">全部幻灯片</option>
                        <option v-for="number in report.pages" :key="number" :value="number">第 {{ number }} 张</option>
                    </select>
                </label>
                <label>状态
                    <select v-model="state" aria-label="字体声明状态">
                        <option value="">全部声明</option><option value="unresolved">主题别名待核对</option>
                        <option value="embedded">列入嵌入清单</option>
                    </select>
                </label>
                <ElButton :disabled="!matches.length" @click="download">导出字体清单 CSV</ElButton>
            </div>
            <p class="form-help" role="status">显示 {{ matches.length }} / {{ report.entries.length }} 项 · 来自 {{ report.pages }} 张幻灯片</p>
            <p class="form-help">显示文件中保存的字体声明。最终显示效果取决于阅读器环境和字体替换规则。</p>
            <p v-if="report.truncated" class="form-help">仅显示前 {{ report.entries.length }} 项不同声明。</p>
            <p v-if="!matches.length" class="form-help">没有符合当前条件的字体声明。</p>
            <div v-else class="font-inventory__table" tabindex="0" role="region" aria-label="字体清单">
                <table>
                    <thead><tr><th scope="col">字体或别名</th><th scope="col">状态</th><th scope="col">来源</th><th scope="col">关联页</th></tr></thead>
                    <tbody>
                        <tr v-for="entry in matches" :key="entry.name + entry.unresolved">
                            <th scope="row">{{ entry.name }}<small v-if="entry.aliases.length && !entry.unresolved">{{ entry.aliases.join('、') }}</small></th>
                            <td>{{ status(entry) }}</td><td>{{ entry.scopes.join('、') }}</td><td>{{ pageRange(entry) || '—' }}</td>
                        </tr>
                    </tbody>
                </table>
            </div>
        </template>
        <template #footer>
            <ElButton v-if="error" :disabled="loading" @click="load">重新检查</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { compactPdfPageRange } from '@/utils/pdfPageRanges.js';

/** 从保存的 PPTX 读取字体声明，使用同一结果筛选和导出。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const query = ref('');
const page = ref(0);
const state = ref('');
const error = ref('');
const loading = ref(false);
let operation;

const matches = computed(() => {
    const key = query.value.toLocaleLowerCase();
    return (report.value?.entries ?? []).filter(entry => (!state.value || entry[state.value])
        && (!page.value || entry.pages.includes(page.value))
        && [entry.name, ...entry.aliases].some(name => name.toLocaleLowerCase().includes(key)));
});

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
}

function show(document) {
    file.value = document;
    state.value = '';
    query.value = '';
    page.value = 0;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    report.value = null;
    error.value = '';
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const result = await request('onlyoffice/conversion/' + encode(file.value.id) + '/presentation-fonts', { signal: current.signal });
        if (!current.signal.aborted) report.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法读取演示文稿的字体声明。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

function status(entry) {
    if (entry.unresolved) return '主题别名待核对';
    return entry.embedded ? '列入嵌入清单' : '已声明';
}

function pageRange(entry) {
    return compactPdfPageRange(entry.pages);
}

function download() {
    const rows = matches.value.map(entry => [entry.name, status(entry), entry.aliases.join('、'), entry.scopes.join('、'), pageRange(entry)]);
    const csv = encodeComparisonCsv([['字体或别名', '状态', '主题别名', '声明来源', '关联页'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(file.value.name, '-字体清单.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.font-inventory__filename { overflow-wrap: anywhere; }
.font-inventory__filters { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 10px; }
.font-inventory__filters :is(input, select) { max-width: 160px; padding: 5px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: inherit; }
.font-inventory__table { overflow: auto; max-height: 46dvh; }
.font-inventory__table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.font-inventory__table :is(th, td) { padding: 7px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; text-align: start; }
.font-inventory__table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.font-inventory__table small { display: block; color: var(--office-muted); }
</style>
