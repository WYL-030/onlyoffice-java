<template>
    <template v-for="(part, index) in parts" :key="index"><mark v-if="part.marked" class="change-keyword">{{ part.text }}</mark><template v-else>{{ part.text }}</template></template>
</template>

<script setup>
import { computed } from 'vue';
import { comparisonKeywordParts, comparisonSearchHitParts, comparisonSummaryParts } from '@/utils/comparisonChangeSearch.js';

/** 保留 Word 的增删样式，并用纯文本节点渲染关键词片段。@author WangYunL */
const props = defineProps({ text: String, query: { type: String, default: '' }, hit: Object, summaryTerms: Array, hitTerms: Array });
const parts = computed(() => {
    if (props.hit && props.hitTerms) return comparisonSearchHitParts(props.hit, props.hitTerms);
    if (props.summaryTerms && !props.hit) return comparisonSummaryParts(props.text, props.summaryTerms);
    return comparisonKeywordParts(props.text, props.query, props.hit);
});
</script>

<style scoped>
.change-keyword { color: inherit; background: transparent; box-shadow: inset 0 -.44em 0 #f2cb535e; border-bottom: 1px solid #a46400; }
</style>
