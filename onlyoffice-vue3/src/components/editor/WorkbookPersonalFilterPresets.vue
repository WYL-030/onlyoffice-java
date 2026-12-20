<template>
    <ElDialog v-model="visible" title="个人筛选预设" width="min(620px, calc(100% - 28px))" append-to-body>
        <p class="form-help">保存到当前工作台账号。已应用的关键词也会随预设保存。</p>
        <p v-if="loading" role="status">正在读取预设…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <ElButton v-if="error" link :disabled="busy" @click="load">刷新列表</ElButton>
        <ul v-if="entries.length" class="personal-filter-presets" aria-label="个人筛选预设列表">
            <li v-for="entry in entries" :key="entry.key">
                <strong>{{ entry.name }}</strong>
                <ElButton link type="primary" :disabled="disabled || busy" :aria-label="'应用预设 ' + entry.name"
                    @click="apply(entry)">应用</ElButton>
                <ElButton link :disabled="disabled || busy" :aria-label="'编辑预设 ' + entry.name" @click="edit(entry)">编辑</ElButton>
                <ElPopconfirm title="移除这条个人筛选预设？" @confirm="remove(entry)">
                    <template #reference>
                        <ElButton link :disabled="busy" :aria-label="'移除预设 ' + entry.name">移除</ElButton>
                    </template>
                </ElPopconfirm>
            </li>
        </ul>
        <p v-else-if="!loading && !error" role="status">还没有已保存的预设。</p>
        <form class="personal-filter-presets__form" @submit.prevent="save">
            <label for="workbook-saved-preset-name">预设名称</label>
            <ElInput id="workbook-saved-preset-name" v-model.trim="name" maxlength="48" :disabled="busy" />
            <ElButton native-type="submit" type="primary" :disabled="!name || busy || disabled">
                {{ editing ? '更新为当前条件' : '保存当前条件' }}
            </ElButton>
            <ElButton v-if="editing" :disabled="busy" @click="cancelEdit">取消编辑</ElButton>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput, ElPopconfirm } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 个人预设按需读取，磁盘 JSON 导入和账号预设应用使用相同的校验。@author WangYunL */
const props = defineProps({
    snapshot: { type: Function, required: true },
    applyPreset: { type: Function, required: true },
    disabled: Boolean
});
const path = 'workbook-filter-presets';
const controller = new AbortController();
const visible = ref(false);
const entries = shallowRef([]);
const loading = ref(false);
const working = ref(false);
const busy = computed(() => loading.value || working.value);
const error = ref('');
const editing = shallowRef(null);
const name = ref('');

function cancelEdit() {
    editing.value = null;
    name.value = '';
}

function edit(entry) {
    editing.value = entry;
    name.value = entry.name;
    error.value = '';
}

async function load() {
    if (busy.value) return;
    loading.value = true;
    error.value = '';
    try {
        entries.value = await request(path, { signal: controller.signal });
        cancelEdit();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法读取个人筛选预设。');
    } finally {
        loading.value = false;
    }
}

function show() {
    visible.value = true;
    void load();
}

function version(entry) { return { key: entry.key, savedAt: entry.savedAt }; }

async function save() {
    if (busy.value || !name.value || props.disabled) return;
    const preset = props.snapshot();
    if (!preset) return;
    const previous = editing.value;
    working.value = true;
    error.value = '';
    try {
        const entry = await request(previous ? path + '/update' : path, {
            method: 'POST', signal: controller.signal,
            json: { name: name.value, preset, ...(previous ? version(previous) : {}) }
        });
        entries.value = [entry, ...entries.value.filter(item => item.key !== entry.key && item.key !== previous?.key)];
        cancelEdit();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法保存个人筛选预设。');
    } finally {
        working.value = false;
    }
}

async function remove(entry) {
    if (busy.value) return;
    working.value = true;
    error.value = '';
    try {
        await request(path + '/remove', { method: 'POST', json: version(entry), signal: controller.signal });
        entries.value = entries.value.filter(item => item.key !== entry.key);
        if (editing.value?.key === entry.key) cancelEdit();
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '无法移除个人筛选预设。');
    } finally {
        working.value = false;
    }
}

async function apply(entry) {
    if (busy.value || props.disabled) return;
    working.value = true;
    error.value = '';
    try {
        await props.applyPreset(entry.preset);
        visible.value = false;
    } catch (failure) {
        error.value = message(failure, '无法应用个人筛选预设。');
    } finally {
        working.value = false;
    }
}

onBeforeUnmount(() => controller.abort());
defineExpose({ show });
</script>

<style scoped>
/* 长名称可以换行，按钮保持可点击。@author WangYunL */
.personal-filter-presets { list-style: none; padding: 0; max-height: 38dvh; overflow: auto; }
.personal-filter-presets li { display: flex; align-items: center; gap: 8px; padding: 6px 0; border-bottom: 1px solid var(--office-line); }
.personal-filter-presets strong { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.personal-filter-presets__form { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 12px; }
.personal-filter-presets__form .el-input { flex: 1 1 140px; }
</style>
