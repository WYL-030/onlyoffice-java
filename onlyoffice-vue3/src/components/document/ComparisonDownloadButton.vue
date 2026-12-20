<template>
    <ElButton native-type="button" :disabled="!comparison" :loading="Boolean(downloading)" @click="download('revision')">
        {{ downloading ? '正在生成修订稿…' : comparisonDownloads.revision.label }}
    </ElButton>
</template>

<script setup>
import { ElButton } from 'element-plus';
import { comparisonDownloads, useComparisonDownload } from '@/hooks/useComparisonDownload.js';

/** 选稿页保留直接下载修订稿入口。@author WangYunL */
const props = defineProps({ comparison: Object });
const emit = defineEmits(['error']);
const { downloading, download } = useComparisonDownload(() => props.comparison, text => emit('error', text));
</script>
