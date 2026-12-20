<template>
    <ElDialog v-model="visible" title="图片合并为 PDF" width="min(640px, calc(100% - 24px))" append-to-body @close="resetOutput">
        <p class="image-pdf__help">按列表顺序排版，图片等比居中。JPEG 自动校正方向，也可继续旋转。</p>
        <div class="image-pdf__settings">
            <label>纸张
                <select v-model="paper" aria-label="纸张规格" :disabled="working">
                    <option value="A4">A4</option>
                    <option value="A3">A3</option>
                    <option value="LETTER">Letter</option>
                </select>
            </label>
            <label>每页图片数
                <select v-model.number="imagesPerPage" aria-label="每页图片数" :disabled="working">
                    <option :value="1">1 张</option><option :value="2">2 张</option><option :value="4">4 张</option>
                </select>
            </label>
            <label v-if="imagesPerPage > 1">排版方向
                <select v-model="landscape" aria-label="排版方向" :disabled="working">
                    <option :value="false">纵向</option><option :value="true">横向</option>
                </select>
            </label>
            <label><input v-model="bookmarks" type="checkbox" :disabled="working"> 按文件名生成书签</label>
        </div>
        <p v-if="imagesPerPage > 1" class="image-pdf__help" role="status">预计共 {{ outputPages }} 页 · {{ layoutLabel }}</p>
        <ol class="image-pdf__list">
            <li v-for="(page, index) in pages" :key="page.file.id" class="image-pdf__row">
                <span class="image-pdf__name">{{ index + 1 }}. {{ page.file.name }}<small v-if="imagesPerPage > 1">
                    · PDF 第 {{ Math.floor(index / imagesPerPage) + 1 }} 页</small></span>
                <label>旋转
                    <select v-model.number="page.rotation" :aria-label="page.file.name + ' 旋转'" :disabled="working">
                        <option :value="0">自动方向</option>
                        <option :value="90">向右 90°</option>
                        <option :value="180">180°</option>
                        <option :value="270">向左 90°</option>
                    </select>
                </label>
                <button type="button" :disabled="working || index === 0" :aria-label="'上移 ' + page.file.name" @click="move(index, -1)">上移</button>
                <button type="button" :disabled="working || index === pages.length - 1" :aria-label="'下移 ' + page.file.name" @click="move(index, 1)">下移</button>
            </li>
        </ol>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template #footer>
            <ElButton @click="visible = false">{{ working ? '取消生成' : '关闭' }}</ElButton>
            <ElButton :disabled="!pages.length || working" :loading="output === 'preview'" @click="generate('preview')">预览成品</ElButton>
            <ElButton type="primary" :disabled="!pages.length || working" :loading="output === 'download'" @click="generate('download')">生成并下载 PDF</ElButton>
        </template>
    </ElDialog>
    <PdfAssemblyPreviewDialog ref="previewDialog" title="图片合并成品预览" return-label="返回图片排版" />
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { attachmentName, saveDownload } from '@/utils/attachmentDownload.js';
import PdfAssemblyPreviewDialog from './PdfAssemblyPreviewDialog.vue';

/** 按选择顺序排列图片，每页方向仅用于本次下载。@author WangYunL */
const visible = ref(false);
const pages = ref([]);
const paper = ref('A4');
const imagesPerPage = ref(1);
const landscape = ref(false);
const outputPages = computed(() => Math.ceil(pages.value.length / imagesPerPage.value));
const layoutLabel = computed(() => imagesPerPage.value === 4 ? '两行两列' : (landscape.value ? '左右排列' : '上下排列'));
const bookmarks = ref(false);
const error = ref('');
const output = ref('');
const working = computed(() => Boolean(output.value));
const previewDialog = ref(null);
let active;

function show(files) {
    resetOutput();
    pages.value = files.map(file => ({ file, rotation: 0 }));
    paper.value = 'A4';
    imagesPerPage.value = 1;
    landscape.value = false;
    bookmarks.value = false;
    error.value = '';
    visible.value = true;
}

function move(index, direction) {
    const destination = index + direction;
    if (destination < 0 || destination >= pages.value.length || working.value) return;
    const [page] = pages.value.splice(index, 1);
    pages.value.splice(destination, 0, page);
}

function cancel() {
    active?.abort();
    active = undefined;
    output.value = '';
}

function resetOutput() {
    cancel();
    previewDialog.value?.close();
}

/** 同一生成接口提供可下载成品；从预览保存时不重复排版。@author WangYunL */
async function generate(destination) {
    if (working.value || !pages.value.length) return;
    const controller = new AbortController();
    active = controller;
    output.value = destination;
    error.value = '';
    try {
        const result = await request('image-pdf', {
            method: 'POST', binary: true, includeHeaders: true, signal: controller.signal,
            json: { paper: paper.value, bookmarks: bookmarks.value,
                ...(imagesPerPage.value > 1 ? { imagesPerPage: imagesPerPage.value, landscape: landscape.value } : {}),
                pages: pages.value.map(page => ({ fileId: page.file.id, rotation: page.rotation })) }
        });
        if (controller.signal.aborted || !visible.value) return;
        const name = attachmentName(result.headers, '图片合并.pdf');
        if (destination === 'preview') {
            previewDialog.value?.show(result.blob, name);
        } else {
            saveDownload(result.blob, name);
            visible.value = false;
        }
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, '暂时无法合并所选图片。');
    } finally {
        if (active === controller) cancel();
    }
}

onBeforeUnmount(resetOutput);
defineExpose({ show });
</script>

<style scoped>
/* 长名称换行，排序与旋转控件随可用宽度排列。@author WangYunL */
.image-pdf__help { margin: 0 0 10px; color: var(--office-muted); }
.image-pdf__settings { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 16px; margin-bottom: 8px; }
.image-pdf__list { list-style: none; max-height: 48dvh; overflow: auto; margin: 0; padding: 0; }
.image-pdf__row { display: flex; flex-wrap: wrap; align-items: center; gap: 7px; padding: 7px 2px; border-bottom: 1px solid var(--office-line); }
.image-pdf__name { flex: 1 1 220px; min-width: 0; overflow-wrap: anywhere; }
.image-pdf__name small { color: var(--office-muted); }
.image-pdf__row :is(select, button), .image-pdf__settings select { padding: 4px 6px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); }
.image-pdf__row button:disabled { opacity: .55; }
</style>
