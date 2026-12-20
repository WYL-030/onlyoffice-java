<template>
    <section class="reading-bookmarks" aria-label="个人 PDF 书签">
        <div class="reading-bookmarks__actions">
            <strong>个人页书签</strong>
            <ElButton link @click="emit('close')">收起个人书签</ElButton>
        </div>
        <form class="reading-bookmarks__actions" @submit.prevent="save">
            <label>当前第 {{ page }} 页 <ElInput v-model.trim="title" aria-label="书签名称" maxlength="80"
                placeholder="留空使用页码" :disabled="working || !page" /></label>
            <ElButton native-type="submit" :disabled="working || !page">{{ current ? '更新当前页书签' : '添加当前页书签' }}</ElButton>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }} <ElButton link :disabled="working" @click="load">重试读取</ElButton></p>
        <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
        <div v-if="items.length" class="reading-bookmarks__actions">
            <span class="form-help" role="status">已选 {{ selectedItems.length }} / {{ pdfBookmarkLimit }} 条</span>
            <ElButton link :disabled="working || items.length > pdfBookmarkLimit" @click="selectAll">全选书签</ElButton>
            <ElButton link :disabled="working || !selectedItems.length" @click="selectedPages = new Set()">清空勾选</ElButton>
            <ElButton :disabled="working || !selectedItems.length" @click="emit('copy', selectedItems)">制作带书签副本</ElButton>
            <ElButton :disabled="working || !selectedItems.length" @click="emit('extract', selectedItems)">提取所选书签页</ElButton>
        </div>
        <p v-if="!working && !items.length && !error" class="form-help">这个版本还没有个人书签。</p>
        <ul v-else-if="items.length">
            <li v-for="item in items" :key="item.page">
                <input v-model="selectedPages" type="checkbox" :value="item.page" :aria-label="`勾选第 ${item.page} 页书签`"
                    :disabled="working || (!selectedPages.has(item.page) && selectedItems.length >= pdfBookmarkLimit)">
                <ElButton link type="primary" class="reading-bookmarks__jump" :aria-label="`跳到第 ${item.page} 页 ${item.label}`"
                    @click="emit('page', item.page)">{{ item.label }} · 第 {{ item.page }} 页</ElButton>
                <ElButton link :disabled="working" :aria-label="`移除第 ${item.page} 页书签`" @click="remove(item.page)">移除</ElButton>
            </li>
        </ul>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ElButton, ElInput } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { pdfBookmarkLimit } from '@/utils/pdfBookmarkLimits.js';

/** 每个面板只管理当前文件保存版本的个人书签。@author WangYunL */
const props = defineProps({ file: { type: Object, required: true }, page: { type: Number, required: true } });
const emit = defineEmits(['page', 'copy', 'extract', 'close']);
const items = ref([]);
const title = ref('');
const error = ref('');
const notice = ref('');
const working = ref(false);
const selectedPages = ref(new Set());
const selectedItems = computed(() => items.value.filter(item => selectedPages.value.has(item.page)));
const current = computed(() => items.value.find(item => item.page === props.page));
const path = computed(() => `documents/${encode(props.file.id)}/pdf-reading-bookmarks`);
let task;

watch([() => props.page, current], () => { title.value = current.value?.label || ''; });
watch(items, () => { selectedPages.value = new Set(selectedItems.value.map(item => item.page)); });

/** 副本按原物理页序排列，勾选状态不改动个人书签。@author WangYunL */
function selectAll() {
    if (items.value.length <= pdfBookmarkLimit) selectedPages.value = new Set(items.value.map(item => item.page));
}

async function run(work) {
    if (working.value) return;
    task = new AbortController();
    const { signal } = task;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        await work(signal);
    } catch (failure) {
        if (!signal.aborted) error.value = message(failure, '暂时无法处理个人书签，请重试。');
    } finally {
        if (!signal.aborted) working.value = false;
    }
}

function load() {
    return run(async signal => {
        const result = await request(`${path.value}?revision=${encode(props.file.updatedAt)}`, { signal });
        if (!signal.aborted) items.value = result;
    });
}

function save() {
    return run(async signal => {
        const result = await request(path.value, { method: 'POST', signal,
            json: { page: props.page, revision: props.file.updatedAt, label: title.value } });
        if (signal.aborted) return;
        items.value = [...items.value.filter(item => item.page !== result.page), result].sort((a, b) => a.page - b.page);
        notice.value = `已保存第 ${result.page} 页书签。`;
    });
}

function remove(page) {
    return run(async signal => {
        await request(`${path.value}/remove`, { method: 'POST', signal, json: { page, revision: props.file.updatedAt } });
        if (!signal.aborted) items.value = items.value.filter(item => item.page !== page);
    });
}

onMounted(load);
onBeforeUnmount(() => task?.abort());
</script>

<style scoped>
.reading-bookmarks { min-width: 0; margin-bottom: 8px; padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 8px; }
.reading-bookmarks__actions, .reading-bookmarks li { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 9px; }
.reading-bookmarks__actions label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.reading-bookmarks__actions :deep(.el-input) { width: min(180px, 100%); }
.reading-bookmarks ul { list-style: none; padding: 0; margin: 5px 0 0; max-height: 18dvh; overflow: auto; }
.reading-bookmarks li { justify-content: flex-start; }
.reading-bookmarks li .reading-bookmarks__jump { margin-inline-end: auto; }
.reading-bookmarks :deep(.reading-bookmarks__jump span) { white-space: normal; text-align: start; overflow-wrap: anywhere; }
.reading-bookmarks p { margin: 5px 0 0; }
</style>
