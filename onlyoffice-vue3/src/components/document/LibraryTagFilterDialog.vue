<template>
    <ElDialog v-model="visible" title="按个人标签筛选" class="document-dialog" width="min(530px, calc(100% - 24px))"
        append-to-body destroy-on-close>
        <form class="library-tag-filter" @submit.prevent="apply">
            <label>匹配方式
                <select v-model="mode" aria-label="标签匹配方式">
                    <option value="all">包含全部所选标签</option>
                    <option value="any">包含任一所选标签</option>
                    <option value="untagged">未打标签</option>
                </select>
            </label>
            <template v-if="mode !== 'untagged'">
                <label>搜索标签 <input v-model.trim="query" type="search" maxlength="64"></label>
                <p class="form-help" role="status">已选 {{ selected.size }} / {{ libraryTagLimit }} 个标签</p>
                <p v-if="missing" class="form-help">先前选择中有 {{ missing }} 个已失效标签，请核对后应用。</p>
                <div v-if="shown.length" class="library-tag-filter__list" role="group" aria-label="待筛选标签">
                    <label v-for="tag in shown" :key="tag.id">
                        <input type="checkbox" :checked="selected.has(tag.id)" :disabled="selected.size >= libraryTagLimit && !selected.has(tag.id)"
                            @change="toggle(tag.id, $event.target.checked)">
                        {{ tag.name }}
                    </label>
                </div>
                <p v-else class="form-help">{{ tags.length ? '没有匹配的标签。' : '还没有个人标签。' }}</p>
            </template>
            <p v-else class="form-help">显示普通文件库中未添加个人标签的文件。</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="commit('all', [])">清除标签条件</ElButton>
                <ElButton native-type="button" @click="visible = false">取消</ElButton>
                <ElButton type="primary" native-type="submit">应用标签</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { libraryTagLimit } from '@/utils/libraryTagFilter.js';

/** 标签草稿在应用时替换当前筛选，取消不改动文件列表。@author WangYunL */
const props = defineProps({ tags: { type: Array, required: true } });
const emit = defineEmits(['apply']);
const visible = ref(false);
const mode = ref('all');
const query = ref('');
const selected = reactive(new Set());
const missing = ref(0);
const shown = computed(() => props.tags.filter(tag => tag.name.toLocaleLowerCase().includes(query.value.toLocaleLowerCase())));

function show(filter) {
    mode.value = filter.mode;
    query.value = '';
    selected.clear();
    const known = new Set(props.tags.map(tag => tag.id));
    for (const id of filter.ids) {
        if (known.has(id)) selected.add(id);
    }
    missing.value = filter.ids.length - selected.size;
    visible.value = true;
}

function toggle(id, checked) {
    if (checked) selected.add(id);
    else selected.delete(id);
}

function apply() {
    const known = new Set(props.tags.map(tag => tag.id));
    commit(mode.value, mode.value === 'untagged' ? [] : [...selected].filter(id => known.has(id)));
}

function commit(value, ids) {
    emit('apply', { mode: value, ids });
    visible.value = false;
}

defineExpose({ show });
</script>

<style scoped>
.library-tag-filter { display: grid; gap: 8px; }
.library-tag-filter p { margin: 0; }
.library-tag-filter label { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.library-tag-filter :is(select, input[type='search']) {
    max-width: min(250px, 61vw); padding: 5px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 6px;
}
.library-tag-filter__list { max-height: 37dvh; overflow: auto; }
.library-tag-filter__list label { overflow-wrap: anywhere; padding: 6px 0; }
</style>
