<template>
    <ElDialog v-model="visible" :title="target ? '版本标记' : '标记当前保存版本'" class="document-dialog"
        width="min(520px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <form v-if="file" class="document-dialog__stack checkpoint-form" @submit.prevent="save">
            <strong>{{ file.name }}</strong>
            <p v-if="base" class="form-help">快照时间 {{ formatDate(base.savedAt) }} · 摘要 {{ base.digest.slice(0, 12) }}</p>
            <p v-if="loading" role="status">正在核对保存版本…</p>
            <fieldset v-if="base" :disabled="working || stale">
                <label>标记名称 <input v-model.trim="title" required maxlength="80" placeholder="例如 复核前定稿"></label>
                <label>说明 <textarea v-model="note" maxlength="2000" rows="3" /></label>
            </fieldset>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="error && (!base || stale)" :disabled="loading || working" @click="load">重新读取版本</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!base || !title || loading || stale" :loading="working">保存版本标记</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';

/** 新标记核对保存摘要，历史标记沿用原有快照与说明轮次。@author WangYunL */
const emit = defineEmits(['changed']);
const visible = ref(false);
const file = shallowRef(null);
const target = shallowRef(null);
const base = shallowRef(null);
const title = ref('');
const note = ref('');
const error = ref('');
const loading = ref(false);
const working = ref(false);
const stale = ref(false);
let operation;

function cancel() {
    operation?.abort();
    loading.value = false;
    working.value = false;
}

function fill(value) {
    base.value = value;
    title.value = value?.checkpoint?.title || '';
    note.value = value?.checkpoint?.note || '';
}

function historyValue(row) {
    return { digest: row.content.digest, savedAt: row.updateTime, checkpoint: row.checkpoint };
}

function show(source, version = null) {
    cancel();
    file.value = source;
    target.value = version?.content || null;
    error.value = '';
    stale.value = false;
    fill(version ? historyValue(version) : null);
    visible.value = true;
    if (!version) void load();
}

async function load() {
    cancel();
    error.value = '';
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const url = 'documents/' + encode(file.value.id) + '/versions';
        if (target.value) {
            const rows = await request(url, { signal: current.signal });
            current.signal.throwIfAborted();
            const row = rows.find(item => item.content?.fileId === target.value.fileId && item.content?.digest === target.value.digest);
            if (!row) throw new Error('这条版本记录当前不可用。');
            fill(historyValue(row));
        } else {
            const saved = await request(url + '/checkpoint', { signal: current.signal });
            current.signal.throwIfAborted();
            fill(saved);
        }
        stale.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取保存版本');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function save() {
    if (!base.value || !title.value || stale.value || working.value || loading.value) return;
    error.value = '';
    working.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const url = 'documents/' + encode(target.value?.fileId || file.value.id) + '/versions/'
            + (target.value ? encode(target.value.digest) + '/' : '') + 'checkpoint';
        await request(url, { method: 'POST', signal: current.signal, json: { digest: base.value.digest,
            expectedRevision: base.value.checkpoint?.revision || '', title: title.value, note: note.value } });
        current.signal.throwIfAborted();
        visible.value = false;
        emit('changed');
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法保存版本标记');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.checkpoint-form strong { overflow-wrap: anywhere; }
.checkpoint-form p { margin: 0; }
.checkpoint-form fieldset { display: grid; gap: 8px; padding: 0; margin: 0; border: 0; min-width: 0; }
.checkpoint-form label { display: grid; gap: 4px; }
.checkpoint-form :is(input, textarea) { box-sizing: border-box; width: 100%; padding: 6px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
</style>
