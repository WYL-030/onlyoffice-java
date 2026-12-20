<template>
    <ElDialog v-model="visible" title="PDF 打印设置副本" class="document-dialog"
        width="min(620px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="print-pref-source">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取 PDF 打印设置…</p>
        <form v-if="summary" id="pdf-print-preferences-form" @submit.prevent="download">
            <fieldset class="print-pref-fields" :disabled="stale || saving">
                <legend>打印对话框默认值</legend>
                <label v-for="field in fields" :key="field.name">
                    <span>{{ field.label }}</span>
                    <select v-model="draft[field.name]" @change="clearMessages">
                        <option :value="null">由阅读器决定</option>
                        <option v-for="option in field.options" :key="String(option.value)" :value="option.value">{{ option.label }}</option>
                    </select>
                </label>
                <label>
                    <span>默认打印页段</span>
                    <input v-model.trim="draft.range" maxlength="512" placeholder="例如 1-3,5" @input="clearMessages">
                </label>
            </fieldset>
            <p class="form-help">共 {{ summary.pages }} 页。页段按物理页码填写，留空时由阅读器决定。是否采用这些设置取决于收件人使用的阅读器。</p>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error && !stale" :disabled="loading || saving" @click="load">重新读取</ElButton>
            <ElButton type="primary" native-type="submit" form="pdf-print-preferences-form"
                :loading="saving" :disabled="!canSave">下载打印设置副本</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 只提交实际调整的字段；选择阅读器决定时清除相应的目录值。@author WangYunL */
const fields = [
    { name: 'scaling', label: '打印缩放', options: [{ value: 'None', label: '不缩放' }] },
    { name: 'duplex', label: '打印单双面', options: [
        { value: 'Simplex', label: '单面' },
        { value: 'DuplexFlipLongEdge', label: '双面（长边翻转）' },
        { value: 'DuplexFlipShortEdge', label: '双面（短边翻转）' }
    ] },
    { name: 'tray', label: '选择纸盒', options: [
        { value: true, label: '按 PDF 页面尺寸选纸盒' }, { value: false, label: '不按 PDF 页面尺寸选纸盒' }
    ] },
    { name: 'copies', label: '默认打印份数', options: [2, 3, 4, 5].map(value => ({ value, label: value + ' 份' })) }
];
const visible = ref(false);
const file = shallowRef(null);
const summary = shallowRef(null);
const draft = ref({});
const loading = ref(false);
const saving = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const changes = computed(() => {
    if (!summary.value) return {};
    return Object.fromEntries(Object.entries({ ...draft.value, range: draft.value.range || null })
        .filter(([key, value]) => value !== summary.value.settings[key]));
});
const canSave = computed(() => !loading.value && !saving.value && !stale.value && Object.keys(changes.value).length > 0);

function endpoint() {
    return 'pdf-print-preferences/' + encode(file.value.id);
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
        draft.value = { ...result.settings, range: result.settings.range || '' };
        summary.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法读取 PDF 打印设置。');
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
        await downloadAttachment(endpoint(), 'PDF-打印设置副本.pdf', current.signal,
            { method: 'POST', json: { sourceUpdatedAt: file.value.updatedAt, changes: changes.value } });
        if (!current.signal.aborted) notice.value = '打印设置副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载 PDF 打印设置副本。');
        }
    } finally {
        if (operation === current) saving.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.print-pref-source { overflow-wrap: anywhere; }
.print-pref-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 210px), 1fr));
    gap: 10px; border: 1px solid var(--office-line); border-radius: 8px; padding: 8px 12px 12px; }
.print-pref-fields label { display: grid; gap: 4px; min-width: 0; }
.print-pref-fields :is(input, select) { width: 100%; min-width: 0; min-height: 34px; padding: 5px 8px;
    border: 1px solid var(--office-line); border-radius: 6px; color: var(--office-ink); background: var(--office-surface); }
</style>
