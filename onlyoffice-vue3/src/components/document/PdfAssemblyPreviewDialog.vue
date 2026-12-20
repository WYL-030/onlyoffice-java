<template>
    <ElDialog v-model="visible" :title="title" class="document-dialog"
        width="min(1120px, calc(100% - 24px))" append-to-body destroy-on-close @close="release">
        <template v-if="artifact">
            <p class="form-help pdf-assembly-preview__name">{{ artifact.name }}</p>
            <div class="pdf-assembly-preview__viewer">
                <PortablePdfPreview :url="artifact.url" />
            </div>
            <div class="document-dialog__footer">
                <ElButton @click="close">{{ returnLabel }}</ElButton>
                <ElButton type="primary" @click="download">下载预览 PDF</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { defineAsyncComponent, onBeforeUnmount, onDeactivated, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { saveDownload } from '@/utils/attachmentDownload.js';

/** 阅读器显示已排版的附件，下载与预览共用同一份字节。@author WangYunL */
defineProps({
    title: { type: String, default: 'PDF 整理成品预览' },
    returnLabel: { type: String, default: '返回整理设置' }
});
const PortablePdfPreview = defineAsyncComponent(() => import('./PortablePdfPreview.vue'));
const visible = ref(false);
const artifact = shallowRef(null);

function show(blob, name) {
    release();
    artifact.value = { blob, name, url: URL.createObjectURL(blob) };
    visible.value = true;
}

function release() {
    if (artifact.value) URL.revokeObjectURL(artifact.value.url);
    artifact.value = null;
}

function close() {
    visible.value = false;
    release();
}

function download() {
    if (artifact.value) saveDownload(artifact.value.blob, artifact.value.name);
}

onDeactivated(close);
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 成品在独立区域滚动，长文件名可完整换行。@author WangYunL */
.pdf-assembly-preview__name { overflow-wrap: anywhere; margin: 0 0 8px; }
.pdf-assembly-preview__viewer { height: min(68dvh, 780px); min-height: 240px; }
.pdf-assembly-preview__viewer :deep(.portable-pdf) { height: 100%; }
</style>
