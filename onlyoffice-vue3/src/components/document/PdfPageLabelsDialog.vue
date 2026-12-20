<template>
    <ElDialog v-model="visible" title="设置 PDF 页码标签" class="document-dialog" width="min(710px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <form class="pdf-label-editor" @submit.prevent="download">
            <p class="form-help">每段从指定物理页开始，直到下一段前。标签用于阅读导航，下载的副本将替换原有页码标签。</p>
            <div class="pdf-label-editor__sections">
                <fieldset v-for="(row, index) in sections" :key="row.id" :disabled="busy">
                    <legend>区段 {{ index + 1 }}</legend>
                    <div class="pdf-label-editor__fields">
                        <label>起始物理页 <input v-model.number="row.page" type="number" min="1" :max="pages"
                            :aria-label="'区段 ' + (index + 1) + ' 起始物理页'" :readonly="index === 0"></label>
                        <label>样式 <select v-model="row.style" :aria-label="'区段 ' + (index + 1) + ' 样式'">
                            <option v-for="(item, style) in pdfPageLabelStyles" :key="style" :value="style">{{ item.label }}</option>
                        </select></label>
                        <label v-if="row.style !== 'FIXED'">起始编号 <input v-model.number="row.start" type="number" min="1"
                            :max="pdfPageLabelStyles[row.style].limit" :aria-label="'区段 ' + (index + 1) + ' 起始编号'"></label>
                        <label>前缀或固定文字 <input v-model="row.prefix" maxlength="80"
                            :aria-label="'区段 ' + (index + 1) + ' 前缀或固定文字'"></label>
                        <ElButton v-if="index > 0" native-type="button" link :aria-label="'移除区段 ' + (index + 1)"
                            @click="sections.splice(index, 1)">移除</ElButton>
                    </div>
                    <p v-if="preview[index].error" class="document-dialog__error" role="alert">{{ preview[index].error }}</p>
                    <p v-else class="pdf-label-editor__preview">
                        第 {{ row.page }} 页<span v-if="row.page !== preview[index].last">至第 {{ preview[index].last }} 页</span>
                        · {{ preview[index].firstLabel || '空标签' }}<template v-if="preview[index].lastLabel !== preview[index].firstLabel">
                            至 {{ preview[index].lastLabel || '空标签' }}</template>
                    </p>
                </fieldset>
            </div>
            <ElButton native-type="button" :disabled="!canAdd || busy" @click="add">添加区段</ElButton>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="close">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :loading="busy" :disabled="!valid">下载标签副本</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { pdfPageLabelMaxSections, pdfPageLabelStyles, previewPdfPageLabelSections } from '@/utils/pdfPageLabelPlan.js';

/** 单次配置以当前预览的物理页数和保存版本为准。@author WangYunL */
const props = defineProps({ copySource: { type: Object, required: true } });
const visible = ref(false);
const pages = ref(0);
const sections = ref([]);
const busy = ref(false);
const error = ref('');
const notice = ref('');
let operation;
let nextId;
const preview = computed(() => previewPdfPageLabelSections(sections.value, pages.value));
const valid = computed(() => Boolean(pages.value && sections.value.length) && preview.value.every(item => !item.error));
const canAdd = computed(() => {
    const page = sections.value.at(-1)?.page;
    return sections.value.length < pdfPageLabelMaxSections && Number.isInteger(page) && page >= 1 && page < pages.value;
});

function add() {
    const last = sections.value.at(-1);
    sections.value.push({ id: nextId++, page: last ? last.page + 1 : 1, style: 'DECIMAL', start: 1, prefix: '' });
}

function show(count) {
    cancel();
    nextId = 0;
    pages.value = count;
    sections.value = [];
    add();
    error.value = '';
    notice.value = '';
    visible.value = true;
}

async function download() {
    if (busy.value || !valid.value) return;
    const current = new AbortController();
    operation = current;
    busy.value = true;
    error.value = '';
    notice.value = '';
    const file = props.copySource;
    try {
        await downloadAttachment('pdf-page-labels/' + encode(file.id), 'PDF-页码标签.pdf', current.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt,
                sections: sections.value.map(({ page, style, start, prefix }) => ({ page, style, start, prefix })) }
        });
        if (!current.signal.aborted) notice.value = '页码标签副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法生成页码标签副本。');
    } finally {
        if (operation === current) {
            operation = undefined;
            busy.value = false;
        }
    }
}

function cancel() {
    operation?.abort();
    operation = undefined;
    busy.value = false;
}

function close() {
    cancel();
    visible.value = false;
}

onBeforeUnmount(cancel);
defineExpose({ show, close });
</script>

<style scoped>
.pdf-label-editor, .pdf-label-editor__sections { display: grid; gap: 8px; }
.pdf-label-editor p { margin: 0; }
.pdf-label-editor__sections { max-height: 55dvh; overflow: auto; }
.pdf-label-editor fieldset { min-width: 0; margin: 0; padding: 7px; border: 1px solid var(--office-line); }
.pdf-label-editor__fields { display: flex; flex-wrap: wrap; gap: 6px 10px; align-items: flex-end; }
.pdf-label-editor__fields label { display: grid; gap: 4px; min-width: 0; }
.pdf-label-editor__fields :is(input, select) {
    max-width: min(190px, 63vw); padding: 5px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px;
}
.pdf-label-editor__fields input[type='number'] { width: 6em; }
.pdf-label-editor .pdf-label-editor__preview { margin-top: 6px; color: var(--office-muted); overflow-wrap: anywhere; white-space: pre-wrap; }
</style>
