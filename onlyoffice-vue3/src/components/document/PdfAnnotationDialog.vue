<template>
    <ElDialog v-model="visible" title="PDF 批注" width="min(1080px, calc(100% - 24px))" top="3vh" append-to-body
        class="document-dialog pdf-review-dialog" :close-on-click-modal="false" :close-on-press-escape="false" :show-close="!saving"
        :before-close="closeFromDialog" @closed="resetIfClosed">
        <div v-if="file" class="pdf-review" :aria-busy="loading || saving">
            <p class="pdf-review__file">{{ file.name }}</p>
            <p v-if="loading" class="form-help" role="status">正在读取批注用的 PDF 快照…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <template v-if="pageCount">
                <div class="pdf-review__controls" role="toolbar" aria-label="PDF 批注工具">
                    <ElButton v-for="tool in tools" :key="tool.id" size="small" :type="selectedMode === tool.id ? 'primary' : 'default'"
                        :aria-pressed="selectedMode === tool.id" :disabled="saving" @click="changeMode(tool.id)">{{ tool.label }}</ElButton>
                    <label v-if="selectedMode !== 'NONE'" class="pdf-review__color">颜色
                        <input type="color" :value="colors[selectedMode]" :disabled="saving" aria-label="批注颜色" @change="changeColor" />
                    </label>
                    <ElButton size="small" :disabled="!history.hasSomethingToUndo || saving" @click="edit('undo')">撤销</ElButton>
                    <ElButton size="small" :disabled="!history.hasSomethingToRedo || saving" @click="edit('redo')">重做</ElButton>
                    <ElButton size="small" :disabled="!history.hasSelectedEditor || saving" @click="edit('delete')">删除所选</ElButton>
                </div>
                <div class="pdf-review__controls pdf-review__navigation" aria-label="批注页面导航">
                    <ElButton size="small" :disabled="page <= 1 || saving" @click="goTo(page - 1)">上一页</ElButton>
                    <span aria-live="polite">第 {{ page }} / {{ pageCount }} 页</span>
                    <ElButton size="small" :disabled="page >= pageCount || saving" @click="goTo(page + 1)">下一页</ElButton>
                    <label>缩放
                        <select v-model="scale" aria-label="批注缩放" :disabled="saving" @change="reader?.zoom(scale)">
                            <option value="page-width">适合宽度</option><option value="1">100%</option><option value="1.5">150%</option>
                        </select>
                    </label>
                    <span class="form-help">{{ tools.find(tool => tool.id === selectedMode)?.help }}</span>
                </div>
            </template>
            <div v-show="pageCount" class="pdf-review__stage" :inert="saving">
                <div ref="canvas" class="pdf-review__viewer" tabindex="0" aria-label="可批注 PDF 页面"><div class="pdfViewer"></div></div>
            </div>
            <div v-if="pageCount" class="pdf-review__result">
                <label for="pdf-review-name">副本文件名
                    <ElInput id="pdf-review-name" v-model="name" aria-label="批注副本文件名" maxlength="196" :disabled="saving">
                        <template #append>.pdf</template>
                    </ElInput>
                </label>
                <p v-if="result && !dirty" class="form-help" role="status">已保存 {{ result.name }}</p>
                <p v-else-if="dirty" class="form-help" role="status">批注尚未保存。</p>
            </div>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton :disabled="saving" @click="closeFromDialog(() => { visible = false; })">关闭</ElButton>
                <a v-if="result" class="document-dialog__link" :href="apiUrl(`documents/${encode(result.id)}/download`)">下载已保存副本</a>
                <ElButton v-if="result && !dirty" @click="preview">预览副本</ElButton>
                <ElButton v-if="pageCount" type="primary" :loading="saving" :disabled="!name.trim() || (result && !dirty)" @click="save">保存批注副本</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { nextTick, onBeforeUnmount, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput, ElMessageBox } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { createPdfPreview, loadPdfPreview } from '@/utils/pdfPreviewViewer.js';
import { newOperation } from '@/utils/operationId.js';

/** 在独立 PDF.js 画布编辑已读快照，仅在确认保存时创建文件库副本。@author WangYunL */
const emit = defineEmits(['created', 'preview']);
const visible = ref(false);
const file = shallowRef(null);
const result = shallowRef(null);
const name = ref('');
const canvas = ref(null);
const page = ref(1);
const pageCount = ref(0);
const loading = ref(false);
const saving = ref(false);
const dirty = ref(false);
const error = ref('');
const scale = ref('page-width');
const selectedMode = ref('NONE');
const history = shallowRef({});
const maxBytes = 48 * 1024 * 1024;
const maxPages = 300;
const tools = [
    { id: 'NONE', label: '选择', help: '可翻页或选择原文。' },
    { id: 'HIGHLIGHT', label: '高亮', help: '拖选文字，或在扫描页上拖动画出高亮区域。' },
    { id: 'FREETEXT', label: '文字批注', help: '点击页面后输入文字，点空白处完成。' },
    { id: 'INK', label: '手绘', help: '在页面上拖动画笔，切换工具即可完成。' }
];
const defaultColors = { HIGHLIGHT: '#fff066', FREETEXT: '#ae213a', INK: '#2456ad' };
const colors = reactive({ ...defaultColors });
let reader;
let pdf;
let transfer;
let savedFingerprint;
let pending;

async function show(documentFile) {
    release();
    file.value = documentFile;
    result.value = null;
    page.value = 1;
    pageCount.value = 0;
    dirty.value = false;
    savedFingerprint = undefined;
    pending = null;
    error.value = '';
    scale.value = 'page-width';
    history.value = {};
    selectedMode.value = 'NONE';
    Object.assign(colors, defaultColors);
    name.value = documentFile.name.replace(/\.pdf$/i, '').slice(0, 188).replace(/[\ud800-\udbff]$/u, '') + '-批注';
    visible.value = true;
    const controller = new AbortController();
    transfer = controller;
    loading.value = true;
    try {
        if (documentFile.size > maxBytes) throw new Error('PDF 批注支持最多 48 MiB 的文件。');
        const [dependencies, blob] = await Promise.all([
            loadPdfPreview(), request(`documents/${encode(documentFile.id)}/quick-preview`, { binary: true, signal: controller.signal })
        ]);
        if (blob.size > maxBytes) throw new Error('PDF 批注支持最多 48 MiB 的文件。');
        const data = new Uint8Array(await blob.arrayBuffer());
        await nextTick();
        if (controller.signal.aborted || !canvas.value) return;
        reader = createPdfPreview(dependencies, data, canvas.value, {
            initialized(count) {
                if (controller.signal.aborted) return;
                if (count > maxPages) {
                    error.value = 'PDF 批注支持最多 300 页。';
                    return;
                }
                pageCount.value = count;
                reader.zoom(scale.value);
            },
            pageChanged(number) { if (!controller.signal.aborted) page.value = number; },
            pageRendered(failure) { if (failure && !controller.signal.aborted) error.value = '当前页无法绘制，请切换页面。'; },
            matches() {},
            modified() { if (!controller.signal.aborted) dirty.value = true; },
            editorMode(mode) {
                if (controller.signal.aborted) return;
                selectedMode.value = tools.find(tool => reader.editor.modes[tool.id] === mode)?.id || 'NONE';
                reader.editor.color(selectedMode.value, colors[selectedMode.value]);
            },
            editorState(state) {
                if (controller.signal.aborted) return;
                history.value = state;
                queueMicrotask(syncDirty);
            }
        }, undefined, { editing: true });
        pdf = await reader.promise;
        savedFingerprint = fingerprint();
    } catch (failure) {
        if (!controller.signal.aborted) {
            error.value = message(failure, '无法打开 PDF 批注。');
            reader?.destroy();
            reader = null;
        }
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

function changeMode(mode) {
    reader?.editor?.mode(mode);
}

function changeColor(event) {
    const color = event.target.value;
    colors[selectedMode.value] = color;
    reader?.editor?.color(selectedMode.value, color);
}

function edit(action) { reader?.editor?.action(action); }
function goTo(number) { reader?.goTo(number); }

/** 撤销一个已保存批注也是改动，按序列化状态判断是否仍有未保存的批注。@author WangYunL */
function fingerprint() { return pdf?.annotationStorage.serializable.hash; }
function syncDirty() { if (pdf) dirty.value = fingerprint() !== savedFingerprint; }

async function save() {
    if (saving.value || !pdf || !reader?.editor?.available()) return;
    error.value = '';
    const stem = name.value.trim().replace(/\.pdf$/i, '').trim();
    if (!stem || /[\\/:*?"<>|\p{Cc}]/u.test(stem)) { error.value = '请输入有效的副本名称。'; return; }
    reader.editor.commit();
    if (!pdf.annotationStorage.size) { error.value = '请先在页面上添加批注。'; return; }
    const savingFingerprint = fingerprint();
    saving.value = true;
    try {
        if (!pending || pending.fingerprint !== savingFingerprint || pending.name !== stem) {
            pending = { fingerprint: savingFingerprint, name: stem, bytes: await pdf.saveDocument(), operation: newOperation() };
        }
        const body = new FormData();
        body.append('file', new Blob([pending.bytes], { type: 'application/pdf' }), stem + '.pdf');
        body.append('name', stem);
        body.append('operationId', pending.operation);
        const created = await request(`documents/${encode(file.value.id)}/annotated-copy`, { method: 'POST', body, signal: transfer?.signal });
        result.value = { ...created, fileManagementAllowed: true };
        savedFingerprint = savingFingerprint;
        pending = null;
        syncDirty();
        emit('created', result.value);
    } catch (failure) {
        if (!transfer?.signal.aborted) {
            dirty.value = true;
            error.value = message(failure, '保存批注副本失败，可以重试。');
        }
    } finally { saving.value = false; }
}

async function closeFromDialog(done) {
    if (saving.value) return;
    reader?.editor?.commit();
    syncDirty();
    if (dirty.value) {
        const confirmed = await ElMessageBox.confirm('尚未保存的批注会丢失。', '关闭批注', {
            confirmButtonText: '放弃并关闭', cancelButtonText: '继续批注', type: 'warning'
        }).then(() => true, () => false);
        if (!confirmed) return;
    }
    done();
}

function preview() {
    visible.value = false;
    emit('preview', result.value);
}

function release() {
    transfer?.abort();
    reader?.destroy();
    reader = null;
    pdf = null;
    pending = null;
}

function resetIfClosed() { if (!visible.value) release(); }
onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 复用阅读器的单页布局，工具按窄屏空间自动换行。@author WangYunL */
.pdf-review { display: grid; gap: 9px; min-width: 0; }
.pdf-review__file { margin: 0; font-weight: 600; color: var(--office-ink); overflow-wrap: anywhere; }
.pdf-review__controls { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.pdf-review__controls :deep(.el-button) { margin: 0; }
.pdf-review__navigation { color: var(--office-muted); font-size: 13px; }
.pdf-review__navigation select { margin-inline-start: 4px; padding: 3px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px; }
.pdf-review__color { display: flex; align-items: center; gap: 4px; font-size: 13px; }
.pdf-review__color input { width: 32px; height: 25px; padding: 2px; border: 1px solid var(--office-line); background: var(--office-surface); }
.pdf-review__stage { position: relative; min-width: 0; height: 54dvh; min-height: 210px; border: 1px solid var(--office-line); background: var(--office-table-head); }
.pdf-review__viewer { position: absolute; inset: 0; overflow: auto; }
.pdf-review__viewer :deep(.pdfViewer) { --viewer-container-height: 54dvh; }
.pdf-review__result { display: flex; align-items: end; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.pdf-review__result label { display: grid; gap: 3px; min-width: 0; width: min(360px, 100%); }
.pdf-review .form-help { margin: 0; }
@media (max-width: 530px) { .pdf-review__stage { height: 42dvh; } .pdf-review__viewer :deep(.pdfViewer) { --viewer-container-height: 42dvh; } }
</style>
