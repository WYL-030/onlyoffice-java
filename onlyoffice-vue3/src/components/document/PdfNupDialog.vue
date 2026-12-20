<template>
    <ElDialog v-model="visible" title="PDF 多页合版" class="document-dialog pdf-nup-dialog"
        width="min(880px, calc(100% - 24px))" append-to-body destroy-on-close>
        <form @submit.prevent="download">
            <div class="pdf-nup-dialog__layout">
                <div class="pdf-nup-dialog__options">
                    <fieldset :disabled="saving">
                        <legend>打印版式</legend>
                        <label>排版方式
                            <select v-model="layout">
                                <option value="grid">顺序排版</option>
                                <option value="booklet">双面册子</option>
                            </select>
                        </label>
                        <label v-if="!booklet">单张纸布局
                            <select v-model.number="perSheet">
                                <option v-for="count in layouts" :key="count" :value="count">{{ count }} 页／张</option>
                            </select>
                        </label>
                        <label>纸张
                            <select v-model="paper">
                                <option value="a4">A4</option>
                                <option value="letter">Letter</option>
                            </select>
                        </label>
                        <label v-if="!booklet">方向
                            <select v-model="orientation">
                                <option value="landscape">横向</option>
                                <option value="portrait">纵向</option>
                            </select>
                        </label>
                        <label v-else>装订方向
                            <select v-model="binding">
                                <option value="left">左侧装订</option>
                                <option value="right">右侧装订</option>
                            </select>
                        </label>
                        <label v-if="booklet">分帖
                            <select v-model.number="signatureSheets" aria-label="册子分帖张数">
                                <option :value="0">整册一帖</option>
                                <option v-for="sheets in signatureOptions" :key="sheets" :value="sheets">每帖 {{ sheets }} 张纸</option>
                            </select>
                        </label>
                        <label class="pdf-nup-dialog__choice">
                            <input v-model="borders" type="checkbox" />打印网格边框
                        </label>
                    </fieldset>
                    <fieldset :disabled="saving">
                        <legend>来源页码</legend>
                        <label class="pdf-nup-dialog__choice">
                            <input v-model="scope" type="radio" value="all" />全部 {{ pageCount }} 页
                        </label>
                        <label class="pdf-nup-dialog__choice">
                            <input v-model="scope" type="radio" value="range" />指定页码
                        </label>
                        <template v-if="scope === 'range'">
                            <input v-model.trim="range" type="text" :maxlength="pdfPageRangeLimit"
                                aria-label="合版页码" aria-describedby="pdf-nup-order" placeholder="例如 5-3,1,1 或 1-9/2" />
                            <small id="pdf-nup-order">按输入顺序排页。1-9/2 取 1、3、5、7、9，也可倒序或重复。</small>
                        </template>
                    </fieldset>
                    <p v-if="plan.error" class="document-dialog__error" role="alert">{{ plan.error }}</p>
                    <p v-else aria-live="polite">{{ plan.count }} 个源页位置 · {{ paperCount }} 张打印纸<span v-if="signatureCount > 1">
                        · {{ signatureCount }} 帖</span><span v-if="blankSlots"> · 补 {{ blankSlots }} 个空白页位</span></p>
                    <p v-if="booklet" class="pdf-nup-dialog__muted">打印时选择横向、双面短边翻转、实际大小。{{ signatureCount > 1
                        ? '成品书签标出各帖的起始面。每帖分别叠放对折，再按帖序装订。' : '按顺序叠放纸张后，从中间对折。' }}</p>
                </div>
                <section class="pdf-nup-dialog__preview" aria-label="合版样张" :aria-busy="loading">
                    <div class="pdf-nup-dialog__navigation">
                        <button type="button" :disabled="face <= 1" @click="requestedFace = face - 1">{{ booklet ? '上一面' : '上一张' }}</button>
                        <span aria-live="polite">{{ previewLabel }}</span>
                        <button type="button" :disabled="face >= faceCount" @click="requestedFace = face + 1">{{ booklet ? '下一面' : '下一张' }}</button>
                    </div>
                    <div v-if="faceCount" class="pdf-nup-dialog__paper" :class="{ 'pdf-nup-dialog__paper--fold': booklet }" :style="paperStyle">
                        <div class="pdf-nup-dialog__grid" :class="{ bordered: borders }" :style="gridStyle">
                            <div v-for="index in slotsPerFace" :key="index" class="pdf-nup-dialog__cell"
                                :class="{ occupied: samplePages[index - 1] != null }">
                                <img v-if="images[index - 1]" :src="images[index - 1]" :alt="`来源第 ${samplePages[index - 1]} 页`" />
                                <span v-if="samplePages[index - 1] != null" class="pdf-nup-dialog__page-label" aria-hidden="true">
                                    {{ samplePages[index - 1] }}
                                </span>
                                <span v-else-if="booklet" class="pdf-nup-dialog__blank">折页补白</span>
                            </div>
                        </div>
                    </div>
                    <p v-if="loading" role="status">正在绘制样张…</p>
                    <p v-if="previewError" class="document-dialog__error" role="alert">{{ previewError }}</p>
                </section>
            </div>
            <p class="pdf-nup-dialog__muted">成品保留原有文字和矢量图形，可见静态表单将固化到纸面。批注、链接和书签可在原件中使用。</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="close">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!faceCount">{{ booklet ? '下载册子 PDF' : '下载合版 PDF' }}</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';

/** 预览每张纸实际使用的源页，下载时提交同一份有序合版配置。@author WangYunL */
const props = defineProps({ copySource: Object });
const layouts = [2, 4, 6, 9];
const signatureOptions = [2, 4, 8, 12];
const portraitColumns = { 2: 1, 4: 2, 6: 2, 9: 3 };
const paperPoints = { a4: [210 * 72 / 25.4, 297 * 72 / 25.4], letter: [612, 792] };
const rangePageLimit = 300;
const visible = ref(false);
const pageCount = ref(0);
const perSheet = ref(2);
const layout = ref('grid');
const binding = ref('left');
const signatureSheets = ref(0);
const paper = ref('a4');
const orientation = ref('landscape');
const borders = ref(false);
const scope = ref('all');
const range = ref('');
const requestedFace = ref(1);
const images = shallowRef([]);
const loading = ref(false);
const saving = ref(false);
const previewError = ref('');
const error = ref('');
const notice = ref('');
let pdfDocument;
let preview;
let transfer;

const plan = computed(() => {
    if (scope.value === 'all') return { count: pageCount.value, value: 'all' };
    // 样张与下载使用同一有向间隔，保留重复页。@author WangYunL
    const result = readPdfPageRanges(range.value, pageCount.value, true);
    if (result.error) return { count: 0, error: result.error };
    if (result.count > rangePageLimit) return { count: 0, error: `指定范围最多选择 ${rangePageLimit} 页。` };
    return { count: result.count, value: range.value, pages: expandPdfPageRanges(result.ordered) };
});
const booklet = computed(() => layout.value === 'booklet');
const slotsPerFace = computed(() => booklet.value ? 2 : perSheet.value);
const paperOrientation = computed(() => booklet.value ? 'landscape' : orientation.value);
const paperCount = computed(() => Math.ceil(plan.value.count / (booklet.value ? 4 : perSheet.value)));
const blankSlots = computed(() => booklet.value ? paperCount.value * 4 - plan.value.count : 0);
const faceCount = computed(() => paperCount.value * (booklet.value ? 2 : 1));
const signatureFaces = computed(() => signatureSheets.value ? signatureSheets.value * 2 : faceCount.value);
const signatureCount = computed(() => booklet.value && signatureFaces.value ? Math.ceil(faceCount.value / signatureFaces.value) : 0);
const face = computed(() => Math.min(requestedFace.value, faceCount.value || 1));
const signatureStart = computed(() => signatureFaces.value ? Math.floor((face.value - 1) / signatureFaces.value) * signatureFaces.value : 0);
const previewLabel = computed(() => {
    if (!paperCount.value) return '合版样张';
    if (!booklet.value) return `第 ${face.value} / ${paperCount.value} 张`;
    const side = face.value % 2 === 1 ? '正面' : '反面';
    const prefix = signatureCount.value > 1 ? `第 ${signatureStart.value / signatureFaces.value + 1} / ${signatureCount.value} 帖 · ` : '';
    return prefix + `第 ${Math.ceil(face.value / 2)} / ${paperCount.value} 张 · ${side}`;
});

/** 用每帖补齐后的首尾页排列正反面，空白保留在对应格位。@author WangYunL */
const samplePages = computed(() => {
    if (!faceCount.value) return [];
    if (booklet.value) {
        const start = signatureStart.value;
        const near = face.value - 1 - start;
        const faces = Math.min(signatureFaces.value, faceCount.value - start);
        const far = faces * 2 - 1 - near;
        const leftFirst = near % 2 === (binding.value === 'left' ? 1 : 0);
        const slots = leftFirst ? [near, far] : [far, near];
        return slots.map(index => {
            const position = start * 2 + index;
            return position < plan.value.count ? (plan.value.pages?.[position] ?? position + 1) : null;
        });
    }
    const start = (face.value - 1) * perSheet.value;
    const length = Math.min(perSheet.value, plan.value.count - start);
    return plan.value.pages?.slice(start, start + length) ?? Array.from({ length }, (_, offset) => start + offset + 1);
});
const paperStyle = computed(() => {
    const [shortSide, longSide] = paperPoints[paper.value];
    const [width, height] = paperOrientation.value === 'portrait' ? [shortSide, longSide] : [longSide, shortSide];
    return {
        aspectRatio: `${width} / ${height}`, width: `min(100%, ${350 * width / height}px)`,
        '--paper-margin': `${2800 / width}%`, '--paper-gap': `${1000 / width}cqw`
    };
});
const gridStyle = computed(() => {
    const vertical = portraitColumns[slotsPerFace.value];
    const horizontal = slotsPerFace.value / vertical;
    const columns = paperOrientation.value === 'portrait' ? vertical : horizontal;
    return {
        gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
        gridTemplateRows: `repeat(${slotsPerFace.value / columns}, minmax(0, 1fr))`
    };
});

function release() {
    preview?.abort();
    transfer?.abort();
    preview = null;
    transfer = null;
    pdfDocument = null;
    images.value = [];
    loading.value = false;
    saving.value = false;
}

function show(pdf, page) {
    release();
    pdfDocument = pdf;
    pageCount.value = pdf.numPages;
    perSheet.value = 2;
    layout.value = 'grid';
    binding.value = 'left';
    signatureSheets.value = 0;
    paper.value = 'a4';
    orientation.value = 'landscape';
    borders.value = false;
    scope.value = 'all';
    range.value = String(page);
    requestedFace.value = 1;
    error.value = '';
    notice.value = '';
    visible.value = true;
}

/** 只为当前纸张绘制缩略图，切换范围或关闭立即取消旧任务。@author WangYunL */
async function loadSample() {
    preview?.abort();
    preview = null;
    images.value = [];
    previewError.value = '';
    loading.value = false;
    if (!visible.value || !samplePages.value.some(page => page !== null)) return;
    const current = new AbortController();
    const pdf = pdfDocument;
    const pages = samplePages.value;
    preview = current;
    loading.value = true;
    try {
        const thumbnails = new Map();
        const distinctPages = new Set(pages);
        distinctPages.delete(null);
        for (const page of distinctPages) {
            const image = await renderPdfPageThumbnail(pdf, page, 0, current.signal, { width: 300, height: 350 });
            thumbnails.set(page, image);
        }
        if (!current.signal.aborted) images.value = pages.map(page => thumbnails.get(page));
    } catch {
        if (!current.signal.aborted) previewError.value = '暂时无法绘制样张，可以直接下载合版 PDF。';
    } finally {
        if (preview === current) {
            preview = null;
            loading.value = false;
        }
    }
}

async function download() {
    const file = props.copySource;
    if (!file || saving.value || !faceCount.value) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        const filename = booklet.value ? 'PDF-册子.pdf' : 'PDF-合版.pdf';
        await downloadAttachment(`pdf-nup/${encode(file.id)}`, filename, current.signal, {
            method: 'POST', json: { sourceUpdatedAt: file.updatedAt, pages: plan.value.value, pagesPerSheet: slotsPerFace.value,
                paper: paper.value, orientation: paperOrientation.value, borders: borders.value, layout: layout.value, binding: binding.value,
                signatureSheets: booklet.value ? signatureSheets.value : 0 }
        });
        if (!current.signal.aborted) notice.value = booklet.value ? '已生成册子 PDF 并开始下载。' : '已生成合版 PDF 并开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法下载合版 PDF。');
    } finally {
        if (transfer === current) {
            transfer = null;
            saving.value = false;
        }
    }
}

function close() { visible.value = false; }

watch([plan, slotsPerFace, booklet, signatureSheets], () => { requestedFace.value = 1; });
watch([visible, samplePages], loadSample);
watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show, close });
</script>

<style scoped>
/* 样张网格和成品使用相同的纸张比例、页边距和间隙。@author WangYunL */
.pdf-nup-dialog__layout { display: grid; grid-template-columns: minmax(210px, 1fr) minmax(0, 2.15fr); gap: 16px; }
.pdf-nup-dialog__options fieldset { display: grid; gap: 8px; min-width: 0; margin: 0 0 12px; padding: 8px 10px 10px; border: 1px solid var(--office-line); border-radius: 8px; }
.pdf-nup-dialog__options label { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pdf-nup-dialog__options .pdf-nup-dialog__choice { justify-content: flex-start; }
.pdf-nup-dialog__options select, .pdf-nup-dialog__options input[type="text"], .pdf-nup-dialog__navigation button {
    min-width: 0; box-sizing: border-box; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink); padding: 5px 8px;
}
.pdf-nup-dialog__navigation button:disabled { opacity: .55; }
.pdf-nup-dialog__preview { min-width: 0; padding: 10px; text-align: center; border: 1px solid var(--office-line); border-radius: 8px; background: var(--office-table-head); }
.pdf-nup-dialog__navigation { display: flex; justify-content: center; align-items: center; gap: 10px; margin-bottom: 12px; }
.pdf-nup-dialog__paper { position: relative; margin: 0 auto; container-type: inline-size; background: #fff; box-shadow: 0 0 0 1px #cbd2de; }
/* 预览中的虚线用于指出对折位置。@author WangYunL */
.pdf-nup-dialog__paper--fold::after { content: ''; position: absolute; top: 0; bottom: 0; left: 50%; border-left: 1px dashed #8996ab; pointer-events: none; }
.pdf-nup-dialog__grid { position: absolute; inset: calc(var(--paper-gap) * 2.8) var(--paper-margin); display: grid; gap: var(--paper-gap); }
.pdf-nup-dialog__cell { position: relative; min-width: 0; min-height: 0; display: grid; }
.pdf-nup-dialog__grid.bordered .occupied { outline: 1px solid #a8a8a8; outline-offset: -1px; }
.pdf-nup-dialog__cell img { width: 100%; height: 100%; min-height: 0; object-fit: contain; }
.pdf-nup-dialog__page-label { position: absolute; left: 2px; top: 2px; background: #eef3ff; color: #234588; border-radius: 4px; padding: 1px 5px; font-size: 11px; line-height: 1.2; }
.pdf-nup-dialog__blank { align-self: center; color: #626e80; font-size: 12px; }
.pdf-nup-dialog__muted, .pdf-nup-dialog__options small { color: var(--office-muted); }
@media (max-width: 660px) {
    :global(.pdf-nup-dialog.el-dialog) { margin-block: 12px; }
    .pdf-nup-dialog__layout { grid-template-columns: minmax(0, 1fr); }
}
</style>
