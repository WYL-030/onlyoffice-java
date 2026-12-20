<template>
    <ElDialog v-model="visible" title="个人核对备注" append-to-body width="min(560px, calc(100% - 28px))"
        :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
        <form class="compare-note" @submit.prevent="submit">
            <p v-if="item" class="compare-note__position">#{{ ordinal }} · {{ item.label }}</p>
            <p v-if="loading" role="status">正在读取备注…</p>
            <p v-if="issue || error" class="compare-note__error" role="alert">{{ issue || error }}</p>
            <label class="compare-note__label">本条备注
                <textarea v-model="draft" rows="5" maxlength="1000" :disabled="!ready || loading || saving" />
            </label>
            <div class="compare-note__actions">
                <span>{{ draft.length }} / 1000</span>
                <ElButton v-if="conflict || error" native-type="button" :disabled="loading || saving" @click="refresh">读取最新备注</ElButton>
                <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!ready || loading || saving || conflict">
                    {{ saving ? '正在保存…' : '保存' }}
                </ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';

/** 编辑当前条目的个人备注，冲突时保留尚未提交的内容。@author WangYunL */
const props = defineProps({
    notes: { type: Map, required: true }, ready: Boolean, loading: Boolean, error: String,
    save: { type: Function, required: true }, load: { type: Function, required: true }
});
const visible = ref(false);
const item = shallowRef(null);
const ordinal = ref(0);
const draft = ref('');
const version = ref('');
const issue = ref('');
const conflict = ref(false);
const saving = ref(false);
let activation = 0;

function read() {
    const note = props.notes.get(item.value?.id);
    draft.value = note?.text || '';
    version.value = note?.version || '';
    issue.value = '';
    conflict.value = false;
}

function show(change, number) {
    activation++;
    item.value = change;
    ordinal.value = number;
    saving.value = false;
    read();
    visible.value = true;
}

async function submit() {
    if (!item.value || !props.ready || props.loading || saving.value || conflict.value) return;
    saving.value = true;
    issue.value = '';
    const current = activation;
    try {
        await props.save(item.value.id, draft.value, version.value);
        if (current === activation) visible.value = false;
    } catch (failure) {
        if (current !== activation) return;
        conflict.value = failure?.status === 409;
        issue.value = conflict.value ? '备注已在其他窗口更新。请读取最新备注后再保存。' : message(failure, '备注未能保存。');
    } finally {
        if (current === activation) saving.value = false;
    }
}

async function refresh() {
    const current = activation;
    if (await props.load() && current === activation) read();
}

/** 上层交换来源时关闭旧条目，旧回执不得影响下一次打开。@author WangYunL */
function dismiss() {
    activation++;
    visible.value = false;
    saving.value = false;
}

watch(() => props.ready, ready => { if (ready && visible.value) read(); });
defineExpose({ show, dismiss });
</script>

<style scoped>
/* 保留多行备注，长文本在窄屏内换行。@author WangYunL */
.compare-note { display: grid; gap: 12px; }
.compare-note__position { margin: 0; color: var(--office-muted); overflow-wrap: anywhere; }
.compare-note__label { display: grid; gap: 6px; }
.compare-note textarea { width: 100%; box-sizing: border-box; resize: vertical; padding: 8px; font: inherit; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.compare-note__actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; }
.compare-note__actions span { margin-inline-end: auto; color: var(--office-muted); }
.compare-note__actions :deep(.el-button) { margin: 0; }
.compare-note__error { margin: 0; color: var(--office-error); }
</style>
