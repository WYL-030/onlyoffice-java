<template>
    <ElDialog v-model="visible" title="常用视图" class="document-dialog" width="min(630px, calc(100% - 24px))"
        append-to-body destroy-on-close :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy">
        <form v-if="settings" class="saved-view__form" @submit.prevent="save">
            <p class="form-help">当前条件 · {{ describe(settings) }}</p>
            <label>视图名称 <input v-model.trim="name" maxlength="48" placeholder="例如 待阅 PDF" :disabled="busy"></label>
            <ElButton type="primary" native-type="submit" :disabled="!name || busy || !ready || entries.length >= 20">
                保存当前筛选
            </ElButton>
        </form>
        <p v-if="loading" role="status">正在读取常用视图…</p>
        <p v-else-if="ready && !entries.length" class="form-help">还没有保存的视图。</p>
        <p v-if="entries.length >= 20" class="form-help">已保存 20 个视图。</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <p v-if="error" class="document-dialog__error" role="alert">
            {{ error }} <ElButton v-if="!ready" link :disabled="loading" @click="load">重新读取</ElButton>
        </p>
        <ul v-if="entries.length" class="saved-view__list" aria-label="已保存的视图">
            <li v-for="entry in entries" :key="entry.id">
                <div><strong>{{ entry.name }}</strong><small>{{ describe(entry.settings) }}</small></div>
                <ElButton :disabled="busy" :aria-label="'应用视图 ' + entry.name" @click="useView(entry)">应用</ElButton>
                <ElButton link :disabled="busy" :aria-label="'移除视图 ' + entry.name" @click="remove(entry)">移除</ElButton>
            </li>
        </ul>
        <template #footer><ElButton :disabled="busy" @click="visible = false">关闭</ElButton></template>
    </ElDialog>
</template>

<script setup>
import { ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, post, request } from '@/api/http.js';

/** 每次打开从服务端读取个人视图，依赖的目录和标签由文件库核对。@author WangYunL */
const props = defineProps({ apply: { type: Function, required: true }, describe: { type: Function, required: true } });
const visible = ref(false);
const settings = shallowRef(null);
const entries = shallowRef([]);
const name = ref('');
const ready = ref(false);
const loading = ref(false);
const busy = ref(false);
const error = ref('');
const notice = ref('');
const endpoint = 'library-saved-views';
let revision = 0;

function show(current) {
    settings.value = current;
    name.value = '';
    entries.value = [];
    ready.value = false;
    notice.value = '';
    visible.value = true;
    void load();
}

async function load() {
    const version = ++revision;
    loading.value = true;
    error.value = '';
    try {
        const result = await request(endpoint);
        if (version === revision) {
            entries.value = result;
            ready.value = true;
        }
    } catch (failure) {
        if (version === revision) error.value = message(failure, '无法读取常用视图。');
    } finally {
        if (version === revision) loading.value = false;
    }
}

async function perform(action, fallback) {
    if (busy.value) return;
    busy.value = true;
    error.value = '';
    notice.value = '';
    try {
        await action();
    } catch (failure) {
        error.value = message(failure, fallback);
    } finally {
        busy.value = false;
    }
}

function save() {
    if (!name.value || !ready.value || entries.value.length >= 20) return;
    return perform(async () => {
        const saved = await post(endpoint, { name: name.value, settings: settings.value });
        entries.value = [...entries.value, saved].sort((left, right) => left.name.localeCompare(right.name, 'zh-CN'));
        name.value = '';
        notice.value = '已保存当前筛选。';
    }, '无法保存常用视图。');
}

function remove(entry) {
    return perform(async () => {
        await post(endpoint + '/' + encode(entry.id) + '/remove', {});
        entries.value = entries.value.filter(item => item.id !== entry.id);
        notice.value = '已移除视图。';
    }, '无法移除常用视图。');
}

function useView(entry) {
    return perform(async () => {
        await props.apply(entry.settings);
        visible.value = false;
    }, '无法应用常用视图。');
}

defineExpose({ show });
</script>

<style scoped>
.saved-view__form { display: flex; align-items: flex-end; flex-wrap: wrap; gap: 8px 12px; }
.saved-view__form p { flex: 1 0 100%; margin: 0; overflow-wrap: anywhere; }
.saved-view__form label { display: grid; gap: 4px; }
.saved-view__form input {
    width: min(230px, 62vw); padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 6px;
    color: var(--office-ink); background: var(--office-surface);
}
.saved-view__list { list-style: none; padding: 0; margin: 12px 0 0; max-height: 45dvh; overflow: auto; }
.saved-view__list li { display: flex; align-items: center; gap: 8px; padding: 8px 0; border-top: 1px solid var(--office-line); }
.saved-view__list li div { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.saved-view__list small { display: block; color: var(--office-muted); }
</style>
