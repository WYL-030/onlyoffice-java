<template>
    <ElDialog v-model="visible" title="编号问题定位" width="min(1120px, calc(100% - 24px))" top="5vh"
        class="document-dialog" append-to-body destroy-on-close @close="stop">
        <p v-if="target"><strong>{{ label }}</strong> · {{ target.sheet }}!{{ target.address }}</p>
        <p v-if="loading" role="status">正在打开只读工作簿…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <div v-if="preview" class="record-issue-viewer">
            <ComparisonDocumentViewer :key="preview.config.document.key" :server="preview.documentServerUrl" :config="preview.config"
                label="编号问题只读工作簿" :workbook-target="target" @cell-status="status = $event" @close="visible = false" />
        </div>
        <p v-if="preview && status" role="status">{{ statusLabels[status] }}</p>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';

/** 使用已检查的保存版打开只读表格，关闭后仍可回到原问题清单。@author WangYunL */
const emit = defineEmits(['stale']);
const visible = ref(false);
const target = shallowRef(null);
const preview = shallowRef(null);
const loading = ref(false);
const label = ref('');
const error = ref('');
const status = ref('');
const statusLabels = { moving: '正在定位单元格…', moved: '已选中对应单元格',
    hidden: '工作表设置为隐藏，可在原文件中查找。', unavailable: '暂时无法自动定位，可按上方表名与单元格地址查找。' };
let operation;

function stop() {
    operation?.abort();
    operation = null;
    preview.value = null;
    loading.value = false;
}

async function show(json, location, sideLabel) {
    stop();
    const current = new AbortController();
    operation = current;
    target.value = location;
    label.value = sideLabel;
    error.value = '';
    status.value = '';
    visible.value = true;
    loading.value = true;
    try {
        const result = await request('documents/compare-workbooks/record-check/preview', {
            method: 'POST', json, signal: current.signal
        });
        if (current.signal.aborted) return;
        if (!result?.config?.document || !result.documentServerUrl) throw new Error('未取得只读工作簿配置。');
        preview.value = result;
    } catch (failure) {
        if (!current.signal.aborted) {
            if (failure?.status === 409) emit('stale');
            error.value = message(failure, '暂时无法打开编号位置。');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

onBeforeUnmount(stop);
defineExpose({ show });
</script>

<style scoped>
/* 表格画布预留可操作高度，同时适配窄屏。@author WangYunL */
.record-issue-viewer { height: min(68dvh, 760px); min-height: 280px; margin-block: 8px; }
</style>
