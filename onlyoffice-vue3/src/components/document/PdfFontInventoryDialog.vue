<template>
    <ElDialog v-model="visible" title="PDF 字体清单" class="document-dialog" width="min(830px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="pdf-fonts__filename">{{ file.name }}</p>
        <p v-if="loading" role="status">正在检查 PDF 字体资源…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <div class="pdf-fonts__filters">
                <label>搜索字体 <input v-model.trim="query" type="search" maxlength="160" placeholder="名称或类型"></label>
                <label>物理页 <input v-model.number="page" type="number" min="1" :max="report.checkedPages" placeholder="全部"></label>
                <label>状态
                    <select v-model="filter" aria-label="PDF 字体状态">
                        <option value="">全部</option>
                        <option value="embedded">已嵌入</option><option value="external">未嵌入</option>
                        <option value="inline">字形内置</option><option value="unicode">未声明 Unicode 映射</option>
                    </select>
                </label>
                <ElButton :disabled="!matches.length" @click="download">导出字体清单 CSV</ElButton>
            </div>
            <p class="form-help" role="status">显示 {{ matches.length }} / {{ report.entries.length }} 项 · 扫描至第 {{ report.checkedPages }} / {{ report.pages }} 页</p>
            <p class="form-help">检查页面资源及其表单对象中的字体声明。默认字体和替换效果取决于阅读环境。</p>
            <p v-if="report.truncated || report.unreadable" class="form-help">本次清单可能不完整。<span
                v-if="report.unreadable">有 {{ report.unreadable }} 条字体引用无法读取。</span></p>
            <p v-if="!matches.length" class="form-help">没有符合当前条件的字体资源。</p>
            <div v-else class="pdf-fonts__table" tabindex="0" role="region" aria-label="PDF 字体资源清单">
                <table>
                    <thead><tr><th scope="col">字体</th><th scope="col">类型</th><th scope="col">嵌入状态</th>
                        <th scope="col">子集</th><th scope="col">Unicode 映射</th><th scope="col">关联页</th></tr></thead>
                    <tbody><tr v-for="entry in matches" :key="entry.number">
                        <th scope="row">{{ entry.name }}</th><td>{{ entry.type }}</td><td>{{ status(entry) }}</td>
                        <td>{{ entry.subset ? '是' : '否' }}</td><td>{{ entry.unicode ? '已声明' : '未声明' }}</td>
                        <td>{{ pageRange(entry) }}</td>
                    </tr></tbody>
                </table>
            </div>
        </template>
        <template #footer>
            <ElButton v-if="error" :disabled="loading" @click="load">重新检查</ElButton>
            <ElButton @click="close">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { compactPdfPageRange } from '@/utils/pdfPageRanges.js';

/** 每次检查使用当前阅读器打开时的保存版本，筛选和导出共用响应。@author WangYunL */
const props = defineProps({ copySource: { type: Object, required: true } });
const visible = ref(false);
const loading = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const query = ref('');
const page = ref('');
const filter = ref('');
const error = ref('');
let operation;

const filters = {
    embedded: entry => entry.embedded,
    external: entry => !entry.embedded && !entry.inlineGlyphs,
    inline: entry => entry.inlineGlyphs,
    unicode: entry => !entry.unicode
};
const matches = computed(() => {
    const term = query.value.toLocaleLowerCase();
    return (report.value?.entries ?? []).filter(entry => (!filter.value || filters[filter.value](entry))
        && (page.value === '' || entry.pages.includes(page.value))
        && [entry.name, entry.type].some(text => text.toLocaleLowerCase().includes(term)));
});

function show() {
    file.value = { ...props.copySource };
    query.value = '';
    page.value = '';
    filter.value = '';
    visible.value = true;
    void load();
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
}

async function load() {
    cancel();
    report.value = null;
    error.value = '';
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const params = new URLSearchParams({ sourceUpdatedAt: file.value.updatedAt });
        const value = await request('pdf-font-inspection/' + encode(file.value.id) + '?' + params, { signal: current.signal });
        if (!current.signal.aborted) report.value = value;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法检查 PDF 字体。');
    } finally {
        if (current === operation) loading.value = false;
    }
}

function status(entry) {
    if (entry.embedded) return '已嵌入';
    return entry.inlineGlyphs ? '字形内置' : '未嵌入';
}

function pageRange(entry) {
    return compactPdfPageRange(entry.pages);
}

function download() {
    const rows = matches.value.map(entry => [entry.number, entry.name, entry.type, status(entry),
        entry.subset ? '是' : '否', entry.unicode ? '已声明' : '未声明', pageRange(entry)]);
    const csv = encodeComparisonCsv([['编号', '字体', '类型', '嵌入状态', '子集', 'Unicode 映射', '关联页'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(file.value.name, '-字体清单.csv'));
}

function close() {
    cancel();
    visible.value = false;
}

onBeforeUnmount(cancel);
defineExpose({ show, close });
</script>

<style scoped>
.pdf-fonts__filename { overflow-wrap: anywhere; }
.pdf-fonts__filters { display: flex; flex-wrap: wrap; gap: 7px 10px; align-items: center; }
.pdf-fonts__filters :is(input, select) { max-width: 155px; padding: 5px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: inherit; }
.pdf-fonts__filters input[type='number'] { width: 5em; }
.pdf-fonts__table { max-height: 45dvh; overflow: auto; }
.pdf-fonts__table table { table-layout: fixed; min-width: 520px; width: 100%; border-collapse: separate; border-spacing: 0; }
.pdf-fonts__table :is(th, td) { padding: 7px; border-bottom: 1px solid var(--office-line); text-align: start; overflow-wrap: anywhere; }
.pdf-fonts__table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.pdf-fonts__table th:first-child { width: 29%; }
</style>
