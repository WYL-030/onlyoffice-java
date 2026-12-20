<template>
    <ElDialog v-model="visible" :title="title" width="min(515px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving">
        <form class="document-dialog__stack folder-action" @submit.prevent="submit">
            <p v-if="target || actions === 'create'" class="folder-action__location">{{ targetPath }}</p>
            <p v-else-if="actions === 'files'" class="folder-action__location">{{ files.length === 1 ? files[0].name : `已选 ${files.length} 个文件` }}</p>
            <label v-if="actions === 'create' || actions === 'rename'" for="shared-folder-name">文件夹名称
                <ElInput id="shared-folder-name" v-model="name" maxlength="80" :disabled="saving" />
            </label>
            <label v-else-if="actions === 'move' || actions === 'files'" for="shared-folder-target">目标位置
                <ElSelect id="shared-folder-target" v-model="destination" aria-label="目标位置" filterable fit-input-width :disabled="saving">
                    <ElOption v-for="item in choices" :key="item.id" :label="item.label" :value="item.id">
                        <span class="folder-action__option" :title="item.label">{{ item.label }}</span>
                    </ElOption>
                </ElSelect>
            </label>
            <p v-else class="form-help">仅可移除没有子文件夹和关联文件的空文件夹。</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                <ElButton :type="actions === 'remove' ? 'danger' : 'primary'" native-type="submit" :loading="saving" :disabled="!ready">
                    {{ actions === 'remove' ? '移除空文件夹' : actions === 'move' || actions === 'files' ? '确认移动' : '保存' }}
                </ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput, ElOption, ElSelect } from 'element-plus';
import { encode, message, post } from '@/api/http.js';
import { libraryFolderPath, libraryRoot } from '@/hooks/useLibraryFolders.js';
import { newOperation } from '@/utils/operationId.js';

/** 目录管理和文件移动共用目标选择，打开时记录并发核对所需的位置。@author WangYunL */
const props = defineProps({ folders: { type: Array, default: () => [] }, locations: { type: Object, default: () => ({}) } });
const emit = defineEmits(['changed']);
const labels = { create: '新建共享文件夹', rename: '重命名文件夹', move: '移动文件夹', files: '移到文件夹', remove: '移除空文件夹' };
const successText = { create: '已新建共享文件夹。', rename: '文件夹已重命名。', move: '文件夹已移动。', files: '文件已移动。', remove: '空文件夹已移除。' };
const visible = ref(false);
const actions = ref('create');
const target = shallowRef(null);
const files = shallowRef([]);
const parentId = ref(libraryRoot);
const destination = ref('');
const name = ref('');
const error = ref('');
const saving = ref(false);
let operationId;
let fileMoves = [];

const title = computed(() => labels[actions.value]);
const byId = computed(() => new Map(props.folders.map(folder => [folder.id, folder])));
const folderPath = id => libraryFolderPath(id, byId.value);
const targetPath = computed(() => {
    const id = target.value?.id || (actions.value === 'create' ? parentId.value : '');
    return folderPath(id).map(folder => folder.name).join(' / ') || (id === libraryRoot ? '根目录' : target.value?.name || '');
});
const choices = computed(() => {
    const movingFolder = actions.value === 'move';
    const options = props.folders.map(folder => ({ id: folder.id, path: folderPath(folder.id) }))
        .filter(item => !movingFolder || !item.path.some(folder => folder.id === target.value?.id))
        .map(item => ({ id: item.id, label: item.path.map(folder => folder.name).join(' / ') }))
        .sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'));
    return [{ id: libraryRoot, label: movingFolder ? '根目录' : '未归档' }, ...options];
});
const ready = computed(() => {
    if (saving.value) return false;
    if (['create', 'rename'].includes(actions.value)) return !!name.value.trim();
    if (['move', 'files'].includes(actions.value)) return choices.value.some(item => item.id === destination.value);
    return !!target.value;
});

function show(action, options = {}) {
    actions.value = action;
    target.value = options.folder || null;
    files.value = options.files || [];
    fileMoves = files.value.map(file => ({ fileId: file.id, expectedFolderId: props.locations[file.id] || libraryRoot }));
    parentId.value = options.parentId || libraryRoot;
    destination.value = '';
    name.value = action === 'rename' ? target.value.name : '';
    operationId = newOperation();
    error.value = '';
    visible.value = true;
}

async function submit() {
    if (!ready.value) return;
    saving.value = true;
    error.value = '';
    const action = actions.value;
    const endpoint = 'document-folders';
    try {
        let next;
        if (action === 'create') {
            const result = await post(endpoint, { parentId: parentId.value, name: name.value.trim(), operationId });
            next = result.id;
        } else if (action === 'files') {
            await post(endpoint + '/files/move', { folderId: destination.value, files: fileMoves });
        } else {
            const folder = target.value;
            const bodies = {
                rename: { name: name.value.trim(), expectedName: folder.name },
                move: { parentId: destination.value, expectedParentId: folder.parentId },
                remove: { expectedName: folder.name }
            };
            await post(`${endpoint}/${encode(folder.id)}/${action}`, bodies[action]);
            if (action === 'remove') next = folder.parentId;
        }
        visible.value = false;
        emit('changed', { action, next, text: successText[action] });
    } catch (failure) {
        error.value = message(failure, '共享文件夹操作失败，请重试。');
    } finally {
        saving.value = false;
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 在模态框内完整展示嵌套路径和长名称。@author WangYunL */
.folder-action__location, .folder-action__option { margin: 0; color: var(--office-ink); overflow-wrap: anywhere; }
.folder-action .form-help { margin: 0; }
</style>
