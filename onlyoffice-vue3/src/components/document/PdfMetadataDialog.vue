<template>
    <ElDialog v-model="visible" title="PDF 文档属性" class="document-dialog pdf-metadata-dialog"
        width="min(640px, calc(100% - 24px))" append-to-body destroy-on-close>
        <p v-if="loading" role="status">正在读取文档属性…</p>
        <p v-if="readError" class="document-dialog__error" role="alert">{{ readError }}</p>
        <div v-if="report && !editing" class="pdf-metadata-dialog__body">
            <p class="pdf-metadata-dialog__secondary">{{ report.pages }} 页{{ report.version ? ' · PDF ' + report.version : '' }}</p>
            <h3>文档属性</h3>
            <dl v-if="report.fields.length">
                <template v-for="(field, index) in report.fields" :key="index">
                    <dt>{{ field.label }}</dt><dd>{{ field.value }}</dd>
                </template>
            </dl>
            <p v-else>未读取到文档属性。</p>
            <details v-if="report.xmp.length">
                <summary>XMP 属性（{{ report.xmp.length }} 项）</summary>
                <dl>
                    <template v-for="field in report.xmp" :key="field.label">
                        <dt>{{ field.label }}</dt><dd>{{ field.value }}</dd>
                    </template>
                </dl>
            </details>
        </div>
        <form v-if="editing" id="pdf-publication-properties" class="pdf-metadata-dialog__form" @submit.prevent="download(true)">
            <p class="pdf-metadata-dialog__secondary">副本仅写入以下填写的属性，原有文档属性和文档级 XMP 将清除。</p>
            <label v-for="field in publicationFields" :key="field.key">
                <span>{{ field.label }}</span>
                <input v-model="publication[field.key]" maxlength="512" :disabled="saving"
                    :aria-describedby="publicationTooLong ? 'pdf-publication-error' : undefined">
            </label>
            <p v-if="publicationTooLong" id="pdf-publication-error" role="alert">每项最多 256 个字符。</p>
        </form>
        <p v-else-if="copySource" class="pdf-metadata-dialog__secondary">清理范围为文档属性和文档级 XMP。</p>
        <p v-if="copyError" class="document-dialog__error" role="alert">{{ copyError }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton @click="close">关闭</ElButton>
                <ElButton v-if="editing" :disabled="saving" @click="editPublication(false)">返回文档属性</ElButton>
                <ElButton v-if="editing" native-type="submit" form="pdf-publication-properties" type="primary"
                    :loading="saving" :disabled="!publicationFilled || publicationTooLong">下载发布副本</ElButton>
                <ElButton v-if="copySource && !editing" :disabled="loading || saving" @click="editPublication(true)">
                    设置发布属性
                </ElButton>
                <ElButton v-if="copySource && !editing" type="primary" :loading="saving" :disabled="loading" @click="download(false)">
                    下载清理副本
                </ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { readPdfDocumentMetadata } from '@/utils/pdfDocumentMetadata.js';

/** 当前已授权预览的属性仅在浏览器展示，清理请求沿用来源版本检查。@author WangYunL */
const props = defineProps({ copySource: Object });
const visible = ref(false);
const report = shallowRef(null);
const loading = ref(false);
const saving = ref(false);
const readError = ref('');
const copyError = ref('');
const notice = ref('');
const editing = ref(false);
const publication = reactive({ title: '', author: '', subject: '', keywords: '' });
const publicationFields = [
    { key: 'title', label: '标题' }, { key: 'author', label: '作者' },
    { key: 'subject', label: '主题' }, { key: 'keywords', label: '关键字' }
];
const publicationFilled = computed(() => Object.values(publication).some(value => value.trim()));
const publicationTooLong = computed(() => Object.values(publication).some(value => [...value].length > 256));
let generation = 0;
let transfer;

async function show(pdf) {
    const current = ++generation;
    visible.value = true;
    report.value = null;
    readError.value = '';
    copyError.value = '';
    notice.value = '';
    loading.value = true;
    saving.value = false;
    editing.value = false;
    for (const { key } of publicationFields) publication[key] = '';
    try {
        // 单份属性预览和双文档比较使用同一份字段读取逻辑。@author WangYunL
        const result = await readPdfDocumentMetadata(pdf);
        if (current === generation) report.value = result;
    } catch {
        if (current === generation) readError.value = '暂时无法读取此 PDF 的文档属性。';
    } finally {
        if (current === generation) loading.value = false;
    }
}

/** 发布表单从空白开始，用户可在同一文件的属性页往返检查。@author WangYunL */
function editPublication(open) {
    editing.value = open;
    copyError.value = '';
    notice.value = '';
}

async function download(publish) {
    const file = props.copySource;
    if (!file || saving.value) return;
    if (publish && (!publicationFilled.value || publicationTooLong.value)) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    copyError.value = '';
    notice.value = '';
    const action = publish ? 'publication' : 'clean';
    const json = { sourceUpdatedAt: file.updatedAt };
    if (publish) json.properties = { ...publication };
    try {
        await downloadAttachment(`pdf-metadata/${encode(file.id)}/${action}`, publish ? 'PDF-发布属性.pdf' : 'PDF-属性清理.pdf',
            current.signal, { method: 'POST', json });
        if (!current.signal.aborted) notice.value = publish ? '已写入发布属性并开始下载副本。' : '已清理文档属性并开始下载副本。';
    } catch (failure) {
        if (!current.signal.aborted) copyError.value = message(failure, '暂时无法下载 PDF 副本。');
    } finally {
        if (transfer === current) {
            transfer = null;
            saving.value = false;
        }
    }
}

function release() {
    generation++;
    transfer?.abort();
    transfer = null;
}

function close() { visible.value = false; }

watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 值按列换行，长关键字或 XMP 内容可以滚动浏览。@author WangYunL */
.pdf-metadata-dialog__body { max-height: 54dvh; overflow: auto; padding-inline-end: 3px; }
.pdf-metadata-dialog__body h3 { margin: 8px 0 5px; font-size: 14px; }
.pdf-metadata-dialog__secondary { color: var(--office-muted); margin: 6px 0; }
.pdf-metadata-dialog__body dl { display: grid; grid-template-columns: minmax(96px, 29%) minmax(0, 1fr); gap: 5px 10px; margin: 6px 0; }
.pdf-metadata-dialog__body dt, .pdf-metadata-dialog__body dd { overflow-wrap: anywhere; margin: 0; }
.pdf-metadata-dialog__body dt { color: var(--office-muted); }
.pdf-metadata-dialog__body dd { white-space: pre-wrap; }
.pdf-metadata-dialog__body details { border-top: 1px solid var(--office-line); margin-top: 10px; padding-top: 8px; }
.pdf-metadata-dialog__body summary { cursor: pointer; }
.pdf-metadata-dialog__form { display: grid; gap: 10px; }
.pdf-metadata-dialog__form label { display: grid; grid-template-columns: minmax(60px, 20%) minmax(0, 1fr); align-items: center; gap: 8px; }
.pdf-metadata-dialog__form input {
    min-width: 0; padding: 7px 9px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--el-bg-color); color: var(--el-text-color-primary);
}
@media (max-width: 640px) {
    :global(.pdf-metadata-dialog.el-dialog) { margin-block: 12px; }
}
</style>
