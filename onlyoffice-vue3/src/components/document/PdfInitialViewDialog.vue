<template>
    <ElDialog v-model="visible" title="PDF 打开方式副本" class="document-dialog"
        width="min(640px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="initial-view-source">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取 PDF 打开方式…</p>
        <form v-if="summary" id="pdf-initial-view-form" @submit.prevent="download">
            <fieldset class="initial-view-fields" :disabled="stale || saving">
                <legend>文档打开选项</legend>
                <label v-for="field in fields" :key="field.name">
                    <span>{{ field.label }}</span>
                    <select v-model="settings[field.name]" @change="clearMessages">
                        <option :value="null">由阅读器决定</option>
                        <option v-for="(label, key) in field.options" :key="key" :value="key">{{ label }}</option>
                        <option v-if="hasOtherValue(field)" :value="summary[field.name]">保留原有设置</option>
                    </select>
                </label>
                <label>
                    <span>打开位置</span>
                    <select v-model="openingMode" @change="clearMessages">
                        <option value="keep">保留原有打开方式</option>
                        <option value="default">由阅读器决定</option>
                        <option value="page">指定页面</option>
                    </select>
                </label>
                <template v-if="openingMode === 'page'">
                    <label><span>打开页码</span><input v-model.number="page" type="number" min="1" :max="summary.pages"
                        required @input="clearMessages"></label>
                    <label><span>打开缩放</span><select v-model="zoom" @change="clearMessages">
                        <option value="XYZ">由阅读器决定</option>
                        <option value="Fit">适合整页</option>
                        <option value="FitH">适合页宽</option>
                    </select></label>
                </template>
            </fieldset>
            <p class="form-help">共 {{ summary.pages }} 页 · {{ savedOpening }}。阅读器可能优先使用个人阅读设置。</p>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error && !stale" :disabled="loading || saving" @click="load">重新读取</ElButton>
            <ElButton type="primary" native-type="submit" form="pdf-initial-view-form" :loading="saving" :disabled="!canSave">
                下载打开方式副本
            </ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 默认保留原有打开位置，指定页时只提交当前 PDF 的物理页码。@author WangYunL */
const fields = [
    { name: 'layout', label: '页面布局', options: {
        SinglePage: '单页', OneColumn: '单列连续', TwoColumnLeft: '双列连续（首页在左）',
        TwoColumnRight: '双列连续（首页在右）', TwoPageLeft: '双页（首页在左）', TwoPageRight: '双页（首页在右）'
    } },
    { name: 'sidebar', label: '打开侧栏', options: {
        UseNone: '仅显示页面', UseOutlines: '书签目录', UseThumbs: '页缩略图', UseAttachments: '附件栏'
    } },
    { name: 'direction', label: '阅读方向', options: { L2R: '从左向右', R2L: '从右向左' } }
];
const visible = ref(false);
const file = shallowRef(null);
const summary = shallowRef(null);
const settings = ref({});
const openingMode = ref('keep');
const page = ref(1);
const zoom = ref('XYZ');
const loading = ref(false);
const saving = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const savedOpening = computed(() => {
    const opening = summary.value?.opening;
    if (opening?.other) return '原稿设置了其它打开动作';
    return opening?.page ? '原稿打开在第 ' + opening.page + ' 页' : '原稿打开位置由阅读器决定';
});
const changes = computed(() => {
    if (!summary.value) return {};
    const updated = Object.fromEntries(fields.filter(field => settings.value[field.name] !== summary.value[field.name])
        .map(field => [field.name, settings.value[field.name]]));
    if (openingMode.value === 'page') updated.opening = { page: page.value, view: zoom.value };
    if (openingMode.value === 'default' && summary.value.opening) updated.opening = null;
    return updated;
});
const canSave = computed(() => {
    if (loading.value || saving.value || stale.value || !Object.keys(changes.value).length) return false;
    return openingMode.value !== 'page'
        || Number.isInteger(page.value) && page.value >= 1 && page.value <= summary.value.pages;
});

function hasOtherValue(field) {
    const value = summary.value[field.name];
    return Boolean(value && !Object.hasOwn(field.options, value));
}

function endpoint() {
    return 'pdf-initial-view/' + encode(file.value.id);
}

function clearMessages() {
    error.value = '';
    notice.value = '';
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    saving.value = false;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    clearMessages();
    stale.value = false;
    summary.value = null;
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const result = await request(endpoint() + '?sourceUpdatedAt=' + encode(file.value.updatedAt), { signal: current.signal });
        current.signal.throwIfAborted();
        settings.value = Object.fromEntries(fields.map(field => [field.name, result[field.name]]));
        openingMode.value = 'keep';
        page.value = result.opening?.page || 1;
        const view = result.opening?.view;
        zoom.value = view === 'Fit' || view === 'FitH' ? view : 'XYZ';
        summary.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法读取 PDF 打开方式。');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

async function download() {
    if (!canSave.value) return;
    clearMessages();
    saving.value = true;
    const current = new AbortController();
    operation = current;
    try {
        await downloadAttachment(endpoint(), 'PDF-打开方式副本.pdf', current.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.value.updatedAt, changes: changes.value }
        });
        if (!current.signal.aborted) notice.value = '打开方式副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载打开方式副本。');
        }
    } finally {
        if (operation === current) saving.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.initial-view-source { overflow-wrap: anywhere; }
.initial-view-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
    gap: 10px; border: 1px solid var(--office-line); border-radius: 8px; padding: 8px 12px 12px; }
.initial-view-fields label { display: grid; gap: 4px; min-width: 0; }
.initial-view-fields :is(input, select) { width: 100%; min-width: 0; min-height: 34px; padding: 5px 8px;
    border: 1px solid var(--office-line); border-radius: 6px; color: var(--office-ink); background: var(--office-surface); }
</style>
