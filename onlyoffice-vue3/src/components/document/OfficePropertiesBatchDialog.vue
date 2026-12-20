<template>
    <ElDialog v-model="visible" title="批量清理 Office 属性" width="min(650px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <div class="document-dialog__stack">
            <p class="form-help">清理所选属性并下载 ZIP。正文、批注、修订和自定义属性保留。</p>
            <p v-if="loading" role="status" class="form-help">正在检查 {{ rows.length }} / {{ files.length }} 份文件…</p>
            <fieldset v-if="fields.length" :disabled="loading || downloading" class="office-batch-fields">
                <legend>要清理的属性</legend>
                <label v-for="field in fields" :key="field.key">
                    <input v-model="selected" type="checkbox" :value="field.key"> {{ field.label }}
                </label>
            </fieldset>
            <ul class="office-batch-rows">
                <li v-for="row in rows" :key="row.file.id">
                    <span>{{ row.file.name }}</span><small>{{ status(row) }}</small>
                </li>
            </ul>
            <p v-if="notice" role="status" class="form-help">{{ notice }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton :disabled="loading || downloading" @click="load">重新检查</ElButton>
                <ElButton type="primary" :loading="downloading" :disabled="loading || !eligible.length" @click="download">
                    下载清理 ZIP（{{ eligible.length }}）
                </ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 逐件检查文件版本，保留签名或读取失败的提示。@author WangYunL */
const visible = ref(false);
const files = shallowRef([]);
const rows = shallowRef([]);
const selected = ref([]);
const loading = ref(false);
const downloading = ref(false);
const notice = ref('');
const error = ref('');
let operation;

const fields = computed(() => [...new Map(rows.value.flatMap(row => row.report?.signed
    ? [] : (row.report?.fields || []).map(field => [field.key, field]))).values()]);
const matches = row => row.report?.fields.filter(field => selected.value.includes(field.key)) || [];
const eligible = computed(() => rows.value.filter(row => row.report && !row.report.signed && matches(row).length));

function status(row) {
    if (row.error) return row.error;
    if (row.report.signed) return '含数字签名';
    const count = matches(row).length;
    return count ? '待清理 ' + count + ' 项' : '没有匹配所选的属性';
}

function show(sources) {
    files.value = [...sources];
    visible.value = true;
    void load();
}

function cancel() {
    operation?.abort();
    loading.value = false;
    downloading.value = false;
}

async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    rows.value = [];
    selected.value = [];
    notice.value = '';
    error.value = '';
    loading.value = true;
    try {
        for (const file of files.value) {
            let row;
            try {
                const report = await request('documents/' + encode(file.id) + '/office-properties', { signal: current.signal });
                row = { file, report };
            } catch (failure) {
                row = { file, error: message(failure, '无法读取属性') };
            }
            if (current.signal.aborted) return;
            rows.value = [...rows.value, row];
        }
        selected.value = fields.value.filter(field => field.identity).map(field => field.key);
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function download() {
    if (downloading.value || !eligible.value.length) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    notice.value = '';
    error.value = '';
    try {
        const { blob, headers } = await request('documents/office-properties/batch-download', {
            method: 'POST', binary: true, includeHeaders: true, signal: current.signal,
            json: { fields: [...selected.value], files: eligible.value.map(row => ({ id: row.file.id, revision: row.report.revision })) }
        });
        current.signal.throwIfAborted();
        downloadComparisonBlob(blob, 'Office-属性清理副本.zip');
        notice.value = '已生成 ' + headers.get('X-Office-Cleaned-Files') + ' 份副本，归档阶段跳过 '
            + headers.get('X-Office-Skipped-Files') + ' 份。详情见 ZIP 中的处理清单。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法生成清理归档。');
    } finally {
        if (!current.signal.aborted) downloading.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.office-batch-fields { display: flex; flex-wrap: wrap; gap: 8px 15px; border: 1px solid var(--office-line); border-radius: 8px; }
.office-batch-rows { margin: 0; max-height: 40vh; overflow: auto; padding: 0; list-style: none; }
.office-batch-rows li { display: grid; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr); gap: 12px; padding: 8px 4px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.office-batch-rows small { color: var(--office-muted); }
</style>
