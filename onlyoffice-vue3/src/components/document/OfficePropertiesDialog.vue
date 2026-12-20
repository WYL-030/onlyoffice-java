<template>
    <ElDialog v-model="visible" title="Office 属性检查" width="min(680px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <div v-if="file" class="document-dialog__stack">
            <strong class="office-property-name">{{ file.name }}</strong>
            <p v-if="loading" class="form-help" role="status">正在读取文件属性…</p>
            <template v-if="report">
                <p v-if="report.signed" class="document-dialog__error" role="status">此文件含包级数字签名，属性可查看。清理会使签名失效。</p>
                <p v-if="!report.fields.length" class="form-help">文件未保存可清理的标准属性。</p>
                <fieldset v-else :disabled="working || stale || report.signed" class="office-property-list">
                    <legend>勾选要从下载副本中清理的属性</legend>
                    <label v-for="(field, index) in report.fields" :key="field.key + index">
                        <input v-model="selected" type="checkbox" :value="field.key" :aria-label="field.label">
                        <strong>{{ field.label }}</strong><span>{{ field.value }}</span>
                    </label>
                </fieldset>
                <p class="form-help">作用范围为上面列出的文件属性。正文、批注、修订和自定义属性（{{ report.customCount }} 项）保留在副本中。</p>
            </template>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="done" class="form-help" role="status">属性清理副本已生成，开始下载。</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="stale || (error && !report)" :disabled="loading" @click="load">重新检查</ElButton>
                <ElButton type="primary" :loading="working" :disabled="!report || report.signed || !selected.length || stale"
                    @click="download">下载清理副本</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 默认选中身份属性，下载绑定到检查时的实际文件内容。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const selected = ref([]);
const loading = ref(false);
const working = ref(false);
const stale = ref(false);
const error = ref('');
const done = ref(false);
let operation;
const path = () => 'documents/' + encode(file.value.id) + '/office-properties';

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

function cancel() {
    operation?.abort();
    loading.value = false;
    working.value = false;
}

async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    stale.value = false;
    done.value = false;
    report.value = null;
    error.value = '';
    try {
        const result = await request(path(), { signal: current.signal });
        current.signal.throwIfAborted();
        report.value = result;
        selected.value = [...new Set(result.fields.filter(field => field.identity).map(field => field.key))];
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法检查文件属性。');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function download() {
    if (!report.value || working.value || stale.value || report.value.signed || !selected.value.length) return;
    const current = new AbortController();
    operation = current;
    error.value = '';
    done.value = false;
    working.value = true;
    try {
        const blob = await request(path(), { method: 'POST', json: { revision: report.value.revision, fields: selected.value },
            binary: true, signal: current.signal });
        current.signal.throwIfAborted();
        const filename = file.value.name.replace(/\.(docx|xlsx|pptx)$/i, '-属性清理.$1');
        downloadComparisonBlob(blob, filename);
        done.value = true;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '无法下载清理副本。');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.office-property-name { overflow-wrap: anywhere; }
.office-property-list { min-width: 0; border: 1px solid var(--office-line); border-radius: 8px; padding: 4px 10px; }
.office-property-list label { display: grid; grid-template-columns: auto minmax(70px, 22%) minmax(0, 1fr); align-items: start; gap: 8px; padding: 8px 4px; overflow-wrap: anywhere; }
.office-property-list label + label { border-top: 1px solid var(--office-line); }
.office-property-list span { white-space: pre-wrap; }
</style>
