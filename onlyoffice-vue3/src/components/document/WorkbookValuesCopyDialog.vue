<template>
    <ElDialog v-model="visible" title="生成 Excel 数值副本" width="min(760px, calc(100% - 28px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p class="values-copy__name">{{ file?.name }}</p>
        <p v-if="loading" role="status">正在检查已保存的公式结果…</p>
        <template v-if="report">
            <p role="status">共 {{ report.formulas }} 个公式，{{ report.unavailable }} 个没有可用保存结果，{{ report.errors }} 个保存的是错误值。</p>
            <p v-if="report.unavailable" class="document-dialog__error">请在编辑器中重算并保存，再刷新检查结果。</p>
            <p v-else-if="report.formulas">副本使用已保存的结果，保留工作表和单元格格式。已有错误值也会保留。</p>
            <div v-if="sheets.length" class="values-copy__table">
                <table aria-label="各工作表公式缓存">
                    <thead><tr><th scope="col">工作表</th><th scope="col">公式</th><th scope="col">缺少结果</th><th scope="col">错误值</th></tr></thead>
                    <tbody>
                        <tr v-for="sheet in sheets" :key="sheet.name">
                            <th scope="row">{{ sheet.name }}</th><td>{{ sheet.formulas }}</td>
                            <td>{{ sheet.unavailable }}<small v-if="sheet.examples.length">例如 {{ sheet.examples.join('、') }}</small></td>
                            <td>{{ sheet.errors }}</td>
                        </tr>
                    </tbody>
                </table>
            </div>
        </template>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template #footer>
            <ElButton @click="visible = false">{{ downloading ? '取消下载' : '关闭' }}</ElButton>
            <ElButton :disabled="loading || downloading" @click="load">刷新检查</ElButton>
            <ElButton type="primary" :loading="downloading" :disabled="!canDownload" @click="download">下载数值副本</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 先显示缓存统计，再按同一保存版本下载独立副本。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const loading = ref(false);
const downloading = ref(false);
const error = ref('');
const sheets = computed(() => report.value?.sheets.filter(sheet => sheet.formulas) || []);
const canDownload = computed(() => Boolean(report.value?.formulas && !report.value.unavailable && !loading.value && !downloading.value));
let operation;

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
}

function endpoint() {
    return `documents/${encode(file.value.id)}/workbook-values`;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    error.value = '';
    report.value = null;
    try {
        const result = await request(endpoint(), { signal: current.signal });
        if (!current.signal.aborted) report.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法检查工作簿公式结果。');
    } finally {
        if (operation === current) cancel();
    }
}

async function download() {
    if (!canDownload.value) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    error.value = '';
    try {
        await downloadAttachment(endpoint() + '/download', '工作簿-数值副本.xlsx', current.signal,
            { method: 'POST', json: { revision: report.value.revision } });
        if (!current.signal.aborted) visible.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法下载数值副本。');
    } finally {
        if (operation === current) cancel();
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 表名和缺失地址可换行，表格在弹窗内部滚动。@author WangYunL */
.values-copy__name { font-weight: 600; overflow-wrap: anywhere; }
.values-copy__table { max-height: 46dvh; overflow: auto; border: 1px solid var(--office-line); }
.values-copy__table table { width: 100%; min-width: 320px; border-collapse: separate; border-spacing: 0; }
.values-copy__table :is(th, td) { padding: 8px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.values-copy__table thead th { position: sticky; top: 0; background: var(--office-surface); }
.values-copy__table small { display: block; color: var(--office-muted); }
</style>
