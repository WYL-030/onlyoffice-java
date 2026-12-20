<template>
    <details class="workbook-print-presets" @toggle="open">
        <summary>展开个人打印预设</summary>
        <p v-if="loading" role="status">正在读取打印预设…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <ElButton v-if="error" link :disabled="loading || working" @click="refresh">刷新预设</ElButton>
        <ul v-if="entries?.length" aria-label="个人打印预设">
            <li v-for="preset in entries" :key="preset.key">
                <strong>{{ preset.name }}</strong>
                <span>{{ preset.options.sheets ? `多表 · ${preset.options.sheets.length} 张` : preset.options.sheet }}</span>
                <ElButton link :disabled="disabled || working" :aria-label="`应用预设 ${preset.name}`"
                    @click="emit('apply', preset.options)">应用</ElButton>
                <ElButton link :disabled="disabled || working" :aria-label="`编辑预设 ${preset.name}`"
                    @click="edit(preset)">编辑</ElButton>
                <ElPopconfirm title="移除这条个人打印预设？" @confirm="remove(preset)">
                    <template #reference>
                        <ElButton link :disabled="disabled || working" :aria-label="`移除预设 ${preset.name}`">移除</ElButton>
                    </template>
                </ElPopconfirm>
            </li>
        </ul>
        <p v-if="entries && !entries.length" class="form-help">还没有此工作簿的打印预设。</p>
        <p v-if="editing" role="status">正在编辑「{{ editing.name }}」</p>
        <div class="workbook-print-presets__actions">
            <label>预设名称 <input v-model.trim="name" :disabled="working" aria-label="打印预设名称" maxlength="48"></label>
            <ElButton :disabled="!name || !single || disabled || loading || working" @click="save(single)">
                {{ editing ? '更新为当前单表设置' : '保存单表预设' }}
            </ElButton>
            <ElButton :disabled="!name || !batch || disabled || loading || working" @click="save(batch)">
                {{ editing ? '更新为当前合并设置' : '保存合并预设' }}
            </ElButton>
            <ElButton v-if="editing" :disabled="!name || name === editing.name || disabled || loading || working"
                @click="save()">仅修改名称</ElButton>
            <ElButton v-if="editing" :disabled="working" @click="cancelEdit">取消编辑</ElButton>
        </div>
        <WorkbookPrintPresetTransfer v-if="sources.length && targetSheets.length" :file-id="fileId" :revision="revision"
            :sources="sources" :target-sheets="targetSheets" :disabled="disabled || loading || working"
            @copied="includeCopiedPreset" />
    </details>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElPopconfirm } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import WorkbookPrintPresetTransfer from './WorkbookPrintPresetTransfer.vue';

/** 仅在用户打开面板时读取个人预设，存储故障不影响打印。@author WangYunL */
const props = defineProps({
    fileId: { type: String, required: true },
    revision: { type: String, required: true },
    single: { type: Object, default: null },
    batch: { type: Object, default: null },
    sources: { type: Array, default: () => [] },
    targetSheets: { type: Array, default: () => [] },
    disabled: Boolean
});
const emit = defineEmits(['apply']);
const entries = shallowRef(null);
const editing = shallowRef(null);
const name = ref('');
const loading = ref(false);
const working = ref(false);
const error = ref('');
const controller = new AbortController();

function path() {
    return `documents/${encode(props.fileId)}/workbook-print/presets`;
}

function open(event) {
    if (!event.target.open || entries.value || loading.value || working.value) return;
    void load();
}

async function load() {
    loading.value = true;
    error.value = '';
    try {
        entries.value = await request(path(), { signal: controller.signal });
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法读取打印预设。');
    } finally {
        loading.value = false;
    }
}

function refresh() {
    cancelEdit();
    void load();
}

/** 编辑时先恢复该预设的选项，改名可以沿用服务端已保存的设置。@author WangYunL */
function edit(preset) {
    editing.value = preset;
    name.value = preset.name;
    error.value = '';
    emit('apply', preset.options);
}

function cancelEdit() {
    editing.value = null;
    name.value = '';
}

async function save(options) {
    if (!name.value || (!options && !editing.value) || props.disabled || loading.value || working.value) return;
    working.value = true;
    error.value = '';
    const previous = editing.value;
    const json = { revision: props.revision, name: name.value, options };
    if (previous) {
        json.key = previous.key;
        json.savedAt = previous.savedAt;
    }
    try {
        const preset = await request(previous ? path() + '/update' : path(), {
            method: 'POST', json, signal: controller.signal
        });
        entries.value = [preset, ...(entries.value ?? []).filter(item => item.key !== preset.key && item.key !== previous?.key)];
        cancelEdit();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法保存打印预设。');
    } finally {
        working.value = false;
    }
}

async function remove(preset) {
    if (props.disabled || working.value) return;
    working.value = true;
    error.value = '';
    try {
        await request(path() + '/remove', {
            method: 'POST', json: { key: preset.key, savedAt: preset.savedAt }, signal: controller.signal
        });
        entries.value = entries.value.filter(item => item.key !== preset.key);
        if (editing.value?.key === preset.key) cancelEdit();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法移除打印预设。');
    } finally {
        working.value = false;
    }
}

/** 复制成功后刷新已有列表中的同一记录，不自动应用到当前打印稿。@author WangYunL */
function includeCopiedPreset(preset) {
    entries.value = [preset, ...(entries.value ?? []).filter(item => item.key !== preset.key)];
}

onBeforeUnmount(() => controller.abort());
</script>

<style scoped>
.workbook-print-presets { margin: 12px 0; }
.workbook-print-presets summary { cursor: pointer; }
.workbook-print-presets li span { margin-inline: 8px; }
.workbook-print-presets__actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-block: 8px; }
.workbook-print-presets__actions input { max-width: 48vw; }
</style>
