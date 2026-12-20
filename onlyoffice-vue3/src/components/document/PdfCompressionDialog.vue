<template>
    <ElDialog v-model="visible" title="压缩 PDF" class="document-dialog pdf-compression-dialog"
        append-to-body destroy-on-close width="min(600px, calc(100% - 24px))">
        <p class="pdf-compression__file">{{ copySource.name }} · {{ formatSize(copySource.size) }}</p>
        <fieldset class="pdf-compression__profiles">
            <legend>压缩档位</legend>
            <label v-for="option in options" :key="option.code" class="pdf-compression__option">
                <input v-model="profile" type="radio" name="pdf-compression-profile" :value="option.code" :disabled="working">
                <span><strong>{{ option.label }}</strong><small>{{ option.detail }}</small></span>
            </label>
        </fieldset>
        <p v-if="working" class="form-help" role="status">正在生成压缩副本…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <section v-if="result" class="pdf-compression__result" aria-label="压缩结果">
            <dl>
                <div><dt>原始大小</dt><dd>{{ formatSize(result.sourceBytes) }}</dd></div>
                <div><dt>输出大小</dt><dd>{{ formatSize(result.outputBytes) }}</dd></div>
                <div><dt>节省</dt><dd>{{ result.savings }}%</dd></div>
            </dl>
            <p class="form-help" role="status">
                {{ result.changed ? (result.images ? `已优化 ${result.images} 张图像资源。` : '已整理 PDF 对象。') : '当前档位未减小体积，可下载原文件。' }}
            </p>
            <a v-if="result.changed" class="document-dialog__link" :href="result.url" target="_blank" rel="noopener">预览压缩副本</a>
        </section>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton @click="close">{{ working ? '取消等待' : '关闭' }}</ElButton>
                <ElButton v-if="!result" type="primary" :loading="working" @click="generate">生成压缩副本</ElButton>
                <a v-else class="document-dialog__link" :href="result.url" :download="result.name">
                    {{ result.changed ? '下载压缩副本' : '下载原文件' }}
                </a>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { attachmentName } from '@/utils/attachmentDownload.js';
import { formatSize } from '@/utils/format.js';

/** 压缩结果保存在当前弹窗，先查看体积和预览，再单独下载。@author WangYunL */
const props = defineProps({ copySource: { type: Object, required: true } });
const options = [
    { code: 'lossless', label: '无损整理', detail: '重整 PDF 对象，保留图像像素。' },
    { code: 'clear', label: '清晰优先', detail: '图片最长边 2600 像素，保留较高质量。' },
    { code: 'balanced', label: '均衡', detail: '图片最长边 1800 像素。' },
    { code: 'small', label: '体积优先', detail: '图片最长边 1280 像素。' }
];
const visible = ref(false);
const profile = ref('balanced');
const working = ref(false);
const error = ref('');
const result = shallowRef(null);
let transfer;

function resetResult() {
    if (result.value) URL.revokeObjectURL(result.value.url);
    result.value = null;
    error.value = '';
}

function cancel() {
    transfer?.abort();
    transfer = null;
    working.value = false;
    resetResult();
}

function show() {
    cancel();
    profile.value = 'balanced';
    visible.value = true;
}

function close() {
    visible.value = false;
}

async function generate() {
    if (working.value) return;
    const file = props.copySource;
    const controller = new AbortController();
    transfer = controller;
    resetResult();
    working.value = true;
    try {
        const { blob, headers } = await request(`pdf-compression/${encode(file.id)}/download`, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt, profile: profile.value },
            binary: true, includeHeaders: true, signal: controller.signal
        });
        controller.signal.throwIfAborted();
        const sourceBytes = Number(headers.get('X-Office-Input-Bytes'));
        const images = Number(headers.get('X-Office-Optimized-Images'));
        if (!blob.type.startsWith('application/pdf') || !(sourceBytes >= blob.size && blob.size > 0)) {
            throw new Error('压缩结果无法读取，请重试。');
        }
        const changed = blob.size < sourceBytes;
        const name = changed ? attachmentName(headers, 'PDF-压缩副本.pdf') : file.name;
        result.value = { url: URL.createObjectURL(blob), name, changed, images, sourceBytes, outputBytes: blob.size,
            savings: ((sourceBytes - blob.size) * 100 / sourceBytes).toFixed(1) };
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '暂时无法压缩此 PDF，请重试。');
    } finally {
        if (transfer === controller) {
            transfer = null;
            working.value = false;
        }
    }
}

watch(profile, resetResult);
watch(visible, opened => { if (!opened) cancel(); }, { flush: 'sync' });
onBeforeUnmount(cancel);
defineExpose({ show, close });
</script>

<style scoped>
.pdf-compression__file { margin: 0 0 12px; color: var(--office-muted); overflow-wrap: anywhere; }
.pdf-compression__profiles { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; border: 0; padding: 0; margin: 0; }
.pdf-compression__profiles legend { padding: 0; margin-bottom: 6px; font-weight: 600; }
.pdf-compression__option { display: flex; align-items: start; gap: 7px; padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; cursor: pointer; }
.pdf-compression__option:has(:checked) { border-color: var(--office-accent); background: var(--office-accent-soft); }
.pdf-compression__option input { margin: 3px 0 0; accent-color: var(--office-accent); }
.pdf-compression__option small { display: block; margin-top: 3px; color: var(--office-muted); }
.pdf-compression__result { margin-top: 12px; padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.pdf-compression__result dl { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 6px; margin: 0; }
.pdf-compression__result dt { color: var(--office-muted); font-size: 13px; }
.pdf-compression__result dd { margin: 3px 0 0; font-weight: 600; }
@media (max-width: 460px) {
    .pdf-compression__profiles { grid-template-columns: minmax(0, 1fr); }
}
</style>
