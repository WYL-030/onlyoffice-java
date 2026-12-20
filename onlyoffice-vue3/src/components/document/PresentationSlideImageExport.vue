<template>
    <div class="slide-images" role="group" aria-label="幻灯片图片导出">
        <label>图片分辨率
            <select v-model.number="dpi" aria-label="幻灯片图片分辨率" :disabled="Boolean(progress)">
                <option v-for="value in pdfImageDpiChoices" :key="value" :value="value">{{ value }} DPI</option>
            </select>
        </label>
        <PageImageFormatOptions v-model:format="format" v-model:quality="quality" :disabled="Boolean(progress)" />
        <label v-if="groups > 1">筛选结果分组
            <select v-model.number="group" aria-label="幻灯片图片分组" :disabled="Boolean(progress)">
                <option v-for="index in groups" :key="index" :value="index">第 {{ index }} / {{ groups }} 组</option>
            </select>
        </label>
        <ElButton :disabled="Boolean(progress) || !currentPage" @click="download([currentPage])">
            下载当前 {{ format === 'jpg' ? 'JPEG' : 'PNG' }}
        </ElButton>
        <ElButton :disabled="Boolean(progress) || !groupPages.length" @click="download(groupPages, true)">
            下载筛选图片（{{ groupPages.length }} 张）
        </ElButton>
        <ElButton v-if="progress" @click="cancel(true)">取消导出</ElButton>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-else-if="progress" class="form-help" role="status">已渲染 {{ progress.done }} / {{ progress.total }} 张</p>
        <p v-else-if="notice" class="form-help" role="status">{{ notice }}</p>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { exportPdfPageImages, pdfImageDpiChoices, pdfImagePageLimit } from '@/utils/pdfPageImageExport.js';
import PageImageFormatOptions from './PageImageFormatOptions.vue';

/** 导出使用已核对页序的演示稿预览，清单筛选不会改变源幻灯片序号。@author WangYunL */
const props = defineProps({
    pdf: Object, fileName: { type: String, required: true },
    currentPage: Number, pages: { type: Array, required: true }
});
const dpi = ref(150);
const format = ref('png');
const quality = ref(90);
const group = ref(1);
const error = ref('');
const notice = ref('');
const progress = ref(null);
let task;
const groups = computed(() => Math.ceil(props.pages.length / pdfImagePageLimit));
const groupPages = computed(() => props.pages.slice((group.value - 1) * pdfImagePageLimit, group.value * pdfImagePageLimit));

function cancel(report = false) {
    task?.abort();
    task = undefined;
    progress.value = null;
    notice.value = report ? '已取消图片导出。' : '';
}

async function download(pages, grouped = false) {
    if (task || !props.pdf || !pages.length) return;
    const current = new AbortController();
    task = current;
    progress.value = { done: 0, total: pages.length };
    error.value = '';
    notice.value = '';
    const archiveLabel = grouped && groups.value > 1 ? `幻灯片图片-第${group.value}组` : '幻灯片图片';
    try {
        const output = await exportPdfPageImages(props.pdf, {
            fileName: props.fileName, pages, dpi: dpi.value, format: format.value, quality: quality.value,
            includeAnnotations: false, pageUnit: '张', archiveLabel
        }, current.signal, done => { if (!current.signal.aborted) progress.value.done = done; });
        if (current.signal.aborted) return;
        saveDownload(output.blob, output.name);
        notice.value = `已导出 ${pages.length} 张幻灯片图片。`;
    } catch (failure) {
        if (!current.signal.aborted) error.value = failure.message || '暂时无法导出幻灯片图片。';
    } finally {
        if (task === current) {
            task = undefined;
            progress.value = null;
        }
    }
}

watch(() => props.pages, () => { group.value = 1; });
watch(() => props.pdf, () => cancel());
onBeforeUnmount(() => cancel());
defineExpose({ cancel });
</script>

<style scoped>
/* 导出控件在窄屏可以换行，进度和结果独占下一行。@author WangYunL */
.slide-images { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 9px; margin: 9px 0; }
.slide-images label { display: flex; align-items: center; gap: 5px; }
.slide-images select { padding: 4px 6px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.slide-images :is(.el-button, p) { margin: 0; }
.slide-images p { flex: 1 0 100%; }
</style>
