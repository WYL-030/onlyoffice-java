<template>
    <section class="pdf-text-compare" aria-label="当前组文字差异">
        <p v-if="!hasText" role="status">当前组没有可提取的页内文字。</p>
        <template v-else>
            <p v-if="unreadableSide" role="status">一侧有页面但没有可提取的文字，请核对画面。</p>
            <p v-else-if="runs.coarse" role="status">改动跨度较大，按连续片段显示。</p>
            <p v-else-if="left === right" role="status">当前组提取的页内文字一致。</p>
            <div class="pdf-text-compare__columns">
                <section v-for="side in sides" :key="side.key" :aria-label="side.label">
                    <h2>{{ side.label }}</h2>
                    <div v-if="side.text" class="pdf-text-compare__body" tabindex="0" :aria-label="side.label + '内容'">
                        <template v-for="(run, index) in runs[side.key]" :key="index">
                            <del v-if="run.changed && side.key === 'left'">{{ run.text }}</del>
                            <ins v-else-if="run.changed">{{ run.text }}</ins>
                            <span v-else>{{ run.text }}</span>
                        </template>
                    </div>
                    <p v-else>{{ side.exists ? '没有可提取的文字' : '无对应页' }}</p>
                </section>
            </div>
        </template>
    </section>
</template>

<script setup>
import { computed } from 'vue';
import { comparePdfText } from '@/utils/pdfComparisonText.js';

/** 保留提取文字本身的大小写与符号，只有在两侧文字可比较时显示增删。@author WangYunL */
const props = defineProps({ left: String, right: String, hasLeft: Boolean, hasRight: Boolean });
const hasText = computed(() => Boolean(props.left || props.right));
const runs = computed(() => comparePdfText(props.left, props.right, props.hasLeft, props.hasRight));
const unreadableSide = computed(() => runs.value.unreadable);
const sides = computed(() => [
    { key: 'left', label: '原稿文字', text: props.left, exists: props.hasLeft },
    { key: 'right', label: '新版文字', text: props.right, exists: props.hasRight }
]);
</script>

<style scoped>
/* 文本面板使用独立滚动区，两份页面画布继续在原阅读区。@author WangYunL */
.pdf-text-compare { padding: 8px 12px; background: var(--office-surface); border-bottom: 1px solid var(--office-line); font-size: 13px; }
.pdf-text-compare p { margin: 0 0 4px; color: var(--office-muted); }
.pdf-text-compare__columns { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px; }
.pdf-text-compare__columns section { min-width: 0; border: 1px solid var(--office-line); border-radius: 5px; padding: 6px 8px; }
.pdf-text-compare__columns h2 { font-size: 13px; margin: 0 0 4px; }
.pdf-text-compare__body { max-height: 20dvh; overflow: auto; overflow-wrap: anywhere; white-space: pre-wrap; line-height: 1.6; }
.pdf-text-compare del { color: var(--el-color-danger-dark-2); background: var(--el-color-danger-light-9); }
.pdf-text-compare ins { color: var(--el-color-success-dark-2); background: var(--el-color-success-light-9); }
</style>
