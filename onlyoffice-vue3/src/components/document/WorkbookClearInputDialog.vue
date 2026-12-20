<template>
    <ElDialog v-model="visible" title="清空工作表录入区" width="min(630px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="reset">
        <p v-if="source" class="clear-input-source">{{ source.file.name }}</p>
        <form class="clear-input-form" @submit.prevent="preview">
            <label>工作表 <select v-model.number="sheetIndex" :disabled="stale || downloading" @change="reset">
                <option v-for="(entry, index) in source?.sheets" :key="entry.name" :value="index" :disabled="!entry.worksheet">
                    {{ entry.name }}
                </option>
            </select></label>
            <label>录入范围 <input v-model.trim="range" maxlength="24" placeholder="例如 B2:F200" :disabled="stale || downloading"
                @input="reset"></label>
            <ElButton type="primary" native-type="submit" :loading="loading" :disabled="!range || stale || downloading">预览清空</ElButton>
        </form>
        <p class="form-help">只清除所选范围内可处理的常量。公式、格式、校验规则和批注继续保存在副本中。</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p role="status">范围 {{ report.range }} · 可清除 {{ report.clearable }} 格 · 保留公式及其结果区
                {{ report.formulas }} 格 · 其它不处理 {{ report.unsupported }} 格</p>
            <p v-if="report.examples.length" class="form-help">待清除位置示例：{{ report.examples.join('、') }}</p>
            <p v-else class="form-help">当前范围没有可清除的常量。</p>
            <ElButton v-if="report.clearable" :disabled="stale || downloading" @click="stage">加入清空清单</ElButton>
        </template>
        <template v-if="staged.length">
            <h3 class="clear-input-title">清空清单</h3>
            <p class="form-help" role="status">{{ staged.length }} 个范围 · 可清除 {{ stagedTotal }} 格</p>
            <ul class="clear-input-staged" aria-label="待清空的录入范围">
                <li v-for="(item, index) in staged" :key="item.sheet + '/' + item.range">
                    <span>{{ item.name }} · {{ item.range }} · {{ item.clearable }} 格</span>
                    <ElButton link :disabled="downloading" :aria-label="'移除 ' + item.name + ' ' + item.range"
                        @click="remove(index)">移除</ElButton>
                </li>
            </ul>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="staged.length" type="primary" :loading="downloading" :disabled="stale || downloading || loading"
                @click="download">下载批量清空副本</ElButton>
            <ElButton v-else-if="report?.clearable" type="primary" :loading="downloading" :disabled="stale || downloading"
                @click="download">清除 {{ report.clearable }} 格并下载副本</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { parseWorkbookArea } from '@/utils/workbookComparisonArea.js';

/** 已确认的单区间可直接下载，多区间通过清单写入同一副本。@author WangYunL */
const emit = defineEmits(['stale']);
const visible = ref(false);
const source = shallowRef(null);
const report = shallowRef(null);
const staged = shallowRef([]);
const sheetIndex = ref(0);
const range = ref('');
const loading = ref(false);
const downloading = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
const stagedTotal = computed(() => staged.value.reduce((count, item) => count + item.clearable, 0));
const maxRanges = 20;
const maxCells = 100000;
let operation;

function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
    report.value = null;
    error.value = '';
    notice.value = '';
}

function show(file, sheets, index, revision) {
    reset();
    source.value = { file, sheets, revision };
    staged.value = [];
    sheetIndex.value = index;
    range.value = '';
    stale.value = false;
    visible.value = true;
}

function endpoint(action) {
    return 'documents/' + encode(source.value.file.id) + '/workbook-structure/clear-input-' + action;
}

function options(selectedRange) {
    return { method: 'POST', json: { sheet: sheetIndex.value, revision: source.value.revision, range: selectedRange } };
}

function showFailure(failure, fallback) {
    stale.value = failure?.status === 409;
    error.value = message(failure, fallback);
    if (stale.value) emit('stale');
}

async function preview() {
    if (!range.value || loading.value || downloading.value || stale.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const result = await request(endpoint('preview'), { ...options(range.value), signal: current.signal });
        if (!current.signal.aborted) report.value = { ...result, index: sheetIndex.value };
    } catch (failure) {
        if (!current.signal.aborted) showFailure(failure, '暂时无法检查录入区。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

function intersects(first, second) {
    return first.left <= second.right && first.right >= second.left && first.top <= second.bottom && first.bottom >= second.top;
}

/** 清单数量仅覆盖不重叠的已预览区间，服务端保存时再检查。@author WangYunL */
function stage() {
    const checked = report.value;
    if (!checked?.clearable || downloading.value || stale.value) return;
    error.value = '';
    notice.value = '';
    const area = parseWorkbookArea(checked.range);
    if (!area) return;
    if (staged.value.some(item => item.sheet === checked.index && intersects(item.area, area))) {
        error.value = '该范围与清单中同一工作表的范围重叠。';
        return;
    }
    const cells = (area.right - area.left + 1) * (area.bottom - area.top + 1);
    const total = staged.value.reduce((count, item) => count + item.cells, cells);
    if (staged.value.length >= maxRanges || total > maxCells) {
        error.value = '一次最多可加入 20 个范围，合计最多 100000 个单元格。';
        return;
    }
    staged.value = [...staged.value, {
        sheet: checked.index, name: checked.sheet, range: checked.range, clearable: checked.clearable, area, cells
    }];
    report.value = null;
    range.value = '';
}

function remove(index) {
    staged.value = staged.value.filter((_, position) => position !== index);
    error.value = '';
    notice.value = '';
}

async function download() {
    if ((!staged.value.length && !report.value?.clearable) || stale.value || loading.value || downloading.value) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    error.value = '';
    notice.value = '';
    try {
        const requestOptions = staged.value.length ? { method: 'POST',
            json: { revision: source.value.revision, ranges: staged.value.map(({ sheet, range }) => ({ sheet, range })) }
        } : options(report.value.range);
        await downloadAttachment(endpoint('copy'), '工作表-录入区清空副本.xlsx', current.signal, requestOptions);
        if (!current.signal.aborted) notice.value = '录入区清空副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) showFailure(failure, '暂时无法下载录入区清空副本。');
    } finally {
        if (operation === current) downloading.value = false;
    }
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.clear-input-source { overflow-wrap: anywhere; }
.clear-input-form { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.clear-input-form input { width: min(150px, 46vw); min-height: 32px; padding: 5px 8px;
    border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.clear-input-form select { min-height: 32px; max-width: 180px; padding: 5px 8px; color: var(--office-ink);
    background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
.clear-input-title { margin: 12px 0 0; font-size: inherit; }
.clear-input-staged { margin: 0; padding: 0; list-style: none; max-height: 35dvh; overflow: auto; }
.clear-input-staged li { display: flex; justify-content: space-between; gap: 8px; padding: 4px 0;
    overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
</style>
