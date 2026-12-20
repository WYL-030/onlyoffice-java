<template>
    <ElDialog v-model="visible" :title="fileIds.length ? '编辑文件标签' : '管理个人标签'" class="document-dialog"
        width="min(680px, calc(100% - 28px))" append-to-body :close-on-click-modal="!busy" :show-close="!busy"
        :close-on-press-escape="!busy">
        <details v-if="fileIds.length" class="tag-targets">
            <summary>本次选择 {{ fileIds.length }} 个文件</summary>
            <ul><li v-for="file in files" :key="file.id">{{ file.name }}</li></ul>
        </details>
        <form class="document-tag-form" @submit.prevent="save">
            <label>
                <span>标签名称</span>
                <input ref="nameField" v-model="draft.name" maxlength="64" placeholder="例如 待整理" required :disabled="busy">
            </label>
            <label>
                <span>标签颜色</span>
                <select v-model="draft.color" :disabled="busy">
                    <option v-for="color in colors" :key="color.key" :value="color.key">{{ color.label }}</option>
                </select>
            </label>
            <div class="tag-actions">
                <ElButton v-if="editing" native-type="button" :disabled="busy" @click="resetDraft">取消修改</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="busy || !draft.name.trim()">{{ editing ? '保存修改' : '创建标签' }}</ElButton>
            </div>
        </form>
        <p v-if="operationError" class="document-dialog__error" role="alert">{{ operationError }}</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }} <ElButton link @click="refresh()">刷新标签</ElButton></p>
        <p v-else-if="loading && !tags.length" class="form-help" role="status">正在读取标签…</p>
        <p v-else-if="!tags.length" class="form-help">暂无个人标签。</p>
        <ul v-if="tags.length" class="tag-entries" aria-label="个人标签列表">
            <li v-for="tag in tags" :key="tag.id">
                <div class="tag-entry">
                    <span class="document-tag" :data-color="tag.color">{{ tag.name }}</span>
                    <span class="form-help">{{ fileIds.length ? `已标记 ${selectedCount(tag)} / ${fileIds.length} 个所选文件` : `${tag.fileIds.length} 个文件` }}</span>
                </div>
                <div class="tag-actions">
                    <template v-if="fileIds.length">
                        <ElButton native-type="button" link type="primary" :disabled="busy || selectedCount(tag) === fileIds.length"
                            :aria-label="`添加标签 ${tag.name}`" @click="assign(tag, true)">添加到所选</ElButton>
                        <ElButton native-type="button" link :disabled="busy || !selectedCount(tag)"
                            :aria-label="`移除所选标签 ${tag.name}`" @click="assign(tag, false)">从所选移除</ElButton>
                    </template>
                    <ElButton link native-type="button" :disabled="busy" :aria-label="`编辑标签 ${tag.name}`" @click="edit(tag)">编辑</ElButton>
                    <ElButton v-if="!fileIds.length" link native-type="button" type="danger" :disabled="busy"
                        :aria-label="`删除标签 ${tag.name}`" @click="remove(tag)">删除</ElButton>
                </div>
            </li>
        </ul>
        <template #footer><ElButton native-type="button" :disabled="busy" @click="visible = false">关闭</ElButton></template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, reactive, ref } from 'vue';
import { ElButton, ElDialog, ElMessageBox } from 'element-plus';
import { encode, message, post } from '@/api/http.js';

/** 同一个弹窗维护个人标签，以及单份或多份文件的标签关系。@author WangYunL */
const props = defineProps({
    tags: { type: Array, default: () => [] },
    loading: Boolean,
    error: String,
    refresh: { type: Function, required: true }
});
const colors = [
    { key: 'blue', label: '蓝色' }, { key: 'green', label: '绿色' }, { key: 'orange', label: '橙色' },
    { key: 'purple', label: '紫色' }, { key: 'rose', label: '玫红' }, { key: 'slate', label: '灰色' }
];
const visible = ref(false);
const busy = ref(false);
const files = ref([]);
const editing = ref('');
const draft = reactive({ name: '', color: 'blue' });
const nameField = ref(null);
const operationError = ref('');
const fileIds = computed(() => files.value.map(file => file.id));
const endpoint = 'document-tags';

function resetDraft() {
    editing.value = '';
    draft.name = '';
    draft.color = 'blue';
}

function show(targets = []) {
    files.value = [...targets];
    operationError.value = '';
    resetDraft();
    visible.value = true;
}

function selectedCount(tag) {
    return fileIds.value.filter(id => tag.fileIds.includes(id)).length;
}

function edit(tag) {
    editing.value = tag.id;
    draft.name = tag.name;
    draft.color = tag.color;
    void nextTick(() => nameField.value?.focus());
}

async function perform(path, data) {
    if (busy.value) return false;
    operationError.value = '';
    busy.value = true;
    try {
        await post(path, data);
        await props.refresh();
        return true;
    } catch (failure) {
        operationError.value = message(failure, '标签未能保存，请重试。');
        return false;
    } finally {
        busy.value = false;
    }
}

async function save() {
    const name = draft.name.trim();
    if (!name) return;
    if ([...name].length > 32) {
        operationError.value = '标签名称最多 32 个字符。';
        return;
    }
    const path = editing.value ? `${endpoint}/${encode(editing.value)}/rename` : endpoint;
    if (await perform(path, { name, color: draft.color })) resetDraft();
}

function assign(tag, assigned) {
    void perform(`${endpoint}/${encode(tag.id)}/files`, { fileIds: fileIds.value, assigned });
}

async function remove(tag) {
    const accepted = await ElMessageBox.confirm(`删除「${tag.name}」及其文件关联？`, '删除个人标签', {
        confirmButtonText: '删除标签', cancelButtonText: '取消', type: 'warning'
    }).then(() => true, () => false);
    if (accepted && await perform(`${endpoint}/${encode(tag.id)}/remove`, {})) {
        if (editing.value === tag.id) resetDraft();
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 标签编辑独立保留名称与批量应用操作，较窄视口下自然换行。@author WangYunL */
.tag-targets { margin-bottom: 12px; color: var(--office-muted); }
.tag-targets summary { cursor: pointer; }
.tag-targets ul { margin-block: 6px; max-height: 130px; overflow: auto; overflow-wrap: anywhere; }
.document-tag-form { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; align-items: end; gap: 8px; margin-bottom: 12px; }
.document-tag-form label { display: grid; min-width: 0; gap: 4px; }
.document-tag-form :is(input, select) { min-height: 32px; min-width: 0; }
.tag-entries { display: grid; list-style: none; margin: 10px 0 0; padding: 0; max-height: 44vh; overflow: auto; }
.tag-entries > li { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 6px 12px; padding: 7px 0; border-top: 1px solid var(--office-line); }
.tag-entry, .tag-actions { display: flex; gap: 6px 10px; align-items: center; flex-wrap: wrap; min-width: 0; }
.tag-actions :deep(.el-button) { margin: 0; }
@media (max-width: 530px) { .document-tag-form { grid-template-columns: minmax(0, 1fr) auto; } }
</style>
