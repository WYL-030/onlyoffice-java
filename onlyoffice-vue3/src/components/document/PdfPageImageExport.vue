<template>
    <section class="pdf-image-export" aria-label="PDF 页面导出图片">
        <form @submit.prevent="generate">
            <fieldset :disabled="!!progress">
                <legend>导出页面图片</legend>
                <div class="pdf-image-export__choices">
                    <label><input v-model="mode" type="radio" value="current" />当前页</label>
                    <label><input v-model="mode" type="radio" value="range" />指定页码</label>
                    <label><input v-model="mode" type="radio" value="all" />全部分批</label>
                    <span v-if="mode === 'current'">第 {{ page }} 页</span>
                    <input v-else-if="mode === 'range'" v-model.trim="range" type="text" :maxlength="pdfPageRangeLimit" aria-label="图片导出页码"
                        placeholder="例如 1,3-5 或 1-9/2" />
                    <label v-else>导出批次
                        <select v-model.number="group" aria-label="导出批次">
                            <option v-for="index in groups" :key="index" :value="index">
                                第 {{ index }} / {{ groups }} 批 · 第 {{ (index - 1) * pdfImagePageLimit + 1 }}–{{ Math.min(index * pdfImagePageLimit, documentPdf.numPages) }} 页
                            </option>
                        </select>
                    </label>
                </div>
                <div class="pdf-image-export__choices">
                    <label>分辨率
                        <select v-model.number="dpi" aria-label="图片分辨率">
                            <option v-for="value in pdfImageDpiChoices" :key="value" :value="value">{{ value }} DPI</option>
                        </select>
                    </label>
                    <PageImageFormatOptions v-model:format="format" v-model:quality="quality" />
                    <label><input v-model="includeAnnotations" type="checkbox" />包含可见批注图形</label>
                </div>
            </fieldset>
            <p v-if="plan.error" role="alert" class="document-dialog__error">{{ plan.error }}</p>
            <div class="pdf-image-export__status">
                <button v-if="progress" type="button" @click="cancel">取消导出</button>
                <button v-else type="submit" :disabled="!!plan.error">{{ plan.pages.length > 1 ? '下载图片 ZIP' : '下载 ' + formatLabel }}</button>
                <span v-if="progress" role="status">{{ progress.done === progress.total ? '正在准备下载…' : `已导出 ${progress.done} / ${progress.total} 页` }}</span>
                <span v-else-if="notice" role="status">{{ notice }}</span>
                <span v-else-if="!plan.error">{{ plan.pages.length }} 页</span>
            </div>
            <p v-if="failure" role="alert" class="document-dialog__error">{{ failure }}</p>
        </form>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { message } from '@/api/http.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { exportPdfPageImages, pdfImageDpiChoices, pdfImagePageLimit } from '@/utils/pdfPageImageExport.js';
import { expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import PageImageFormatOptions from './PageImageFormatOptions.vue';

/** 使用当前 PDF 预览的已授权文档，关闭选项时停止本次渲染。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    fileName: { type: String, required: true },
    page: { type: Number, required: true }
});
const mode = ref('current');
const range = ref(String(props.page));
const group = ref(1);
const groups = computed(() => Math.ceil(props.documentPdf.numPages / pdfImagePageLimit));
const dpi = ref(150);
const format = ref('png');
const quality = ref(90);
const formatLabel = computed(() => format.value === 'jpg' ? 'JPEG' : 'PNG');
const includeAnnotations = ref(true);
const progress = ref(null);
const notice = ref('');
const failure = ref('');
let running;

const plan = computed(() => {
    if (mode.value === 'current') return { pages: [props.page] };
    if (mode.value === 'all') {
        const start = (group.value - 1) * pdfImagePageLimit + 1;
        const end = Math.min(group.value * pdfImagePageLimit, props.documentPdf.numPages);
        return { pages: Array.from({ length: end - start + 1 }, (_, index) => start + index) };
    }
    // 间隔页按原顺序渲染，同一个源页只生成一张图片。@author WangYunL
    const checked = readPdfPageRanges(range.value, props.documentPdf.numPages, true);
    if (checked.error) return { pages: [], error: checked.error };
    if (checked.count > pdfImagePageLimit) return { pages: [], error: `每次最多选择 ${pdfImagePageLimit} 页。` };
    return { pages: [...new Set(expandPdfPageRanges(checked.ordered))] };
});

function release() {
    running?.abort();
    running = null;
}

function cancel() {
    release();
    progress.value = null;
    notice.value = '已取消图片导出。';
}

async function generate() {
    if (progress.value || plan.value.error) return;
    const pages = plan.value.pages;
    const current = new AbortController();
    running = current;
    failure.value = '';
    notice.value = '';
    progress.value = { done: 0, total: pages.length };
    try {
        const result = await exportPdfPageImages(props.documentPdf,
            { pages, dpi: dpi.value, format: format.value, quality: quality.value, fileName: props.fileName,
                includeAnnotations: includeAnnotations.value, archiveLabel: mode.value === 'all' && groups.value > 1
                    ? `页面图片-第${group.value}批` : '页面图片' },
            current.signal, done => {
                if (!current.signal.aborted) progress.value = { done, total: pages.length };
            });
        if (!current.signal.aborted) {
            saveDownload(result.blob, result.name);
            notice.value = `已生成 ${pages.length} 张 ${formatLabel.value}。`;
        }
    } catch (error) {
        if (!current.signal.aborted) failure.value = message(error, '暂时无法导出页面图片。');
    } finally {
        if (running === current) {
            running = null;
            progress.value = null;
        }
    }
}

watch([mode, range, group, dpi, format, quality, includeAnnotations, () => mode.value === 'current' ? props.page : 0], () => {
    notice.value = '';
    failure.value = '';
});
watch(() => props.documentPdf, () => {
    release();
    progress.value = null;
    group.value = 1;
    notice.value = '';
    failure.value = '';
});
onBeforeUnmount(release);
</script>

<style scoped>
/* 导出设置以紧凑横排呈现，窄屏可换行并保留阅读区域。@author WangYunL */
.pdf-image-export { margin-bottom: 8px; padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 8px; }
.pdf-image-export fieldset { min-width: 0; margin: 0; padding: 0; border: 0; }
.pdf-image-export legend { padding: 0; font-weight: 600; }
.pdf-image-export__choices, .pdf-image-export__status { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; margin-top: 6px; }
.pdf-image-export__choices label { display: inline-flex; gap: 5px; align-items: center; }
.pdf-image-export__choices input[type="text"] { width: min(13rem, 100%); box-sizing: border-box; }
.pdf-image-export__status span, .pdf-image-export__choices span { color: var(--office-muted); }
.pdf-image-export p { margin: 5px 0 0; }
.pdf-image-export button, .pdf-image-export input, .pdf-image-export select {
    padding: 5px 8px; border-radius: 6px; border: 1px solid var(--office-line);
    color: var(--office-ink); background: var(--office-surface); font: inherit;
}
.pdf-image-export button:disabled { opacity: .5; }
</style>
