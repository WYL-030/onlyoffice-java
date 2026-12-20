<template>
    <ElDialog v-model="visible" title="上传本地新版本" width="min(560px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving" @closed="reset">
        <form v-if="source" class="document-dialog__stack version-upload" @submit.prevent="upload">
            <div class="version-upload__base">
                <span>原稿</span>
                <strong>{{ source.name }}</strong>
                <small v-if="base">已保存于 {{ formatDate(base.document.updatedAt) }} · {{ formatSize(base.document.size) }}</small>
            </div>
            <p v-if="loading" class="form-help" role="status">正在核对原稿…</p>
            <p v-if="result" class="version-upload__done" role="status">已加入版本链 · {{ result.name }}</p>
            <template v-else-if="base">
                <label for="version-upload-file">选择 {{ source.fileType.toUpperCase() }} 文件
                    <input id="version-upload-file" type="file" :accept="suffix" :disabled="saving" @change="choose" />
                </label>
                <small v-if="picked" class="version-upload__picked">已选 {{ picked.name }} · {{ formatSize(picked.size) }}</small>
                <p v-if="fileCheck === 'checking'" class="form-help" role="status">正在本地核对文件内容…</p>
                <p v-else-if="fileCheck === 'same'" class="document-dialog__error" role="status">
                    所选文件和已保存的原稿完全相同，请选择有改动的文件。
                </p>
                <p v-else-if="fileCheck === 'server'" class="form-help" role="status">提交后由服务端核对文件内容。</p>
                <label for="version-upload-name">新版本文件名
                    <ElInput id="version-upload-name" v-model="name" aria-label="新版本文件名"
                        :maxlength="200 - suffix.length" :disabled="saving" @input="changed">
                        <template #append>{{ suffix }}</template>
                    </ElInput>
                </label>
                <label for="version-upload-note">版本说明
                    <ElInput id="version-upload-note" v-model="note" aria-label="版本说明" type="textarea" maxlength="200" :rows="2" :disabled="saving"
                        placeholder="可填写本次改动" @input="changed" />
                </label>
                <p class="form-help">新版本会单独出现在文件库，并与原稿共享版本记录。</p>
            </template>
            <p v-if="base?.editing && !result" class="document-dialog__error" role="status">原稿正在编辑或保存，请关闭编辑器后重新核对原稿。</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="saving" @click="visible = false">关闭</ElButton>
                <template v-if="result">
                    <a :href="apiUrl(`documents/${encode(result.id)}/download`)" class="document-dialog__link">下载新版本</a>
                    <ElButton type="primary" native-type="button" @click="history">查看版本链</ElButton>
                </template>
                <template v-else>
                    <ElButton v-if="(!loading && !base) || base?.editing || conflict" native-type="button" :disabled="saving" @click="load">重新核对原稿</ElButton>
                    <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!ready">上传为新版本</ElButton>
                </template>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { newOperation } from '@/utils/operationId.js';

/** 本地上传沿用现有工作区身份，确认的基线与选择的文件一起提交。@author WangYunL */
const emit = defineEmits(['created', 'history']);
const visible = ref(false);
const source = shallowRef(null);
const base = shallowRef(null);
const picked = shallowRef(null);
const result = shallowRef(null);
const name = ref('');
const note = ref('');
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const conflict = ref(false);
const fileCheck = ref('');
const maxLocalCheckBytes = 32 * 1024 * 1024;
let transfer;
let operation;

const suffix = computed(() => '.' + (source.value?.fileType || 'docx'));
const ready = computed(() => !!(base.value && !base.value.editing && picked.value && picked.value.size <= base.value.maxBytes
    && name.value.trim() && !saving.value && !loading.value && !conflict.value
    && fileCheck.value !== 'same' && fileCheck.value !== 'checking'));
const path = () => `documents/${encode(source.value.id)}/versions/upload`;

/** 等长小文件才需要读取完整内容；换文件或原稿基线后废弃上一次异步结果。@author WangYunL */
watch([base, picked, visible], async ([snapshot, file, open], _, onCleanup) => {
    fileCheck.value = '';
    if (!open || !snapshot || !file || snapshot.editing) return;
    if (file.size !== snapshot.document.size) return;
    const crypto = globalThis.crypto?.subtle;
    if (!crypto || file.size > maxLocalCheckBytes || !/^[a-f0-9]{64}$/i.test(snapshot.digest)) {
        fileCheck.value = 'server';
        return;
    }
    let current = true;
    onCleanup(() => { current = false; });
    fileCheck.value = 'checking';
    try {
        const bytes = await file.arrayBuffer();
        if (!current) return;
        const hash = new Uint8Array(await crypto.digest('SHA-256', bytes));
        if (!current) return;
        const hex = Array.from(hash, byte => byte.toString(16).padStart(2, '0')).join('');
        fileCheck.value = hex === snapshot.digest.toLowerCase() ? 'same' : '';
    } catch {
        if (current) fileCheck.value = 'server';
    }
}, { flush: 'sync' });

function show(file) {
    source.value = file;
    const stem = file.name.replace(/\.[^.]+$/u, '').slice(0, 185).replace(/[\ud800-\udbff]$/u, '');
    name.value = stem + ' - 新版本';
    note.value = '';
    picked.value = null;
    result.value = null;
    visible.value = true;
    void load();
}

async function load() {
    transfer?.abort();
    const controller = new AbortController();
    transfer = controller;
    loading.value = true;
    error.value = '';
    conflict.value = false;
    operation = undefined;
    base.value = null;
    try {
        const current = await request(path(), { signal: controller.signal });
        if (!controller.signal.aborted) {
            base.value = current;
            source.value = current.document;
        }
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法核对原稿版本。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

function changed() {
    operation = undefined;
    if (!conflict.value) error.value = '';
}

function choose(event) {
    const file = event.target.files?.[0];
    changed();
    picked.value = null;
    if (!file) return;
    if (!file.name.toLowerCase().endsWith(suffix.value) || file.size <= 0 || file.size > base.value.maxBytes) {
        error.value = `请选择非空且小于 ${formatSize(base.value.maxBytes)} 的 ${suffix.value.toUpperCase()} 文件。`;
        event.target.value = '';
        return;
    }
    picked.value = file;
}

/** 传输失败时保留请求标识，重复提交可取回已发布的新版本。@author WangYunL */
async function upload() {
    if (!ready.value) return;
    saving.value = true;
    error.value = '';
    const controller = new AbortController();
    transfer = controller;
    try {
        const body = new FormData();
        body.append('expectedDigest', base.value.digest);
        body.append('operationId', operation ||= newOperation());
        body.append('name', name.value.trim());
        body.append('note', note.value.trim());
        body.append('file', picked.value);
        const created = await request(path(), { method: 'POST', body, signal: controller.signal });
        if (!controller.signal.aborted) {
            result.value = created;
            emit('created', created);
        }
    } catch (failure) {
        if (!controller.signal.aborted) {
            conflict.value = failure?.status === 409;
            error.value = message(failure, '上传新版本失败，请重试。');
        }
    } finally {
        if (!controller.signal.aborted) saving.value = false;
    }
}

function history() {
    visible.value = false;
    emit('history', { ...result.value, fileManagementAllowed: true });
}

function reset() {
    if (!visible.value) transfer?.abort();
}

onBeforeUnmount(() => transfer?.abort());
defineExpose({ show });
</script>

<style scoped>
/* 长原稿名和长结果名在弹窗内换行，保留扩展名显示。@author WangYunL */
.version-upload__base { display: grid; gap: 3px; padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 6px; overflow-wrap: anywhere; }
.version-upload__base :is(span, small) { color: var(--office-muted); font-size: 13px; }
.version-upload__base strong { color: var(--office-ink); }
.version-upload__done { margin: 0; color: var(--office-ink); overflow-wrap: anywhere; }
.version-upload__picked { color: var(--office-muted); overflow-wrap: anywhere; }
.version-upload input[type='file'] { width: 100%; min-width: 0; }
.version-upload .form-help { margin: 0; }
</style>
