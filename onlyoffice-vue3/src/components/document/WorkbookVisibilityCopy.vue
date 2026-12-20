<template>
    <details class="visibility-copy">
        <summary>批量调整工作表可见性</summary>
        <fieldset :disabled="disabled || working">
            <legend>副本中的工作表状态</legend>
            <p class="form-help">至少保留一张可见工作表。隐藏的工作表及其数据仍随副本保留。</p>
            <ul>
                <li v-for="(sheet, index) in sheets" :key="sheet.name">
                    <label>
                        <span>{{ sheet.name }}</span>
                        <select :aria-label="sheet.name + '的可见性'" :value="targets.get(index) || sheet.visibility"
                            @change="setTarget(index, $event.target.value)">
                            <option value="VISIBLE">可见</option>
                            <option value="HIDDEN">隐藏</option>
                            <option value="VERY_HIDDEN">深度隐藏</option>
                        </select>
                    </label>
                </li>
            </ul>
            <p role="status">已调整 {{ targets.size }} 张 · 副本中 {{ visibleCount }} 张可见</p>
            <div class="visibility-copy__actions">
                <ElButton :disabled="!targets.size" @click="reset">重置调整</ElButton>
                <ElButton type="primary" :disabled="!revision || !targets.size || !visibleCount" :loading="working"
                    @click="download">下载可见性副本 XLSX</ElButton>
            </div>
        </fieldset>
        <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 只提交状态有变化的工作表，并使用检查快照的版本。@author WangYunL */
const props = defineProps({
    file: { type: Object, required: true },
    sheets: { type: Array, required: true },
    revision: { type: String, required: true },
    disabled: Boolean
});
const emit = defineEmits(['stale']);
const targets = ref(new Map());
const working = ref(false);
const notice = ref('');
const error = ref('');
const visibleCount = computed(() => props.sheets.filter((sheet, index) => (targets.value.get(index) || sheet.visibility) === 'VISIBLE').length);
let operation;

function setTarget(index, visibility) {
    if (visibility === props.sheets[index].visibility) targets.value.delete(index);
    else targets.value.set(index, visibility);
    notice.value = '';
    error.value = '';
}

function reset() {
    targets.value.clear();
    notice.value = '';
    error.value = '';
}

async function download() {
    if (working.value || props.disabled || !props.revision || !targets.value.size || !visibleCount.value) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    notice.value = '';
    error.value = '';
    try {
        const changes = [...targets.value].map(([index, visibility]) => ({ index, visibility }));
        await downloadAttachment('documents/' + encode(props.file.id) + '/workbook-structure/visibility-copy',
            '工作表可见性副本.xlsx', current.signal, { method: 'POST', json: { revision: props.revision, changes } });
        if (!current.signal.aborted) notice.value = '工作表可见性副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            error.value = message(failure, '暂时无法下载工作表可见性副本');
            if (failure?.status === 409) emit('stale');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(() => operation?.abort());
</script>

<style scoped>
.visibility-copy { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px; }
.visibility-copy summary { cursor: pointer; }
.visibility-copy fieldset { border: 0; padding: 0; margin: 8px 0 0; min-width: 0; }
.visibility-copy ul { list-style: none; margin: 8px 0; padding: 0; max-height: 30dvh; overflow: auto; }
.visibility-copy li { padding: 6px 0; border-bottom: 1px solid var(--office-line); }
.visibility-copy label { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; gap: 8px; }
.visibility-copy label span { overflow-wrap: anywhere; }
.visibility-copy select { color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; padding: 4px; }
.visibility-copy__actions { display: flex; flex-wrap: wrap; gap: 8px; }
.visibility-copy__actions :deep(.el-button) { margin: 0; }
</style>
