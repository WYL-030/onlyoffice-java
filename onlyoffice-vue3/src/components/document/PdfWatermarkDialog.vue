<template>
    <ElDialog v-model="visible" title="添加 PDF 水印" class="document-dialog pdf-watermark-dialog"
        width="min(850px, calc(100% - 24px))" append-to-body destroy-on-close>
        <form @submit.prevent="download">
            <div class="pdf-watermark-dialog__layout">
                <section class="pdf-watermark-dialog__preview" aria-label="水印样张">
                    <label>样张页
                        <input type="number" min="1" :max="pageCount" step="1" :value="samplePage"
                            :disabled="saving" @change="changeSample" />
                    </label>
                    <p v-if="loading" role="status">正在绘制样张…</p>
                    <p v-if="previewError" class="document-dialog__error" role="alert">{{ previewError }}</p>
                    <div v-if="image" class="pdf-watermark-dialog__sheet">
                        <img :src="image" alt="PDF 水印位置示意" @load="readDimensions" />
                        <div v-if="mode === 'text' && validText && imageSize" class="pdf-watermark-dialog__layer" :class="{ tiled: layout === 'tiled' }"
                            aria-hidden="true">
                            <span v-for="index in layout === 'tiled' ? 6 : 1" :key="index" :style="stampStyle">{{ normalizedText }}</span>
                        </div>
                        <img v-else-if="mode === 'image' && watermarkSize && imageSize" class="pdf-watermark-dialog__image"
                            :src="watermarkUrl" :style="imageStampStyle" alt="" aria-hidden="true" />
                    </div>
                </section>
                <div class="pdf-watermark-dialog__settings">
                    <fieldset :disabled="saving">
                        <legend>水印</legend>
                        <div class="pdf-watermark-dialog__row">
                            <label><input v-model="mode" type="radio" value="text" />文字</label>
                            <label><input v-model="mode" type="radio" value="image" />图片</label>
                        </div>
                        <label v-if="mode === 'text'">水印内容
                            <input v-model="text" type="text" maxlength="144" required />
                        </label>
                        <div v-if="mode === 'text'" class="pdf-watermark-dialog__row">
                            <label>布局
                                <select v-model="layout">
                                    <option value="center">居中</option>
                                    <option value="tiled">平铺</option>
                                </select>
                            </label>
                            <label>方向
                                <select v-model.number="angle">
                                    <option value="35">向右上</option>
                                    <option value="0">水平</option>
                                    <option value="-35">向右下</option>
                                </select>
                            </label>
                        </div>
                        <template v-else>
                            <label>水印图片
                                <input type="file" accept=".jpg,.jpeg,.png,image/jpeg,image/png" @change="chooseImage" />
                            </label>
                            <small v-if="watermarkFile">{{ watermarkFile.name }}</small>
                            <p v-if="watermarkError" class="document-dialog__error" role="alert">{{ watermarkError }}</p>
                            <label>位置
                                <select v-model="imagePlacement" aria-label="图片水印位置">
                                    <option value="center">居中</option>
                                    <option value="top-right">右上角</option>
                                    <option value="bottom-right">右下角</option>
                                </select>
                            </label>
                            <label>大小 {{ imagePercent }}%（以页面短边计）
                                <input v-model.number="imagePercent" type="range" min="10" max="60" aria-label="图片水印大小" />
                            </label>
                        </template>
                        <label>不透明度 {{ opacity }}%
                            <input v-model.number="opacity" type="range" min="1" max="100" aria-label="水印不透明度" />
                        </label>
                    </fieldset>
                    <fieldset :disabled="saving">
                        <legend>应用范围</legend>
                        <label><input v-model="scope" type="radio" value="current" />当前第 {{ samplePage }} 页</label>
                        <label><input v-model="scope" type="radio" value="range" />指定页码</label>
                        <label><input v-model="scope" type="radio" value="all" />整份 PDF</label>
                        <input v-if="scope === 'range'" v-model.trim="range" type="text" :maxlength="pdfPageRangeLimit"
                            aria-label="水印页码" placeholder="例如 1,3-5 或 1-9/2" />
                    </fieldset>
                    <p v-if="mode === 'text' && !validText" class="document-dialog__error" role="alert">请输入 1 至 72 个可显示的单行字符。</p>
                    <p v-if="pagePlan.error" class="document-dialog__error" role="alert">{{ pagePlan.error }}</p>
                    <p v-else class="pdf-watermark-dialog__muted">将为 {{ pagePlan.count }} 页添加水印。</p>
                </div>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer pdf-watermark-dialog__actions">
                <ElButton @click="close">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!validWatermark || !!pagePlan.error">
                    下载水印副本
                </ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { pdfPageRangeLimit, planPdfCopyPages } from '@/utils/pdfPageRanges.js';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';

/** 文字与图片共用已授权快照、样张和页面范围。@author WangYunL */
const props = defineProps({ copySource: Object });
const visible = ref(false);
const mode = ref('text');
const text = ref('内部资料');
const layout = ref('center');
const angle = ref(35);
const opacity = ref(22);
const scope = ref('all');
const range = ref('1');
const samplePage = ref(1);
const pageCount = ref(0);
const image = ref('');
const imageSize = shallowRef(null);
const watermarkFile = shallowRef(null);
const watermarkUrl = ref('');
const watermarkSize = shallowRef(null);
const watermarkError = ref('');
const imagePlacement = ref('center');
const imagePercent = ref(30);
const maxImageBytes = 5 * 1024 * 1024;
const loading = ref(false);
const saving = ref(false);
const previewError = ref('');
const error = ref('');
const notice = ref('');
let documentPdf;
let preview;
let transfer;

const normalizedText = computed(() => text.value.trim());
const validText = computed(() => Boolean(normalizedText.value) && [...normalizedText.value].length <= 72
    && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(normalizedText.value));
const validWatermark = computed(() => mode.value === 'text' ? validText.value : Boolean(watermarkFile.value && watermarkSize.value));
const pagePlan = computed(() => planPdfCopyPages(scope.value, range.value, samplePage.value, pageCount.value));
const stampStyle = computed(() => {
    const size = imageSize.value;
    if (!size) return {};
    const tiled = layout.value === 'tiled';
    const width = size.width / (tiled ? 2 : 1);
    const height = size.height / (tiled ? 3 : 1);
    const ctx = document.createElement('canvas').getContext('2d');
    ctx.font = '100px "Noto Sans SC", "Microsoft YaHei", SimHei, sans-serif';
    const em = ctx.measureText(normalizedText.value).width / 100;
    const radians = angle.value * Math.PI / 180;
    const cos = Math.abs(Math.cos(radians));
    const sin = Math.abs(Math.sin(radians));
    const fontSize = Math.min(Math.min(width, height) * (tiled ? .18 : .105),
        width * .82 / (em * cos + sin), height * .82 / (em * sin + cos));
    return { fontSize: `${fontSize * 100 / size.width}cqw`, opacity: opacity.value / 100, transform: `rotate(${-angle.value}deg)` };
});
/** 按样张可视短边等比缩放，与后端图片版式使用相同的边距。@author WangYunL */
const imageStampStyle = computed(() => {
    const page = imageSize.value;
    const mark = watermarkSize.value;
    if (!page || !mark) return {};
    const short = Math.min(page.width, page.height);
    const width = short * imagePercent.value * mark.width / Math.max(mark.width, mark.height) / page.width;
    const style = { width: `${width}%`, opacity: opacity.value / 100 };
    if (imagePlacement.value === 'center') {
        return { ...style, top: '50%', left: '50%', transform: 'translate(-50%, -50%)' };
    }
    const vertical = imagePlacement.value === 'top-right' ? 'top' : 'bottom';
    return { ...style, right: `${5 * short / page.width}%`, [vertical]: `${5 * short / page.height}%` };
});

function readDimensions(event) {
    const image = event.target;
    imageSize.value = { width: image.naturalWidth, height: image.naturalHeight };
}

function clearImage() {
    if (watermarkUrl.value) URL.revokeObjectURL(watermarkUrl.value);
    watermarkFile.value = null;
    watermarkUrl.value = '';
    watermarkSize.value = null;
    watermarkError.value = '';
}

async function chooseImage(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    clearImage();
    if (!file) return;
    if (!/\.(?:jpe?g|png)$/i.test(file.name) || !file.size || file.size > maxImageBytes) {
        watermarkError.value = '请选择不超过 5 MiB 的 JPG、JPEG 或 PNG 图片。';
        return;
    }
    const url = URL.createObjectURL(file);
    watermarkUrl.value = url;
    watermarkFile.value = file;
    try {
        const probe = new Image();
        probe.src = url;
        await probe.decode();
        if (watermarkUrl.value !== url) return;
        watermarkSize.value = { width: probe.naturalWidth, height: probe.naturalHeight };
    } catch {
        if (watermarkUrl.value === url) {
            clearImage();
            watermarkError.value = '暂时无法读取该图片。';
        }
    }
}

function release() {
    preview?.abort();
    transfer?.abort();
    preview = null;
    transfer = null;
    documentPdf = null;
    clearImage();
}

function show(pdf, page) {
    release();
    documentPdf = pdf;
    mode.value = 'text';
    imagePlacement.value = 'center';
    imagePercent.value = 30;
    text.value = '内部资料';
    layout.value = 'center';
    angle.value = 35;
    opacity.value = 22;
    scope.value = 'all';
    range.value = String(page);
    pageCount.value = pdf.numPages;
    error.value = '';
    notice.value = '';
    saving.value = false;
    visible.value = true;
    void loadSample(page);
}

async function loadSample(page) {
    preview?.abort();
    samplePage.value = page;
    image.value = '';
    imageSize.value = null;
    previewError.value = '';
    loading.value = true;
    const current = new AbortController();
    preview = current;
    try {
        const result = await renderPdfPageThumbnail(documentPdf, page, 0, current.signal, { width: 700, height: 820 });
        if (!current.signal.aborted) image.value = result;
    } catch {
        if (!current.signal.aborted) previewError.value = '暂时无法显示水印样张。';
    } finally {
        if (preview === current) {
            preview = null;
            loading.value = false;
        }
    }
}

function changeSample(event) {
    const field = event.target;
    const number = Number(field.value);
    if (!Number.isInteger(number) || number < 1 || number > pageCount.value) field.value = String(samplePage.value);
    else if (number !== samplePage.value) void loadSample(number);
}

async function download() {
    const file = props.copySource;
    if (!file || saving.value || !validWatermark.value || pagePlan.value.error) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        const path = `pdf-watermark/${encode(file.id)}`;
        const settings = { sourceUpdatedAt: file.updatedAt, pages: pagePlan.value.value, opacity: opacity.value };
        if (mode.value === 'image') {
            const body = new FormData();
            const json = JSON.stringify({ ...settings, placement: imagePlacement.value, size: imagePercent.value });
            body.append('settings', new Blob([json], { type: 'application/json' }));
            body.append('image', watermarkFile.value);
            await downloadAttachment(`${path}/image`, 'PDF-图片水印.pdf', current.signal, { method: 'POST', body });
        } else {
            await downloadAttachment(path, 'PDF-水印副本.pdf', current.signal, {
                method: 'POST', json: { ...settings, text: normalizedText.value, layout: layout.value, angle: angle.value }
            });
        }
        if (!current.signal.aborted) notice.value = '已生成水印副本并开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法下载水印副本。');
    } finally {
        if (transfer === current) {
            transfer = null;
            saving.value = false;
        }
    }
}

function close() { visible.value = false; }

watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 使用页面自身宽高作为水印样张基准，布局随弹窗宽度变化。@author WangYunL */
.pdf-watermark-dialog__layout { display: grid; grid-template-columns: minmax(0, 1.6fr) minmax(215px, 1fr); gap: 12px; }
.pdf-watermark-dialog__preview { min-width: 0; text-align: center; border: 1px solid var(--office-line); background: var(--office-table-head); border-radius: 8px; padding: 8px; }
.pdf-watermark-dialog__preview label { display: flex; align-items: center; justify-content: center; gap: 6px; margin-bottom: 7px; }
.pdf-watermark-dialog__preview input { width: 4em; }
.pdf-watermark-dialog__sheet { position: relative; display: inline-block; max-width: 100%; overflow: hidden; line-height: 0; vertical-align: top; }
.pdf-watermark-dialog__sheet img { display: block; max-width: 100%; max-height: 51dvh; }
.pdf-watermark-dialog__sheet .pdf-watermark-dialog__image { position: absolute; max-width: none; max-height: none; pointer-events: none; }
.pdf-watermark-dialog__layer { position: absolute; inset: 0; display: grid; place-items: center; container-type: inline-size; pointer-events: none; }
.pdf-watermark-dialog__layer.tiled { grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-rows: repeat(3, minmax(0, 1fr)); }
.pdf-watermark-dialog__layer span { color: #454f62; white-space: nowrap; line-height: 1; font-family: "Noto Sans SC", "Microsoft YaHei", SimHei, sans-serif; }
.pdf-watermark-dialog__settings fieldset { display: grid; gap: 6px; min-width: 0; margin: 0 0 9px; padding: 7px; border: 1px solid var(--office-line); border-radius: 6px; }
.pdf-watermark-dialog__settings label { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
.pdf-watermark-dialog__row { display: flex; flex-wrap: wrap; gap: 6px 10px; }
.pdf-watermark-dialog__settings input[type="text"], .pdf-watermark-dialog__settings input[type="range"] { width: 100%; }
.pdf-watermark-dialog input:not([type="radio"],[type="range"]), .pdf-watermark-dialog select {
    min-width: 0; box-sizing: border-box; padding: 4px; border: 1px solid var(--office-line);
    border-radius: 6px; color: var(--office-ink); background: var(--office-surface);
}
.pdf-watermark-dialog__muted { color: var(--office-muted); }
.pdf-watermark-dialog__actions { margin-top: 12px; }
@media (max-width: 650px) {
    :global(.pdf-watermark-dialog.el-dialog) { margin-block: 12px; }
    .pdf-watermark-dialog__layout { grid-template-columns: minmax(0, 1fr); }
    .pdf-watermark-dialog__sheet img { max-height: 27dvh; }
}
</style>
