<template>
    <div class="word-version-picker">
        <ElButton native-type="button" link type="primary" :aria-expanded="expanded" :aria-controls="optionsId" @click="toggle">
            选择{{ sideLabel }}版本
        </ElButton>
        <span> {{ selected?.label || '当前稿' }}</span>
        <div :id="optionsId" v-show="expanded" class="word-version-picker__options">
            <select :value="selected?.key || ''" :aria-label="sideLabel + '版本'" @change="choose($event.target.value)">
                <option value="">当前稿</option>
                <option v-if="selected && !choices.some(choice => choice.key === selected.key)" :value="selected.key">{{ selected.label }}</option>
                <option v-for="choice in choices" :key="choice.key" :value="choice.key">{{ choice.label }}</option>
            </select>
            <span v-if="loading" role="status">正在读取归档版本…</span>
            <span v-else-if="error" role="alert">{{ error }} <ElButton link native-type="button" @click="load">重试</ElButton></span>
            <span v-else-if="!choices.length">暂无可比较的归档版本。</span>
        </div>
    </div>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef, useId } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { archivedDocumentVersionChoices } from '@/utils/documentRevisionChoices.js';

/** 版本面板打开时才查询保存记录，保留原有当前稿选择。@author WangYunL */
const props = defineProps({ fileId: { type: String, required: true }, sideLabel: { type: String, required: true } });
const selected = defineModel({ type: Object, default: null });
const optionsId = useId();
const expanded = ref(false);
const loading = ref(false);
const choices = shallowRef([]);
const error = ref('');
let pending;
let loaded = false;

function cancel() {
    pending?.abort();
    pending = undefined;
    loading.value = false;
}

async function load() {
    cancel();
    const current = new AbortController();
    pending = current;
    loading.value = true;
    error.value = '';
    try {
        const result = await request(`documents/${encode(props.fileId)}/versions`, { signal: current.signal });
        if (pending !== current) return;
        if (!Array.isArray(result)) throw new Error('未取得有效的版本列表。');
        choices.value = archivedDocumentVersionChoices(result);
        loaded = true;
    } catch (failure) {
        if (pending === current) error.value = message(failure, '暂时无法读取归档版本。');
    } finally {
        if (pending === current) {
            pending = undefined;
            loading.value = false;
        }
    }
}

function toggle() {
    expanded.value = !expanded.value;
    if (!expanded.value) cancel();
    else if (!loaded) void load();
}

function choose(key) {
    if (key === selected.value?.key) return;
    selected.value = choices.value.find(choice => choice.key === key) || null;
}

onBeforeUnmount(cancel);
</script>

<style scoped>
/* 版本说明允许在选稿卡片内完整换行。@author WangYunL */
.word-version-picker { min-width: 0; overflow-wrap: anywhere; font-size: 12px; }
.word-version-picker__options { display: grid; gap: 3px; }
.word-version-picker__options select {
    width: 100%; min-width: 0; padding: 4px; color: var(--office-ink);
    background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px;
}
</style>
