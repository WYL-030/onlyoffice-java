<template>
    <ElDialog v-model="visible" title="批量复制到文件夹" width="min(560px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy">
        <div class="document-dialog__stack folder-batch-copy">
            <label for="batch-copy-folder">目标文件夹</label>
            <ElSelect id="batch-copy-folder" v-model="targetId" filterable fit-input-width popper-class="document-copy-folder-options"
                placeholder="选择共享文件夹" :disabled="attempted" no-match-text="没有匹配的文件夹">
                <ElOption v-for="folder in choices" :key="folder.id" :value="folder.id" :label="folder.label" :title="folder.label" />
            </ElSelect>
            <p v-if="target" class="form-help">{{ target.label }}</p>
            <p v-if="!attempted" class="form-help">保留原件，目标目录内同名副本会自动加编号。</p>
            <p role="status" class="form-help">{{ attempted ? `已复制 ${completed} 项，待处理 ${pending.length} 项。` : `已选择 ${files.length} 个文件。` }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <ul class="folder-batch-copy__files" aria-label="批量复制的文件">
                <li v-for="item in files" :key="item.id">
                    <strong>{{ item.expectedName }}</strong>
                    <template v-if="results.has(item.id)">
                        <span v-if="results.get(item.id).status === 201" class="form-help">副本：{{ results.get(item.id).copyName }}</span>
                        <span v-else class="document-dialog__error">{{ results.get(item.id).message || '文件暂未完成复制。' }}</span>
                    </template>
                </li>
            </ul>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton :disabled="busy" @click="visible = false">{{ attempted ? '关闭' : '取消' }}</ElButton>
                <ElButton v-if="completed" :disabled="busy" @click="openFolder">打开目标文件夹</ElButton>
                <ElButton v-if="pending.length" type="primary" :loading="busy" :disabled="!target" @click="copy">
                    {{ attempted ? '重试待处理项' : '复制文件' }}
                </ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElOption, ElSelect } from 'element-plus';
import { encode, message, post } from '@/api/http.js';
import { libraryFolderPath } from '@/hooks/useLibraryFolders.js';
import { newOperation } from '@/utils/operationId.js';

/** 冻结本次确认的文件和目标位置，只重试待处理文件并沿用原操作标识。@author WangYunL */
const props = defineProps({ folders: { type: Array, default: () => [] } });
const emit = defineEmits(['copied', 'open-folder']);
const visible = ref(false);
const busy = ref(false);
const attempted = ref(false);
const selectedTarget = shallowRef(null);
const targetId = ref('');
const files = shallowRef([]);
const results = shallowRef(new Map());
const error = ref('');
let operationId;

const choices = computed(() => {
    const byId = new Map(props.folders.map(folder => [folder.id, folder]));
    return props.folders.map(folder => ({
        id: folder.id,
        label: libraryFolderPath(folder.id, byId).map(part => part.name).join(' / ')
    })).sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'));
});
const target = computed(() => selectedTarget.value || choices.value.find(folder => folder.id === targetId.value));
const pending = computed(() => files.value.filter(file => results.value.get(file.id)?.status !== 201));
const completed = computed(() => files.value.length - pending.value.length);

function show(selected) {
    if (!selected.length || busy.value) return;
    files.value = selected.map(file => ({ id: file.id, expectedName: file.name }));
    targetId.value = '';
    selectedTarget.value = null;
    results.value = new Map();
    error.value = '';
    attempted.value = false;
    operationId = newOperation();
    visible.value = true;
}

async function copy() {
    if (busy.value || !target.value || !pending.value.length) return;
    selectedTarget.value = target.value;
    const requested = pending.value;
    busy.value = true;
    attempted.value = true;
    error.value = '';
    try {
        const rows = await post(`document-folders/${encode(selectedTarget.value.id)}/copy-batch`, { operationId, files: requested });
        const byId = new Map(rows.map(row => [row.id, row]));
        if (byId.size !== requested.length || requested.some(file => !byId.has(file.id))) {
            throw new Error('未能核对批量复制结果，请重试待处理项。');
        }
        results.value = new Map([...results.value, ...byId]);
        if (rows.some(row => row.status === 201)) emit('copied');
    } catch (failure) {
        error.value = message(failure, '批量复制暂不可用，请重试。');
    } finally {
        busy.value = false;
    }
}

function openFolder() {
    visible.value = false;
    emit('open-folder', target.value.id);
}

defineExpose({ show });
</script>

<style scoped>
/* 文件名、副本名称与完整路径均可在窄屏换行。@author WangYunL */
.folder-batch-copy { overflow-wrap: anywhere; }
.folder-batch-copy__files { display: grid; gap: 8px; max-height: 43dvh; overflow: auto; padding-inline-start: 24px; margin: 0; }
.folder-batch-copy__files li span { display: block; margin-top: 3px; }
</style>
