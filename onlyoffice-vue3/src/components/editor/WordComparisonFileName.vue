<template>
    <span class="word-comparison-filename">
        <button type="button" class="word-comparison-filename__open" dir="auto" :title="name" aria-haspopup="dialog"
            @click="open">{{ name }}</button>
        <ElDialog v-model="visible" :title="label + '完整文件名'" width="min(560px, calc(100% - 24px))"
            append-to-body destroy-on-close :close-on-click-modal="false">
            <label class="word-comparison-filename__text">
                完整文件名
                <textarea ref="output" dir="auto" :value="name" readonly rows="4"></textarea>
            </label>
            <p v-if="status" role="status">{{ status }}</p>
            <template #footer>
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton type="primary" @click="copyName">复制文件名</ElButton>
            </template>
        </ElDialog>
    </span>
</template>

<script setup>
import { ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';

/** 完整名称保留文件名字符，窄栏读者可独立查看和复制。@author WangYunL */
const props = defineProps({ label: { type: String, required: true }, name: { type: String, required: true } });
const visible = ref(false);
const output = ref(null);
const status = ref('');

function open() {
    status.value = '';
    visible.value = true;
}

async function copyName() {
    try {
        await navigator.clipboard.writeText(props.name);
        if (visible.value) status.value = '已复制文件名。';
    } catch {
        if (!visible.value) return;
        output.value?.focus();
        output.value?.select();
        status.value = '已选中文件名，可用复制快捷键。';
    }
}
</script>

<style scoped>
.word-comparison-filename__open { max-width: 100%; padding: 0; border: 0; background: transparent; color: inherit; font: inherit; text-align: start; overflow-wrap: anywhere; white-space: pre-wrap; cursor: pointer; }
.word-comparison-filename__open:hover { text-decoration: underline; }
.word-comparison-filename__open:focus-visible { outline: 2px solid var(--office-accent); }
.word-comparison-filename__text { display: grid; gap: 5px; }
.word-comparison-filename__text textarea { width: 100%; resize: vertical; padding: 8px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); overflow-wrap: anywhere; }
</style>
