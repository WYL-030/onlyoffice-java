<template>
    <ElDialog v-model="visible" :title="active ? '填写替代文字' : '核对替代文字'" class="document-dialog"
        width="min(620px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <form v-if="active" class="document-dialog__stack alt-text-form" @submit.prevent="keep">
            <strong>{{ active.label }}</strong>
            <label>替代文字
                <input v-model.trim="description" aria-label="替代文字" maxlength="500" required placeholder="描述这个对象传达的信息">
            </label>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">取消</ElButton>
                <ElButton v-if="drafts.has(active.key)" @click="dropActive">移除此项修改</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="!description || !canKeep">加入副本</ElButton>
            </div>
        </form>
        <div v-else class="document-dialog__stack alt-text-form">
            <p class="form-help">待写入副本 {{ drafts.size }} / {{ limit }} 项。</p>
            <ol aria-label="已填写的替代文字">
                <li v-for="entry in drafts.values()" :key="entry.key">
                    <strong>{{ entry.label }}</strong>
                    <span>{{ entry.description }}</span>
                    <ElButton link :disabled="working" @click="edit(entry)">修改</ElButton>
                </li>
            </ol>
            <p v-if="notice" role="status" class="form-help">{{ notice }}</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton type="primary" :disabled="!drafts.size || !revision || stale || working"
                    :loading="working" @click="download">下载带替代文字 {{ format }}</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** Word 与 PPTX 共用草稿核对，位置标识由调用方提供并由相应接口校验。@author WangYunL */
const props = defineProps({
    file: { type: Object, required: true },
    revision: { type: String, required: true },
    endpoint: { type: String, required: true },
    format: { type: String, required: true }
});
const emit = defineEmits(['count']);
const limit = 40;
const drafts = reactive(new Map());
const visible = ref(false);
const active = shallowRef(null);
const description = ref('');
const working = ref(false);
const stale = ref(false);
const notice = ref('');
const error = ref('');
let operation;
let lastRevision = '';
const canKeep = computed(() => active.value && (drafts.size < limit || drafts.has(active.value.key)));

watch(() => drafts.size, value => emit('count', value), { immediate: true });
watch(() => props.file.id, () => {
    lastRevision = '';
    reset();
});
watch(() => props.revision, value => {
    if (!value) return;
    if (lastRevision && lastRevision !== value) reset();
    lastRevision = value;
}, { immediate: true });

function reset() {
    drafts.clear();
    stale.value = false;
    visible.value = false;
    cancel();
}

function cancel() {
    operation?.abort();
    working.value = false;
    notice.value = '';
    error.value = '';
}

function edit(entry) {
    active.value = entry;
    description.value = drafts.get(entry.key)?.description || '';
    visible.value = true;
}

function showReview() {
    active.value = null;
    visible.value = true;
}

function keep() {
    if (!description.value || !canKeep.value) return;
    drafts.set(active.value.key, { ...active.value, description: description.value });
    visible.value = false;
}

function dropActive() {
    drafts.delete(active.value.key);
    visible.value = false;
}

async function download() {
    if (!props.revision || !drafts.size || stale.value || working.value) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        const changes = [...drafts.values()].map(({ target, description }) => ({ ...target, description }));
        await downloadAttachment(props.endpoint, '补充替代文字副本.' + props.format.toLowerCase(), current.signal,
            { method: 'POST', json: { revision: props.revision, changes } });
        if (!current.signal.aborted) notice.value = '已开始下载带替代文字的 ' + props.format + '。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载 ' + props.format + ' 副本');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ edit, showReview });
</script>

<style scoped>
.alt-text-form p { margin: 0; }
.alt-text-form label { display: grid; gap: 5px; }
.alt-text-form input { box-sizing: border-box; width: 100%; padding: 7px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
.alt-text-form ol { padding: 0; margin: 0; list-style: none; max-height: 38dvh; overflow: auto; }
.alt-text-form li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 3px 8px; padding: 6px 0; border-bottom: 1px solid var(--office-line); }
.alt-text-form li span { grid-column: 1; overflow-wrap: anywhere; }
.alt-text-form li .el-button { grid-column: 2; grid-row: 1 / 3; }
.alt-text-form strong { overflow-wrap: anywhere; }
</style>
