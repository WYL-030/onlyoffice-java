<template>
    <ElDialog v-model="visible" title="批量识别图片文字" class="document-dialog"
        width="min(940px, calc(100% - 24px))" append-to-body destroy-on-close>
        <div v-if="current" class="image-batch-ocr">
            <nav aria-label="OCR 图片顺序">
                <button v-for="(file, index) in files" :key="file.id" type="button"
                    :aria-current="page === index + 1 ? 'true' : undefined" @click="page = index + 1">
                    {{ index + 1 }}. {{ file.name }}
                </button>
            </nav>
            <div class="image-batch-ocr__work">
                <img :src="imageUrl(current)" :alt="current.name">
                <DocumentOcrPanel :key="batchKey" :page="page" :page-count="files.length" :image-names="imageNames" :read-page="readImage"
                    @page="page = $event" @close="visible = false" />
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElDialog } from 'element-plus';
import { apiUrl, encode, request } from '@/api/http.js';
import { rasterImage } from '@/utils/ocrRaster.js';
import DocumentOcrPanel from './DocumentOcrPanel.vue';

/** 每次打开固定勾选顺序，识别时读取对应的授权图片原件。@author WangYunL */
const visible = ref(false);
const files = shallowRef([]);
const page = ref(1);
const batchKey = ref(0);
const current = computed(() => files.value[page.value - 1]);
const imageNames = computed(() => files.value.map(file => file.name));

function imagePath(file) {
    return 'documents/' + encode(file.id) + '/quick-preview';
}

function imageUrl(file) {
    return apiUrl(imagePath(file));
}

function show(selection) {
    files.value = [...selection];
    page.value = 1;
    batchKey.value++;
    visible.value = true;
}

async function readImage(number, signal) {
    const file = files.value[number - 1];
    if (!file) throw new Error('未找到所选图片');
    const blob = await request(imagePath(file), { binary: true, signal });
    signal.throwIfAborted();
    const url = URL.createObjectURL(blob);
    try {
        const image = new Image();
        image.src = url;
        return await rasterImage(image, signal);
    } catch (failure) {
        if (signal.aborted) throw failure;
        throw new Error('无法读取图片像素，请核对原图');
    } finally {
        URL.revokeObjectURL(url);
    }
}

defineExpose({ show });
</script>

<style scoped>
.image-batch-ocr { display: grid; grid-template-columns: minmax(160px, 1fr) minmax(0, 3fr); gap: 12px; }
.image-batch-ocr nav { display: grid; align-content: start; gap: 4px; max-height: 55dvh; overflow: auto; }
.image-batch-ocr nav button { text-align: start; padding: 7px 9px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; overflow-wrap: anywhere; cursor: pointer; }
.image-batch-ocr nav [aria-current='true'] { border-color: var(--el-color-primary); }
.image-batch-ocr__work { min-width: 0; }
.image-batch-ocr__work img { display: block; max-width: 100%; max-height: 32dvh; margin: 0 auto 8px; object-fit: contain; }
@media (max-width: 640px) {
    .image-batch-ocr { grid-template-columns: minmax(0, 1fr); }
    .image-batch-ocr nav { max-height: 20dvh; }
}
</style>
