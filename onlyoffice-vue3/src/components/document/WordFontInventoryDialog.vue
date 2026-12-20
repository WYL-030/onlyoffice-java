<template>
    <ElDialog v-model="visible" title="Word 字体清单" width="min(800px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="word-font-source">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取 Word 字体声明…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="replacement">
            <form class="word-font-controls" @submit.prevent="previewReplacement">
                <span>原字体 <strong>{{ replacement.name }}</strong></span>
                <label>替换为 <input v-model.trim="targetFont" maxlength="250" :disabled="saving" @input="resetPreview"></label>
                <ElButton native-type="submit" :loading="previewing" :disabled="!canPreview">预览替换</ElButton>
            </form>
            <p class="form-help">修改正文、页眉页脚、脚注尾注及样式里的可替换声明。主题、编号及符号设置继续沿用原稿。</p>
            <template v-if="replacementPreview">
                <p role="status">可替换 {{ replacementPreview.matched }} 处 · 主题覆盖 {{ replacementPreview.themeOverrides }} 处</p>
                <p v-if="replacementPreview.matched" class="form-help">{{ sourceLabel(replacementPreview) }}</p>
            </template>
        </template>
        <template v-else-if="report">
            <p class="form-help">字体名称与主题引用分开统计。最终使用的字体由样式继承、主题及文档服务的字体环境决定。</p>
            <div class="word-font-controls">
                <label>查找字体 <input v-model.trim="query" type="search" maxlength="100" @input="page = 1"></label>
                <label>声明来源 <select v-model="sourceFilter" @change="page = 1">
                    <option value="">全部</option>
                    <option v-for="(label, key) in sources" :key="key" :value="key">{{ label }}</option>
                </select></label>
                <label>类型 <select v-model="kind" @change="page = 1">
                    <option value="">全部</option><option value="font">字体名称</option><option value="theme">主题引用</option>
                </select></label>
            </div>
            <p role="status" class="form-help">吻合 {{ filtered.length }} / {{ report.length }} 项声明名称或引用</p>
            <p v-if="!filtered.length" class="form-help">没有符合条件的字体声明。</p>
            <div v-else class="word-font-table" role="region" aria-label="Word 字体声明列表" tabindex="0">
                <table>
                    <thead><tr><th scope="col">名称</th><th scope="col">类型</th><th scope="col">来源与次数</th>
                        <th scope="col">嵌入声明</th><th scope="col">操作</th></tr></thead>
                    <tbody><tr v-for="entry in rows" :key="entry.name + '/' + entry.themeReference">
                        <th scope="row">{{ entry.name }}</th><td>{{ entry.themeReference ? '主题引用' : '字体名称' }}</td>
                        <td>{{ sourceLabel(entry) }}</td><td>{{ entry.embedded ? '有' : '—' }}</td>
                        <td><ElButton v-if="canReplace(entry)" link :aria-label="'替换字体 ' + entry.name"
                            @click="startReplacement(entry)">替换</ElButton></td>
                    </tr></tbody>
                </table>
            </div>
            <div v-if="pageCount > 1" class="word-font-controls">
                <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                <span>第 {{ page }} / {{ pageCount }} 页</span>
                <ElButton :disabled="page === pageCount" @click="page++">下一页</ElButton>
            </div>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="replacement" :disabled="saving" @click="endReplacement">返回字体清单</ElButton>
            <ElButton v-if="replacementPreview?.matched" type="primary" :loading="saving" :disabled="saving" @click="downloadReplacement">
                下载字体替换副本
            </ElButton>
            <ElButton v-if="error && !replacement" :disabled="loading" @click="load">重新读取</ElButton>
            <ElButton v-if="!replacement && filtered.length" @click="download">导出当前字体 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 显示文档里的字体声明，不以清单推断字体部署状态。@author WangYunL */
const sources = { BODY: '正文', HEADER_FOOTER: '页眉页脚', NOTES: '脚注尾注', STYLES: '样式和默认设置',
    NUMBERING: '编号', FONT_TABLE: '字体表', THEME: '主题' };
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const loading = ref(false);
const previewing = ref(false);
const saving = ref(false);
const error = ref('');
const notice = ref('');
const replacement = shallowRef(null);
const replacementPreview = shallowRef(null);
const targetFont = ref('');
const query = ref('');
const sourceFilter = ref('');
const kind = ref('');
const page = ref(1);
const pageSize = 12;
const searchText = computed(() => query.value.normalize('NFKC').toLocaleLowerCase());
const filtered = computed(() => (report.value ?? []).filter(entry =>
    entry.name.normalize('NFKC').toLocaleLowerCase().includes(searchText.value)
    && (!sourceFilter.value || entry.sources[sourceFilter.value])
    && (!kind.value || entry.themeReference === (kind.value === 'theme'))));
const pageCount = computed(() => Math.ceil(filtered.value.length / pageSize));
const rows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const canPreview = computed(() => replacement.value && targetFont.value && !saving.value && !previewing.value
    && targetFont.value.toLocaleLowerCase() !== replacement.value.name.toLocaleLowerCase());
let operation;

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    previewing.value = false;
    saving.value = false;
}

function show(source) {
    endReplacement();
    file.value = source;
    query.value = '';
    sourceFilter.value = '';
    kind.value = '';
    visible.value = true;
    void load();
}

function canReplace(entry) {
    return !entry.themeReference && ['BODY', 'HEADER_FOOTER', 'NOTES', 'STYLES'].some(key => entry.sources[key]);
}

/** 字体替换预览与附件请求共用已确认的字体组合和保存版本。@author WangYunL */
function startReplacement(entry) {
    resetPreview();
    replacement.value = entry;
    targetFont.value = '';
}

function resetPreview() {
    cancel();
    replacementPreview.value = null;
    error.value = '';
    notice.value = '';
}

function endReplacement() {
    resetPreview();
    replacement.value = null;
}

function endpoint(action) {
    return 'documents/' + encode(file.value.id) + '/word-outline/fonts/replacement-' + action;
}

async function previewReplacement() {
    if (!canPreview.value) return;
    resetPreview();
    const current = new AbortController();
    const plan = { from: replacement.value.name, to: targetFont.value };
    operation = current;
    previewing.value = true;
    try {
        const result = await request(endpoint('preview'), { method: 'POST', json: plan, signal: current.signal });
        if (!current.signal.aborted) replacementPreview.value = { ...result, plan };
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法预览字体替换。');
    } finally {
        if (operation === current) previewing.value = false;
    }
}

async function downloadReplacement() {
    if (!replacementPreview.value?.matched || saving.value) return;
    const current = new AbortController();
    const { revision, plan } = replacementPreview.value;
    operation = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        await downloadAttachment(endpoint('copy'), 'Word-字体替换副本.docx', current.signal,
            { method: 'POST', json: { ...plan, revision } });
        if (!current.signal.aborted) notice.value = '字体替换副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            if (failure?.status === 409) replacementPreview.value = null;
            error.value = message(failure, '暂时无法生成字体替换副本。');
        }
    } finally {
        if (operation === current) saving.value = false;
    }
}

async function load() {
    cancel();
    error.value = '';
    report.value = null;
    page.value = 1;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const data = await request('documents/' + encode(file.value.id) + '/word-outline/fonts', { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取 Word 字体声明。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

function sourceLabel(entry) {
    return Object.entries(entry.sources).map(([key, count]) => sources[key] + ' ' + count).join('、');
}

function download() {
    const keys = Object.keys(sources);
    const headings = ['名称', '类型', '声明次数', ...keys.map(key => sources[key]), '嵌入声明'];
    const data = filtered.value.map(entry => [entry.name, entry.themeReference ? '主题引用' : '字体名称', entry.declarations,
        ...keys.map(key => entry.sources[key] ?? 0), entry.embedded ? '有' : '无']);
    const csv = encodeComparisonCsv([headings, ...data]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(file.value.name, '-字体清单.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.word-font-source { overflow-wrap: anywhere; }
.word-font-controls { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; margin-bottom: 8px; }
.word-font-controls :is(input, select) { max-width: 155px; padding: 5px 6px; border-radius: 6px; border: 1px solid var(--office-line);
    background: var(--office-surface); color: var(--office-ink); }
.word-font-table { max-height: 45dvh; overflow: auto; margin-bottom: 8px; }
.word-font-table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.word-font-table th, .word-font-table td { padding: 6px; overflow-wrap: anywhere; text-align: start; border-bottom: 1px solid var(--office-line); }
.word-font-table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.word-font-table :is(th:nth-child(2), th:nth-child(4), th:nth-child(5)) { width: 13%; }
.word-font-table th:nth-child(3) { width: 32%; }
</style>
