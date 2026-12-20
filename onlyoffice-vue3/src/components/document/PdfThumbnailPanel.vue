<template>
    <nav class="pdf-thumbnail-panel" aria-label="PDF 页面缩略图">
        <div class="pdf-thumbnail-panel__toolbar">
            <button type="button" :disabled="group === 0" @click="group--">上一组</button>
            <span role="status">第 {{ first }}–{{ last }} 页 / 共 {{ documentPdf.numPages }} 页</span>
            <button type="button" :disabled="group === lastGroup" @click="group++">下一组</button>
            <button v-if="group !== currentGroup" type="button" @click="group = currentGroup">回到当前页</button>
        </div>
        <div class="pdf-thumbnail-panel__toolbar">
            <label>缩略图大小
                <select v-model="size" aria-label="缩略图大小">
                    <option v-for="(preset, name) in sizes" :key="name" :value="name">{{ preset.label }}</option>
                </select>
            </label>
            <form class="pdf-thumbnail-panel__group-jump" @submit.prevent="browseGroup">
                <label>浏览页码 <input v-model.trim="pageInput" inputmode="numeric" maxlength="8" :placeholder="String(first)"
                    :aria-invalid="Boolean(jumpError)" @input="jumpError = ''"></label>
                <button type="submit" :disabled="!pageInput">查看所在组</button>
            </form>
        </div>
        <p v-if="jumpError" class="pdf-thumbnail-panel__error" role="alert">{{ jumpError }}</p>
        <ol :key="group" ref="grid" class="pdf-thumbnail-panel__grid"
            :style="{ '--thumb-column': preset.column + 'px', '--thumb-height': preset.height + 'px' }">
            <li v-for="number in numbers" :key="number">
                <button type="button" :aria-current="number === page ? 'page' : undefined" @click="emit('page', number)">
                    <span class="pdf-thumbnail-panel__image">
                        <img v-if="images[number]" :src="images[number]" alt="" draggable="false">
                        <small v-else>{{ images[number] === null ? '图像不可用' : '加载中…' }}</small>
                    </span>
                    <strong>第 {{ number }} 页</strong>
                    <small v-if="pageLabels[number - 1]">标签 {{ pageLabels[number - 1] }}</small>
                </button>
            </li>
        </ol>
    </nav>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';

/** 缩略图导航只使用当前授权文档的快照，跳转仍以物理页为准。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    page: { type: Number, required: true },
    pageLabels: { type: Array, default: () => [] },
    rotation: { type: Number, default: 0 }
});
const emit = defineEmits(['page']);
/** 大图使用对应分辨率重绘，标准模式沿用原布局。@author WangYunL */
const sizes = {
    compact: { label: '紧凑', column: 68, height: 68, raster: { width: 144, height: 192 } },
    normal: { label: '标准', column: 85, height: 92, raster: { width: 200, height: 240 } },
    large: { label: '大图', column: 180, height: 166, raster: { width: 340, height: 420 } }
};
const size = defineModel('size', { type: String, default: 'normal' });
const preset = computed(() => sizes[size.value] ?? sizes.normal);
const groupSize = 12;
const currentGroup = computed(() => Math.floor((props.page - 1) / groupSize));
const lastGroup = computed(() => Math.ceil(props.documentPdf.numPages / groupSize) - 1);
const group = ref(currentGroup.value);
const images = ref({});
const grid = ref(null);
const pageInput = ref('');
const jumpError = ref('');
const first = computed(() => group.value * groupSize + 1);
const last = computed(() => Math.min(first.value + groupSize - 1, props.documentPdf.numPages));
const numbers = computed(() => Array.from({ length: last.value - first.value + 1 }, (_, index) => first.value + index));

watch([() => props.page, () => props.documentPdf], () => { group.value = currentGroup.value; });
watch(() => props.documentPdf, () => {
    pageInput.value = '';
    jumpError.value = '';
});

/** 浏览远处的缩略图组时保留主画布位置，点击卡片才跳页。@author WangYunL */
function browseGroup() {
    const number = Number(pageInput.value);
    if (!/^\d+$/.test(pageInput.value) || number < 1 || number > props.documentPdf.numPages) {
        jumpError.value = `请输入 1 至 ${props.documentPdf.numPages} 的物理页码。`;
        return;
    }
    jumpError.value = '';
    group.value = Math.floor((number - 1) / groupSize);
}

/** 跟随阅读页时只滚动缩略图清单，避免移动 PDF 主画布。@author WangYunL */
watch([group, grid, preset, () => props.page], () => {
    if (group.value !== currentGroup.value || !props.page) return;
    const list = grid.value;
    const button = list?.querySelector('[aria-current="page"]');
    if (!button) return;
    const bounds = list.getBoundingClientRect();
    const active = button.getBoundingClientRect();
    if (active.top < bounds.top) list.scrollTop += active.top - bounds.top;
    else if (active.bottom > bounds.bottom) list.scrollTop += active.bottom - bounds.bottom;
}, { flush: 'post', immediate: true });

/** 逐张绘制当前组，切组、换文件或隐藏侧栏时取消上一组。@author WangYunL */
watch([() => props.documentPdf, group, () => props.rotation, preset], async ([documentPdf, , rotation, { raster }], _, onCleanup) => {
    const controller = new AbortController();
    const { signal } = controller;
    onCleanup(() => controller.abort());
    images.value = {};
    for (const number of numbers.value) {
        if (signal.aborted) return;
        try {
            const image = await renderPdfPageThumbnail(documentPdf, number, rotation, signal, raster);
            if (!signal.aborted) images.value[number] = image;
        } catch {
            if (!signal.aborted) images.value[number] = null;
        }
    }
}, { immediate: true });
</script>

<style scoped>
/* 工具栏保持可用，缩略图区域根据侧栏宽度自动分列。@author WangYunL */
.pdf-thumbnail-panel { display: flex; flex-direction: column; min-width: 0; max-height: min(56dvh, 780px); padding: 8px; border-inline-end: 1px solid var(--office-line); }
.pdf-thumbnail-panel__toolbar { display: flex; flex-wrap: wrap; flex: none; align-items: center; gap: 5px; margin-bottom: 8px; }
.pdf-thumbnail-panel__toolbar span { font-size: 12px; color: var(--office-muted); }
.pdf-thumbnail-panel__toolbar label, .pdf-thumbnail-panel__group-jump { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.pdf-thumbnail-panel__toolbar input { width: 7ch; }
.pdf-thumbnail-panel__error { margin: 0 0 5px; color: var(--el-color-danger); overflow-wrap: anywhere; }
.pdf-thumbnail-panel__grid { display: grid; align-content: start; grid-template-columns: repeat(auto-fill, minmax(min(100%, var(--thumb-column)), 1fr)); gap: 6px; overflow: auto; margin: 0; padding: 2px; list-style: none; }
.pdf-thumbnail-panel__grid button { display: grid; justify-items: center; gap: 3px; width: 100%; min-height: 100%; overflow-wrap: anywhere; }
.pdf-thumbnail-panel__grid button[aria-current] { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.pdf-thumbnail-panel__image { display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); width: 100%; height: var(--thumb-height); place-items: center; background: var(--office-soft); }
.pdf-thumbnail-panel__image img { display: block; width: 100%; height: 100%; object-fit: contain; }
.pdf-thumbnail-panel__grid small { color: var(--office-muted); }
@media (max-width: 640px) {
    .pdf-thumbnail-panel { max-height: 32dvh; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
