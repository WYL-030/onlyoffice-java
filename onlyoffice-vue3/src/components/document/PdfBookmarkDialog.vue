<template>
    <ElDialog v-model="visible" title="制作 PDF 书签目录" class="document-dialog"
        width="min(760px, calc(100% - 24px))" append-to-body destroy-on-close @close="release">
        <form class="pdf-bookmark-form" @submit.prevent="download">
            <p v-if="copySource" class="pdf-bookmark-file">{{ copySource.name }} · {{ pages }} 页</p>
            <div class="pdf-bookmark-controls">
                <label>原目录处理
                    <select v-model="mode" aria-label="原目录处理" :disabled="busy">
                        <option value="append">追加到原目录</option>
                        <option value="replace">替换副本目录</option>
                    </select>
                </label>
                <label><input v-model="openPanel" type="checkbox" :disabled="busy"> 打开副本时显示书签栏</label>
            </div>
            <p v-if="mode === 'replace'" class="form-help">副本目录使用下面的清单，原文件保留。</p>
            <div class="pdf-bookmark-controls">
                <ElButton :disabled="busy || rows.length >= maxRows" @click="add">添加书签</ElButton>
                <ElButton :loading="reading" :disabled="saving" @click="importOutline">载入已有内部书签</ElButton>
                <ElButton native-type="button" :disabled="busy" title="用 CSV 替换当前编辑清单" @click="csvField?.click()">载入目录 CSV</ElButton>
                <input ref="csvField" type="file" accept=".csv,text/csv" hidden @change="importCsv">
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <ol class="pdf-bookmark-rows" aria-label="PDF 书签条目">
                <li v-for="(row, index) in rows" :key="row.id" :style="{ '--bookmark-level': row.level - 1 }">
                    <label>标题 <input v-model="row.title" :aria-label="`第 ${index + 1} 条书签标题`" :maxlength="maxTitle" :disabled="busy"></label>
                    <label>页码 <input v-model.trim="row.page" :aria-label="`第 ${index + 1} 条书签页码`" inputmode="numeric"
                        maxlength="8" :disabled="busy"></label>
                    <label>级别
                        <select v-model.number="row.level" :aria-label="`第 ${index + 1} 条书签级别`" :disabled="busy">
                            <option v-for="level in maxLevel" :key="level" :value="level">{{ level }} 级</option>
                        </select>
                    </label>
                    <div class="pdf-bookmark-actions" role="group" :aria-label="`第 ${index + 1} 条书签操作`">
                        <button type="button" class="button button--quiet" :disabled="busy || index === 0" @click="move(index, -1)">上移</button>
                        <button type="button" class="button button--quiet" :disabled="busy || index + 1 === rows.length" @click="move(index, 1)">下移</button>
                        <button type="button" class="button button--quiet" :disabled="busy" @click="rows.splice(index, 1)">移除</button>
                    </div>
                </li>
            </ol>
            <p v-if="validation !== ''" class="form-help">{{ validation }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ saving ? '取消下载' : '关闭' }}</ElButton>
                <ElButton native-type="submit" type="primary" :loading="saving" :disabled="busy || Boolean(validation)">下载带书签 PDF</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { collectPdfOutline, pdfOutlinePage } from '@/utils/pdfPreviewViewer.js';
import { pdfBookmarkLimit } from '@/utils/pdfBookmarkLimits.js';

/** 书签制作只作用于可下载副本，支持把内部书签转为可编辑条目。@author WangYunL */
const props = defineProps({ copySource: Object });
const maxRows = pdfBookmarkLimit;
const maxLevel = 4;
const maxTitle = 120;
const resolutionBatch = 32;
const visible = ref(false);
const pages = ref(0);
const rows = ref([]);
const csvField = ref(null);
const mode = ref('append');
const openPanel = ref(true);
const error = ref('');
const notice = ref('');
const saving = ref(false);
const reading = ref(false);
const busy = computed(() => saving.value || reading.value);
let documentPdf;
let currentPage = 1;
let rowId = 0;
let generation = 0;
let transfer;

const validation = computed(() => {
    if (!rows.value.length) return '请添加至少一条书签。';
    if (rows.value.length > maxRows) return `每份副本最多写入 ${maxRows} 条书签。`;
    let parentLevel = 0;
    for (const [index, row] of rows.value.entries()) {
        const position = index + 1;
        if (!row.title.trim()) return `请填写第 ${position} 条书签标题。`;
        const page = Number(row.page);
        if (!/^\d+$/.test(row.page) || page < 1 || page > pages.value) return `第 ${position} 条书签的页码应在 1–${pages.value} 内。`;
        if (row.level > parentLevel + 1) return `第 ${position} 条书签缺少上一级，请调整顺序或级别。`;
        parentLevel = row.level;
    }
    return '';
});

function add() {
    rows.value.push({ id: ++rowId, title: '', page: String(currentPage), level: 1 });
}

function move(index, delta) {
    const next = index + delta;
    if (next < 0 || next >= rows.value.length) return;
    const [row] = rows.value.splice(index, 1);
    rows.value.splice(next, 0, row);
}

function release() {
    generation++;
    transfer?.abort();
    transfer = undefined;
    saving.value = false;
    reading.value = false;
    documentPdf = null;
}

/** 可从个人书签预填同一版本页码，用户确认后才生成副本。@author WangYunL */
function show(pdf, page, selected = []) {
    release();
    documentPdf = pdf;
    pages.value = pdf.numPages;
    currentPage = page;
    rows.value = [];
    mode.value = 'append';
    openPanel.value = true;
    error.value = '';
    notice.value = '';
    if (selected.length) {
        rows.value = selected.map(item => ({ id: ++rowId, title: item.label, page: String(item.page), level: 1 }));
        notice.value = `已带入 ${rows.value.length} 条个人书签，可在下方编辑副本目录。`;
    } else add();
    visible.value = true;
}

/** 无内部落点的分组提升其可定位子项，保留有效成员顺序。@author WangYunL */
async function importOutline() {
    if (!documentPdf || busy.value) return;
    const current = ++generation;
    const pdf = documentPdf;
    reading.value = true;
    error.value = '';
    notice.value = '';
    try {
        const entries = collectPdfOutline(await pdf.getOutline());
        if (current !== generation) return;
        if (entries.length > maxRows) throw new Error(`可载入的目录最多 ${maxRows} 条，请手工添加需要的书签。`);
        const levels = new Map();
        const imported = [];
        for (let index = 0; index < entries.length; index += resolutionBatch) {
            const batch = entries.slice(index, index + resolutionBatch);
            const targets = await Promise.all(batch.map(entry => pdfOutlinePage(pdf, entry.dest).catch(() => null)));
            if (current !== generation) return;
            batch.forEach((entry, offset) => {
                const page = targets[offset];
                const parent = levels.get(entry.parent) || 0;
                const level = page ? Math.min(maxLevel, parent + 1) : parent;
                levels.set(entry.id, level);
                if (page) imported.push({ id: ++rowId, title: entry.title.trim().slice(0, maxTitle), page: String(page), level });
            });
        }
        if (!imported.length) {
            notice.value = '当前 PDF 没有可以载入的内部书签。';
            return;
        }
        rows.value = imported;
        mode.value = 'replace';
        notice.value = `已载入 ${imported.length} 条内部书签，下载时用清单生成副本目录。`;
    } catch (failure) {
        if (current === generation) error.value = message(failure, '无法读取原 PDF 目录。');
    } finally {
        if (current === generation) reading.value = false;
    }
}

/** 载入导出的目录 CSV，失败时保留已编辑的清单。@author WangYunL */
async function importCsv(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || busy.value) return;
    const current = ++generation;
    const controller = new AbortController();
    transfer = controller;
    reading.value = true;
    error.value = '';
    notice.value = '';
    const body = new FormData();
    body.append('file', file);
    body.append('pageCount', String(pages.value));
    try {
        const result = await request('pdf-bookmarks/import-csv', { method: 'POST', body, signal: controller.signal });
        if (current !== generation) return;
        rows.value = result.bookmarks.map(item => ({ id: ++rowId, title: item.title, level: item.level, page: String(item.page) }));
        const skipped = result.skipped ? `，跳过 ${result.skipped} 条无目标页的条目` : '';
        notice.value = `已载入 ${rows.value.length} 条书签${skipped}。`;
    } catch (failure) {
        if (current === generation) error.value = message(failure, '无法读取目录 CSV。');
    } finally {
        if (transfer === controller) {
            transfer = undefined;
            reading.value = false;
        }
    }
}

async function download() {
    const file = props.copySource;
    if (!file || busy.value || validation.value) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        const bookmarks = rows.value.map(row => ({ title: row.title.trim(), page: Number(row.page), level: row.level }));
        await downloadAttachment(`pdf-bookmarks/${encode(file.id)}`, 'PDF-书签目录.pdf', current.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt, bookmarks, mode: mode.value, openPanel: openPanel.value }
        });
        if (!current.signal.aborted) notice.value = '已生成带书签的 PDF，并开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法生成带书签的 PDF。');
    } finally {
        if (transfer === current) {
            transfer = undefined;
            saving.value = false;
        }
    }
}

onBeforeUnmount(release);
defineExpose({ show, close: () => { visible.value = false; } });
</script>

<style scoped>
/* 编辑区按层级缩进，窄屏将页码与操作换行显示。@author WangYunL */
.pdf-bookmark-form { display: grid; gap: 10px; }
.pdf-bookmark-form p { margin: 0; }
.pdf-bookmark-file { font-weight: 600; overflow-wrap: anywhere; }
.pdf-bookmark-controls, .pdf-bookmark-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.pdf-bookmark-rows { display: grid; gap: 6px; margin: 0; padding: 0; list-style: none; max-height: 46dvh; overflow: auto; }
.pdf-bookmark-rows li { display: grid; grid-template-columns: minmax(140px, 1fr) 72px 72px auto; gap: 6px; align-items: end;
    padding: 8px; padding-inline-start: calc(8px + 8px * var(--bookmark-level)); border: 1px solid var(--office-line); }
.pdf-bookmark-rows label { display: grid; gap: 4px; min-width: 0; }
.pdf-bookmark-form :is(input:not([type=checkbox]), select) { min-width: 0; padding: 4px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px; }
@media (max-width: 610px) {
    .pdf-bookmark-rows li { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
    .pdf-bookmark-rows label:first-child, .pdf-bookmark-actions { grid-column: 1 / -1; }
}
</style>
