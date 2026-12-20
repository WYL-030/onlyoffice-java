<template>
    <ElDialog v-model="visible" title="识别选区文字" class="document-dialog" width="min(780px, calc(100% - 24px))"
        top="6vh" append-to-body destroy-on-close @close="release">
        <section class="crop-ocr" aria-label="待识别的图片区域">
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-else-if="!url" role="status">正在准备选区…</p>
            <template v-else>
                <p class="form-help">选区 {{ size }}。仅识别下方内容，使用工作台当前配置的引擎。</p>
                <img ref="sample" :src="url" alt="待识别选区" @load="ready = true" @error="error = '无法加载选区，请重新框选。'">
                <DocumentOcrPanel v-if="visible && ready" single-page :read-page="readSelection"
                    :enable-table-import="enableTableImport" @ocr-table="emit('ocr-table', $event)" @close="visible = false" />
            </template>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">返回裁剪</ElButton>
            </div>
        </section>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { rasterImage, rasterScale } from '@/utils/ocrRaster.js';
import { renderImageCrop } from '@/utils/imageCropExport.js';
import DocumentOcrPanel from './DocumentOcrPanel.vue';

/** 每次打开生成独立的选区预览，识别只接收这份预览的像素。@author WangYunL 2026-12-20 */
const props = defineProps({
    image: { type: Object, required: true },
    crop: { type: Object, required: true },
    rotation: { type: Number, required: true },
    horizontal: Boolean,
    vertical: Boolean,
    enableTableImport: Boolean
});
const emit = defineEmits(['ocr-table']);
const visible = ref(false);
const sample = ref(null);
const ready = ref(false);
const size = ref('');
const url = ref('');
const error = ref('');
let task;

/**
 * 关闭时撤销未完成的生成任务并释放本机图片地址。
 * @returns {void} 清理当前选区识别状态。
 * @author WangYunL 2026-12-20
 */
function release() {
    task?.abort();
    if (url.value) URL.revokeObjectURL(url.value);
    url.value = error.value = '';
    ready.value = false;
}

/**
 * 按实际选区像素取样，忽略导出尺寸、预览缩放、纸张和有损压缩设置。
 * @returns {Promise<void>} 显示选区图片，等待用户明确启动识别。
 * @author WangYunL 2026-12-20
 */
async function show() {
    release();
    visible.value = true;
    const current = new AbortController();
    task = current;
    const crop = { ...props.crop };
    const factor = rasterScale(crop.width, crop.height, 1);
    const width = Math.max(1, Math.floor(crop.width * factor));
    const height = Math.max(1, Math.floor(crop.height * factor));
    size.value = crop.width + ' × ' + crop.height + ' 像素';
    if (factor < 1) size.value += '，识别时缩至 ' + width + ' × ' + height;
    try {
        const blob = await renderImageCrop(props.image, {
            crop, width, height, format: 'png', rotation: props.rotation,
            flipHorizontal: props.horizontal, flipVertical: props.vertical
        }, current.signal);
        if (!current.signal.aborted) url.value = URL.createObjectURL(blob);
    } catch (failure) {
        if (!current.signal.aborted) error.value = failure.message || '暂时无法生成选区。';
    }
}

/**
 * 从已核对的选区准备白底识别画布。不使用原图作为失败回退。
 * @param {number} page 单图识别固定为第一页。
 * @param {AbortSignal} signal 当前识别的取消信号。
 * @returns {Promise<HTMLCanvasElement>} 选区识别画布。
 * @author WangYunL 2026-12-20
 */
function readSelection(page, signal) {
    if (!ready.value || page !== 1) throw new Error('请等待选区加载完成。');
    return rasterImage(sample.value, signal);
}

onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 保持预览不拉伸，窄屏下工具按原识别面板自动换行。@author WangYunL 2026-12-20 */
.crop-ocr { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; }
.crop-ocr p { margin: 0; }
.crop-ocr img { display: block; max-width: 100%; max-height: 32dvh; margin: auto; background: white; object-fit: contain; }
</style>
