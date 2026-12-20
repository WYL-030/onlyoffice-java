<template>
    <div class="pdf-label-jump">
        <button type="button" :aria-expanded="open" @click="toggle">按页码标签跳转</button>
        <form v-if="open" aria-label="按 PDF 页码标签跳转" @submit.prevent="submit">
            <label>页码标签 <input ref="field" v-model="label" type="search" aria-label="PDF 页码标签"
                autocomplete="off" @input="clearMatch"></label>
            <label v-if="candidates.length">物理页
                <select v-model="choice" aria-label="选择同名标签的物理页" required>
                    <option value="" disabled>请选择</option>
                    <option v-for="page in candidates" :key="page" :value="page">第 {{ page }} 页</option>
                </select>
            </label>
            <button type="submit" :disabled="!label.trim() || (candidates.length > 1 && !choice)">跳转</button>
            <span v-if="notice" role="status">{{ notice }}</span>
        </form>
    </div>
</template>

<script setup>
import { nextTick, ref } from 'vue';

/** 标签和物理页分别输入，同名标签由读者选择目标。@author WangYunL */
const props = defineProps({ labels: { type: Array, required: true } });
const emit = defineEmits(['page']);
const open = ref(false);
const field = ref(null);
const label = ref('');
const choice = ref('');
const candidates = ref([]);
const notice = ref('');

function toggle() {
    open.value = !open.value;
    if (open.value) void nextTick(() => field.value?.focus());
}

function clearMatch() {
    choice.value = '';
    candidates.value = [];
    notice.value = '';
}

function submit() {
    if (candidates.value.includes(choice.value)) {
        emit('page', choice.value);
        notice.value = '已跳转到第 ' + choice.value + ' 页。';
        return;
    }
    const search = label.value.trim();
    const pages = [];
    props.labels.forEach((entry, index) => {
        if (entry.trim() === search) pages.push(index + 1);
    });
    if (pages.length === 1) {
        emit('page', pages[0]);
        notice.value = '已跳转到第 ' + pages[0] + ' 页。';
    } else {
        candidates.value = pages;
        notice.value = pages.length ? '有多个页面使用此标签，请选择物理页。' : '没有匹配的页码标签。';
    }
}
</script>

<style scoped>
/* 重复标签的候选列表和输入在窄屏可换行。@author WangYunL */
.pdf-label-jump, .pdf-label-jump form, .pdf-label-jump label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 8px; }
.pdf-label-jump input { box-sizing: border-box; width: min(12rem, 100%); }
.pdf-label-jump span { color: var(--office-muted); font-size: 13px; }
</style>
