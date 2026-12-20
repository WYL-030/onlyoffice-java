<template>
    <div class="word-page-actions" role="group" :aria-label="label" tabindex="0"
        aria-keyshortcuts="Home PageUp PageDown End" title="工具栏获得焦点后，可用 Home、Page Up、Page Down、End 翻页"
        @keydown="handlePageKey">
        <label v-if="stepper.canChooseSide.value">翻页对象
            <select v-model="targetSide" :disabled="disabled">
                <option value="">两栏</option>
                <option value="original">原稿</option>
                <option value="revised">新版</option>
            </select>
        </label>
        <button v-for="action in actions" :key="action.key" type="button" :disabled="disabled || !action.pages.length"
            @click="emit('navigate', action.pages)">{{ action.label }}</button>
        <slot />
        <button v-if="stepper.canReturn.value" type="button" :disabled="disabled" @click="emit('move-history', false)">返回跳页前</button>
        <button v-if="stepper.canGoForward.value" type="button" :disabled="disabled" @click="emit('move-history', true)">前往跳页后</button>
    </div>
</template>

<script setup>
import { computed, ref } from 'vue';

/** 共用两种 Word 视图的快速翻页按钮，实际跳转仍由当前工作区完成。@author WangYunL */
const props = defineProps({
    stepper: { type: Object, required: true },
    label: { type: String, required: true },
    disabled: Boolean
});
const emit = defineEmits(['navigate', 'move-history']);
/** 选择只影响快速翻页，鼠标滚动和页码表单仍走各自的流程。@author WangYunL */
const targetSide = ref('');
const actions = computed(() => [
    { key: 'Home', label: '首页', pages: props.stepper.boundaryTargets(false, targetSide.value) },
    { key: 'PageUp', label: '上一页', pages: props.stepper.targets(-1, targetSide.value) },
    { key: 'PageDown', label: '下一页', pages: props.stepper.targets(1, targetSide.value) },
    { key: 'End', label: '末页', pages: props.stepper.boundaryTargets(true, targetSide.value) }
]);

/** 仅在翻页工具栏处理无修饰键，保留 Word 画布与页码输入框的操作。@author WangYunL */
function handlePageKey(event) {
    if (event.defaultPrevented || event.isComposing || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey
        || (event.target !== event.currentTarget && !(event.target instanceof HTMLButtonElement))) return;
    const action = actions.value.find(item => item.key === event.key);
    if (!action) return;
    event.preventDefault();
    if (props.disabled || event.repeat) return;
    if (action.pages.length) emit('navigate', action.pages);
}
</script>

<style scoped>
.word-page-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; }
.word-page-actions label { display: inline-flex; align-items: center; gap: 5px; }
.word-page-actions :is(button, select) { padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); font: inherit; cursor: pointer; }
.word-page-actions button:disabled { opacity: .5; cursor: default; }
.word-page-actions:focus-visible, .word-page-actions button:focus-visible { outline: 2px solid var(--office-accent); }
</style>
