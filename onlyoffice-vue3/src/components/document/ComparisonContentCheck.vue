<template>
    <div class="comparison-content-check">
        <ElButton native-type="button" :loading="checking" @click="inspect">核对文件内容</ElButton>
        <p v-if="result" role="status">
            {{ result.match ? '两份文件的字节内容完全一致。' : '两份文件的字节内容有差异，可继续预览。' }}
            <span>原稿 {{ result.originalBytes.toLocaleString() }} 字节，新版 {{ result.revisedBytes.toLocaleString() }} 字节</span>
        </p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
    </div>
</template>

<script setup>
import { ElButton } from 'element-plus';
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message, request } from '@/api/http.js';

/** 仅核对当前已选的两个文件与归档版本，选稿变动后作废旧结果。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true }, sourceStamp: String });
const checking = ref(false);
const result = shallowRef(null);
const error = ref('');
let operation;

function reset() {
    operation?.abort();
    operation = undefined;
    checking.value = false;
    result.value = null;
    error.value = '';
}

async function inspect() {
    reset();
    const current = new AbortController();
    operation = current;
    checking.value = true;
    const { originalFileId, revisedFileId, originalRevisionId, revisedRevisionId } = props.comparison;
    try {
        const data = await request('documents/compare-content', {
            method: 'POST', json: { originalFileId, revisedFileId, originalRevisionId, revisedRevisionId }, signal: current.signal
        });
        if (!current.signal.aborted) result.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法核对文件内容，请重试。');
    } finally {
        if (operation === current) {
            operation = undefined;
            checking.value = false;
        }
    }
}

watch(() => [props.comparison, props.sourceStamp], reset, { flush: 'sync' });
onBeforeUnmount(reset);
</script>

<style scoped>
.comparison-content-check { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.comparison-content-check p { flex: 1 1 260px; margin: 0; }
.comparison-content-check span { display: block; color: var(--office-muted); }
</style>
