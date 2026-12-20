<template>
    <section class="tool-file-picker" :aria-label="'为' + tool.label + '选择文件'">
        <p class="tool-file-picker__tool">{{ tool.label }}</p>
        <label class="tool-file-picker__search">查找文件
            <input ref="search" v-model="query" type="search" maxlength="120"
                placeholder="按文件名或所在文件夹查找" @keydown.enter="chooseOnlyMatch">
        </label>
        <p role="status" class="form-help">{{ results.length }} 个可选文件</p>
        <p v-if="!files.length" class="form-help">文件库中暂无可用于此工具的文件。</p>
        <p v-else-if="!results.length" class="form-help">没有匹配的文件，可修改搜索条件。</p>
        <ul v-if="results.length" class="tool-file-picker__list">
            <li v-for="entry in rows" :key="entry.file.id">
                <button type="button" class="tool-file-picker__file" @click="emit('select', entry.file.id)">
                    <strong>{{ entry.file.name }}</strong>
                    <span>{{ entry.file.fileType.toUpperCase() }}<template v-if="entry.folder"> · {{ entry.folder }}</template></span>
                </button>
            </li>
        </ul>
        <div class="tool-file-picker__actions">
            <ElButton @click="emit('back')">返回工具</ElButton>
            <template v-if="pageCount > 1">
                <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                <span>第 {{ page }} / {{ pageCount }} 页</span>
                <ElButton :disabled="page === pageCount" @click="page++">下一页</ElButton>
            </template>
        </div>
    </section>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue';
import { ElButton } from 'element-plus';

/** 只展示上层传入的可用候选，选定后再交由文件库复核。@author WangYunL */
const props = defineProps({
    tool: { type: Object, required: true },
    files: { type: Array, required: true },
    folderPath: { type: Function, required: true }
});
const emit = defineEmits(['select', 'back']);
const search = ref(null);
const query = ref('');
const page = ref(1);
const pageSize = 12;
const results = computed(() => {
    const words = query.value.normalize('NFKC').toLocaleLowerCase().trim().split(/\s+/u).filter(Boolean);
    return props.files.map(file => ({ file, folder: props.folderPath(file.id) }))
        .filter(({ file, folder }) => {
            const searchText = (file.name + ' ' + folder).normalize('NFKC').toLocaleLowerCase();
            return words.every(word => searchText.includes(word));
        });
});
const pageCount = computed(() => Math.ceil(results.value.length / pageSize));
const rows = computed(() => results.value.slice((page.value - 1) * pageSize, page.value * pageSize));

function chooseOnlyMatch(event) {
    if (event.isComposing) return;
    // 关闭弹窗会恢复工具按钮焦点，阻止本次回车再次触发该按钮。@author WangYunL
    event.preventDefault();
    if (results.value.length === 1) emit('select', results.value[0].file.id);
}

watch(query, () => { page.value = 1; });
watch(pageCount, count => { page.value = Math.max(1, Math.min(page.value, count)); });
onMounted(() => search.value?.focus());
</script>

<style scoped>
.tool-file-picker { display: grid; gap: 8px; }
.tool-file-picker__tool { margin: 0; font-weight: 600; }
.tool-file-picker__search { display: grid; gap: 4px; }
.tool-file-picker__search input { min-width: 0; padding: 7px 9px; border: 1px solid var(--office-line);
    border-radius: 6px; color: var(--office-ink); background: var(--office-surface); }
.tool-file-picker__list { margin: 0; padding: 0; list-style: none; max-height: min(42dvh, 360px); overflow: auto; }
.tool-file-picker__file { display: grid; gap: 3px; width: 100%; border: 0; border-radius: 5px; padding: 7px 8px;
    background: none; color: inherit; text-align: start; overflow-wrap: anywhere; cursor: pointer; }
.tool-file-picker__file:hover, .tool-file-picker__file:focus-visible { background: var(--el-color-primary-light-9); }
.tool-file-picker__file span { font-size: 12px; color: var(--office-muted); }
.tool-file-picker__actions { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.tool-file-picker__actions :deep(.el-button) { margin: 0; }
</style>
