<template>
    <div class="recent-word-picker">
        <ElButton native-type="button" :aria-expanded="expanded" :aria-controls="pickerId" @click="toggle">从最近比较选稿</ElButton>
        <div v-show="expanded" :id="pickerId" class="recent-word-picker__panel" aria-label="最近 Word 比较组合" role="group">
            <p v-if="loading" role="status">正在读取最近比较…</p>
            <p v-else-if="error" role="alert">{{ error }} <ElButton native-type="button" link @click="load">重试</ElButton></p>
            <template v-else-if="choices.length">
                <ul class="recent-word-picker__list">
                    <li v-for="option in choices" :key="option.key">
                        <div class="recent-word-picker__files">
                            <span><strong>原稿</strong> <span dir="auto">{{ option.original.name }}</span></span>
                            <span><strong>新版</strong> <span dir="auto">{{ option.revised.name }}</span></span>
                            <small>{{ option.pinned ? '已置顶 · ' : '' }}{{ formatDate(option.openedAt) }}</small>
                        </div>
                        <ElButton native-type="button" link type="primary"
                            :aria-label="'选用原稿 ' + option.original.name + ' 与新版 ' + option.revised.name"
                            @click="choose(option)">选用</ElButton>
                    </li>
                </ul>
            </template>
            <p v-else role="status">暂无可选的最近比较组合。</p>
        </div>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, useId } from 'vue';
import { ElButton } from 'element-plus';
import { message } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { loadRecentWordComparisons, recentWordComparisonChoices } from '@/utils/recentWordComparisons.js';

/** 按需读取当前账号的最近比较，选择时只填写原稿与新版。@author WangYunL */
const props = defineProps({ files: { type: Array, required: true }, anchor: String });
const emit = defineEmits(['select']);
const pickerId = useId();
const expanded = ref(false);
const loading = ref(false);
const error = ref('');
const rows = shallowRef(null);
const choices = computed(() => recentWordComparisonChoices(rows.value || [], props.files, props.anchor));
let pending;

function cancel() {
    pending?.abort();
    pending = null;
    loading.value = false;
}

async function load() {
    cancel();
    const current = new AbortController();
    pending = current;
    loading.value = true;
    error.value = '';
    try {
        const result = await loadRecentWordComparisons(current.signal);
        if (pending === current) rows.value = result;
    } catch (failure) {
        if (pending === current) error.value = message(failure, '暂时无法读取最近比较。');
    } finally {
        if (pending === current) {
            pending = null;
            loading.value = false;
        }
    }
}

function toggle() {
    expanded.value = !expanded.value;
    if (!expanded.value) cancel();
    else if (!rows.value) void load();
}

function choose(option) {
    emit('select', option.original.id, option.revised.id);
    expanded.value = false;
}

onBeforeUnmount(cancel);
</script>

<style scoped>
/* 历史组合允许多行展示，文件名称和选用按钮互不挤压。@author WangYunL */
.recent-word-picker__panel { margin-top: 6px; }
.recent-word-picker__panel > p { margin: 5px 0; }
.recent-word-picker__list { list-style: none; margin: 0; padding: 0; max-height: min(32dvh, 320px); overflow: auto; overscroll-behavior: contain; }
.recent-word-picker__list > li { display: flex; gap: 8px; align-items: center; justify-content: space-between; padding: 7px 9px; border-bottom: 1px solid var(--office-line); }
.recent-word-picker__files { display: grid; gap: 2px; min-width: 0; overflow-wrap: anywhere; }
.recent-word-picker__files strong { margin-inline-end: 3px; }
.recent-word-picker__files small { color: var(--office-muted); }
</style>
