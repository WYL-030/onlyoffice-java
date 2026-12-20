<template>
    <ElDialog v-model="visible" title="工作表标签颜色" width="min(640px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="source" class="tab-color-filename">{{ source.file.name }}</p>
        <p class="form-help">选择一张或多张工作表，设为同一颜色。可分次设置不同颜色，最后下载一份副本。</p>
        <div class="tab-color-controls">
            <label>标签颜色 <input v-model="color" type="color" :disabled="saving || stale"></label>
            <ElButton :disabled="!selected.size || saving || stale" @click="applyColor(color.toUpperCase())">设为所选颜色</ElButton>
            <ElButton :disabled="!selected.size || saving || stale" @click="applyColor(null)">清除标签颜色</ElButton>
            <ElButton :disabled="!drafts.size || saving || stale" @click="resetDrafts">重置草稿</ElButton>
        </div>
        <p role="status" class="form-help">已选 {{ selected.size }} 张 · 草稿影响 {{ drafts.size }} / {{ changeLimit }} 张</p>
        <ul class="tab-color-sheets" aria-label="工作表标签颜色列表">
            <li v-for="(sheet, index) in source?.sheets" :key="sheet.name">
                <label>
                    <input v-model="selected" type="checkbox" :value="index" :disabled="!sheet.worksheet || saving || stale">
                    <span>{{ sheet.name }}<small v-if="sheet.visibility !== 'VISIBLE'"> · {{ visibility(sheet.visibility) }}</small></span>
                </label>
                <span v-if="sheet.worksheet" class="tab-color-value">
                    <span v-if="rgb(sheet, index)" class="tab-color-swatch" :style="{ backgroundColor: rgb(sheet, index) }"></span>
                    {{ colorLabel(sheet, index) }}<small v-if="drafts.has(index)"> · 草稿</small>
                </span>
                <small v-else>图表工作表</small>
            </li>
        </ul>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton type="primary" :disabled="!drafts.size || saving || stale" :loading="saving" @click="download">
                下载标签颜色副本
            </ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 批量设置只记录相对原稿不同的标签颜色。@author WangYunL */
const emit = defineEmits(['stale']);
const visible = ref(false);
const source = shallowRef(null);
const selected = ref(new Set());
const drafts = shallowRef(new Map());
const color = ref('#4f7cff');
const changeLimit = 20;
const saving = ref(false);
const stale = ref(false);
const notice = ref('');
const error = ref('');
let operation;

function visibility(value) {
    return value === 'VERY_HIDDEN' ? '深度隐藏' : '隐藏';
}

function rgb(sheet, index) {
    return drafts.value.has(index) ? drafts.value.get(index) : sheet.tabColor?.rgb;
}

function colorLabel(sheet, index) {
    const applied = rgb(sheet, index);
    if (applied) return applied;
    if (!drafts.value.has(index) && sheet.tabColor) return '主题或其它引用色';
    return '无标签颜色';
}

function show(file, sheets, revision) {
    cancel();
    source.value = { file, sheets, revision };
    selected.value = new Set();
    resetDrafts();
    stale.value = false;
    visible.value = true;
}

function cancel() {
    operation?.abort();
    operation = undefined;
    saving.value = false;
}

function resetDrafts() {
    drafts.value = new Map();
    error.value = '';
    notice.value = '';
}

function applyColor(nextColor) {
    const next = new Map(drafts.value);
    for (const index of selected.value) {
        const before = source.value.sheets[index].tabColor;
        if (nextColor === (before?.rgb ?? null)) next.delete(index);
        else next.set(index, nextColor);
    }
    notice.value = '';
    error.value = '';
    if (next.size > changeLimit) {
        error.value = '每次最多保存 20 张工作表的颜色改动。';
        return;
    }
    drafts.value = next;
}

async function download() {
    if (!drafts.value.size || saving.value || stale.value) return;
    const current = new AbortController();
    operation = current;
    saving.value = true;
    notice.value = '';
    error.value = '';
    const { file, revision } = source.value;
    const changes = [...drafts.value].map(([sheet, value]) => ({ sheet, color: value }));
    try {
        await downloadAttachment(`documents/${encode(file.id)}/workbook-structure/tab-color-copy`,
            '工作表标签颜色副本.xlsx', current.signal, { method: 'POST', json: { revision, changes } });
        if (!current.signal.aborted) notice.value = '工作表标签颜色副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            if (stale.value) emit('stale');
            error.value = message(failure, '暂时无法下载标签颜色副本。');
        }
    } finally {
        if (operation === current) saving.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.tab-color-filename { overflow-wrap: anywhere; }
.tab-color-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.tab-color-controls :deep(.el-button) { margin: 0; }
.tab-color-controls label { display: flex; align-items: center; gap: 6px; }
.tab-color-sheets { margin: 0; padding: 0; list-style: none; max-height: 45dvh; overflow: auto; }
.tab-color-sheets li { display: flex; justify-content: space-between; flex-wrap: wrap; align-items: center;
    gap: 5px 12px; padding: 5px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.tab-color-sheets label, .tab-color-value { display: inline-flex; align-items: center; gap: 5px; min-width: 0; }
.tab-color-sheets small { color: var(--office-muted); }
.tab-color-swatch { display: inline-block; width: 14px; height: 14px; border-radius: 3px; border: 1px solid var(--office-line); }
</style>
