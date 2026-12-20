<template>
    <ElDialog v-model="visible" title="提取 PDF 内嵌图片" class="document-dialog"
        width="min(500px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <form class="document-dialog__stack pdf-embedded-images" @submit.prevent="download">
            <p v-if="copySource" class="pdf-embedded-images__name">{{ copySource.name }}</p>
            <p class="form-help">按位图自身的像素尺寸导出 PNG。重复使用的同一图片对象只保存一次，ZIP 清单记录来源物理页。</p>
            <fieldset :disabled="working">
                <legend>提取范围</legend>
                <label><input v-model="scope" type="radio" value="current"> 当前第 {{ current }} 页</label>
                <label><input v-model="scope" type="radio" value="all"> 全部 {{ count }} 页</label>
                <label><input v-model="scope" type="radio" value="range"> 指定页码</label>
                <input v-if="scope === 'range'" v-model.trim="range" type="text" :maxlength="pdfPageRangeLimit"
                    aria-label="图片提取页码" placeholder="例如 1–3,5">
            </fieldset>
            <p v-if="plan.error" class="form-help">{{ plan.error }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ working ? '取消下载' : '关闭' }}</ElButton>
                <ElButton native-type="submit" type="primary" :loading="working" :disabled="Boolean(plan.error)">下载图片 ZIP</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';

/** 只提交当前保存版本及选定页码，普通页面截图使用原来的导出入口。@author WangYunL */
const props = defineProps({ copySource: Object });
const pageLimit = 100;
const visible = ref(false);
const current = ref(1);
const count = ref(0);
const range = ref('');
const scope = ref('current');
const working = ref(false);
const error = ref('');
const notice = ref('');
let operation;

const plan = computed(() => {
    if (scope.value === 'current') return { value: String(current.value) };
    if (scope.value === 'all') return count.value > pageLimit ? { error: '一次最多提取 100 页，请指定页码。' } : { value: 'all' };
    const parsed = readPdfPageRanges(range.value, count.value);
    if (parsed.error) return { error: parsed.error };
    return parsed.count > pageLimit ? { error: '一次最多提取 100 页。' } : { value: range.value };
});

function cancel() {
    operation?.abort();
    operation = undefined;
    working.value = false;
}

function show(pdf, page) {
    cancel();
    count.value = pdf.numPages;
    current.value = page;
    range.value = String(page);
    scope.value = 'current';
    error.value = '';
    notice.value = '';
    visible.value = true;
}

async function download() {
    const file = props.copySource;
    if (!file || working.value || plan.value.error) return;
    const active = new AbortController();
    operation = active;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        await downloadAttachment(`pdf-embedded-images/${encode(file.id)}`, 'PDF-内嵌图片.zip', active.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt, pages: plan.value.value }
        });
        if (!active.signal.aborted) notice.value = '已生成内嵌图片 ZIP，并开始下载。';
    } catch (failure) {
        if (!active.signal.aborted) error.value = message(failure, '无法提取内嵌图片。');
    } finally {
        if (operation === active) cancel();
    }
}

onBeforeUnmount(cancel);
defineExpose({ show, close: () => { visible.value = false; } });
</script>

<style scoped>
/* 页段选择与说明集中在附件下载前。@author WangYunL */
.pdf-embedded-images p { margin: 0; overflow-wrap: anywhere; }
.pdf-embedded-images__name { font-weight: 600; }
.pdf-embedded-images fieldset { display: grid; gap: 8px; padding: 8px 10px 10px; border: 1px solid var(--office-line); border-radius: 8px; }
.pdf-embedded-images input[type=text] { padding: 6px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px; }
</style>
