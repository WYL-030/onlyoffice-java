<template>
    <div class="word-same-page">
        <label>两侧同页
            <input v-model.trim="page" type="text" inputmode="numeric" maxlength="8" :placeholder="'1–' + maxPage"
                :disabled="disabled" :aria-invalid="invalid ? 'true' : undefined" :aria-describedby="hintId"
                @input="attempted = false" @keydown.enter.stop.prevent="jump">
        </label>
        <button type="button" :disabled="disabled" @click="jump">跳到同页</button>
        <span v-if="invalid" :id="hintId" class="word-same-page__error" role="alert">两份文档共有的页码为 1–{{ maxPage }}。</span>
        <span v-else :id="hintId" class="word-same-page__hint">按两份文档各自的物理页码跳转</span>
    </div>
</template>

<script setup>
import { computed, ref, useId } from 'vue';
import { parseWordComparisonPage } from '@/utils/wordComparisonPages.js';

/** 一次输入两份文档共有的物理页码，实际跳转由当前工作区完成。@author WangYunL */
const props = defineProps({ maxPage: { type: Number, required: true }, disabled: Boolean });
const emit = defineEmits(['jump']);
const page = ref('');
const attempted = ref(false);
const hintId = useId();
const validPage = computed(() => parseWordComparisonPage(page.value, props.maxPage));
const invalid = computed(() => attempted.value && !validPage.value);

function jump() {
    if (props.disabled) return;
    attempted.value = true;
    if (validPage.value) emit('jump', validPage.value);
}
</script>

<style scoped>
.word-same-page, .word-same-page label { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.word-same-page { flex-basis: 100%; }
.word-same-page input, .word-same-page button { padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); font: inherit; }
.word-same-page input { width: 5rem; }
.word-same-page__error { color: var(--el-color-danger); }
.word-same-page__hint { color: var(--office-muted); }
</style>
