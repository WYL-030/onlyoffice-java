<template>
    <details class="print-preset-transfer">
        <summary>从其他工作簿复制预设</summary>
        <div class="print-preset-transfer__controls">
            <label>来源工作簿
                <select v-model="sourceId" :disabled="disabled || saving" aria-label="预设来源工作簿">
                    <option value="">请选择</option>
                    <option v-for="book in sources" :key="book.id" :value="book.id">{{ book.name }}</option>
                </select>
            </label>
            <label v-if="presets.length">来源预设
                <select v-model="presetKey" :disabled="disabled || saving" aria-label="来源预设">
                    <option value="">请选择</option>
                    <option v-for="entry in presets" :key="entry.key" :value="entry.key">{{ entry.name }}</option>
                </select>
            </label>
        </div>
        <p v-if="loading" role="status">正在读取来源工作簿的个人预设…</p>
        <p v-else-if="sourceId && !presets.length && !error" class="form-help">该工作簿没有可复制的个人预设。</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="preset">
            <ol aria-label="预设工作表对应关系">
                <li v-for="item in mapping" :key="item.source">
                    <label>{{ item.source }}
                        <select v-model="item.target" :disabled="disabled || saving" :aria-label="`对应工作表 ${item.source}`">
                            <option value="">请选择目标工作表</option>
                            <option v-for="sheet in targetSheets" :key="sheet" :value="sheet">{{ sheet }}</option>
                        </select>
                    </label>
                </li>
            </ol>
            <p v-if="invalidMapping" class="form-help">请为每张来源工作表选择不同的目标工作表。</p>
            <div class="print-preset-transfer__controls">
                <label>新预设名称 <input v-model.trim="name" :disabled="saving" aria-label="复制后的预设名称" maxlength="48"></label>
                <ElButton :disabled="disabled || saving || invalidMapping || !name" :loading="saving" @click="copy">
                    复制到当前工作簿
                </ElButton>
            </div>
        </template>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message, request } from '@/api/http.js';

/** 跨文件仅复制个人打印选项，源预设与两份原工作簿均保留。@author WangYunL */
const props = defineProps({
    fileId: { type: String, required: true },
    revision: { type: String, required: true },
    sources: { type: Array, required: true },
    targetSheets: { type: Array, required: true },
    disabled: Boolean
});
const emit = defineEmits(['copied']);
const sourceId = ref('');
const presetKey = ref('');
const presets = shallowRef([]);
const mapping = ref([]);
const name = ref('');
const error = ref('');
const notice = ref('');
const loading = ref(false);
const saving = ref(false);
const preset = computed(() => presets.value.find(entry => entry.key === presetKey.value));
const invalidMapping = computed(() => {
    const targets = mapping.value.map(item => item.target);
    return !targets.length || targets.some(target => !props.targetSheets.includes(target)) || new Set(targets).size !== targets.length;
});
let sourceRequest;
let saveRequest;

watch(sourceId, async id => {
    sourceRequest?.abort();
    presets.value = [];
    presetKey.value = '';
    error.value = '';
    notice.value = '';
    loading.value = Boolean(id);
    if (!id) return;
    const operation = new AbortController();
    sourceRequest = operation;
    try {
        const result = await request(`documents/${encode(id)}/workbook-print/presets`, { signal: operation.signal });
        operation.signal.throwIfAborted();
        presets.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '无法读取来源工作簿的打印预设。');
    } finally {
        if (!operation.signal.aborted) loading.value = false;
    }
});

watch(preset, value => {
    const sheets = value ? (value.options.sheets ?? [value.options.sheet]) : [];
    name.value = value?.name ?? '';
    mapping.value = sheets.map(source => ({
        source, target: props.targetSheets.find(sheet => sheet.toLocaleLowerCase() === source.toLocaleLowerCase()) ?? ''
    }));
    if (value) error.value = '';
});

function mappedOptions(options) {
    const targets = new Map(mapping.value.map(({ source, target }) => [source, target]));
    if (!options.sheets) return { ...options, sheet: targets.get(options.sheet) };
    const sheets = options.sheets.map(sheet => targets.get(sheet));
    const overrides = options.overrides?.map(item => ({ ...item, sheet: targets.get(item.sheet) }));
    return overrides?.length ? { sheets, overrides } : { sheets };
}

async function copy() {
    if (!preset.value || invalidMapping.value || !name.value || props.disabled || saving.value) return;
    saving.value = true;
    error.value = '';
    notice.value = '';
    const operation = new AbortController();
    saveRequest = operation;
    try {
        const result = await request(`documents/${encode(props.fileId)}/workbook-print/presets`, {
            method: 'POST',
            json: { revision: props.revision, name: name.value, options: mappedOptions(preset.value.options) },
            signal: operation.signal
        });
        operation.signal.throwIfAborted();
        presetKey.value = '';
        notice.value = `已复制「${result.name}」到当前工作簿。`;
        emit('copied', result);
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '无法复制打印预设。');
    } finally {
        if (!operation.signal.aborted) saving.value = false;
    }
}

onBeforeUnmount(() => {
    sourceRequest?.abort();
    saveRequest?.abort();
});
</script>

<style scoped>
.print-preset-transfer { margin: 10px 0; min-width: 0; }
.print-preset-transfer summary { cursor: pointer; }
.print-preset-transfer__controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 8px; }
.print-preset-transfer select, .print-preset-transfer input { max-width: 50vw; }
.print-preset-transfer li { overflow-wrap: anywhere; margin: 4px 0; }
</style>
