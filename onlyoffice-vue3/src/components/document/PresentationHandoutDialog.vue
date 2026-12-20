<template>
    <ElDialog v-model="visible" title="导出幻灯片讲义" width="min(640px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="close">
        <form v-if="file" ref="form" class="document-dialog__stack handout-form" @submit.prevent="generate()">
            <p class="handout-name">{{ file.name }}</p>
            <fieldset :disabled="busy" class="handout-layout">
                <legend>讲义版式</legend>
                <label>
                    <input v-model="layout" type="radio" value="notes">
                    <span><strong>幻灯片与备注</strong><small>一张画面配一份讲稿，长备注自动续页</small></span>
                </label>
                <label>
                    <input v-model="layout" type="radio" value="outline">
                    <span><strong>文字提纲</strong><small>按幻灯片整理标题和文本，PDF 附源页书签</small></span>
                </label>
                <label v-for="option in presentationHandoutLayouts" :key="option.value">
                    <input v-model="layout" type="radio" :value="option.value">
                    <span><strong>每页 {{ option.count }} 张幻灯片</strong><small>{{ option.description }}</small></span>
                </label>
            </fieldset>
            <div class="handout-fields">
                <label>纸张
                    <select v-model="paper" :disabled="busy">
                        <option v-for="option in presentationHandoutPapers" :key="option.value" :value="option.value">
                            {{ option.label }}
                        </option>
                    </select>
                </label>
                <template v-if="paper === 'custom'">
                    <label>短边（mm）
                        <input v-model.number="shortEdgeMm" type="number" :min="handoutPaperMinMm" :max="handoutPaperMaxMm"
                            step="any" inputmode="decimal" :disabled="busy" required>
                    </label>
                    <label>长边（mm）
                        <input v-model.number="longEdgeMm" type="number" :min="handoutPaperMinMm" :max="handoutPaperMaxMm"
                            step="any" inputmode="decimal" :disabled="busy" required>
                    </label>
                </template>
                <label>方向
                    <select v-model="orientation" :disabled="busy">
                        <option value="portrait">纵向</option>
                        <option value="landscape">横向</option>
                    </select>
                </label>
                <label v-if="supportsHandoutSlideOrder(layout)">排列顺序
                    <select v-model="slideOrder" :disabled="busy">
                        <option value="row">按行（先横后竖）</option>
                        <option value="column">按列（先竖后横）</option>
                    </select>
                </label>
                <label>页边距
                    <select v-model="margins" :disabled="busy">
                        <option value="standard">标准</option>
                        <option value="narrow">窄</option>
                    </select>
                </label>
                <label v-if="!inspectionSelection && !customPages">开始页<input v-model.number="first" type="number" inputmode="numeric" min="1" step="1" :disabled="busy" placeholder="第一页"></label>
                <label v-if="!inspectionSelection && !customPages">结束页<input v-model.number="last" type="number" inputmode="numeric" min="1" step="1" :disabled="busy" placeholder="最后一页"></label>
            </div>
            <p v-if="inspectionSelection" class="form-help handout-name">
                检查清单 · {{ inspectionSelection.pages.length }} 张 · 原稿第 {{ compactPdfPageRange(inspectionSelection.pages) }} 张
                <span v-if="hidden"> · 含隐藏页</span>
            </p>
            <template v-else>
                <label class="handout-hidden"><input v-model="customPages" type="checkbox" :disabled="busy"> 指定不连续页</label>
                <label v-if="customPages" class="handout-pages">指定页码
                    <input v-model="pageRange" type="text" :maxlength="pdfPageRangeLimit" :disabled="busy" placeholder="例如 1,3,5-7">
                    <small class="form-help">用逗号分隔页码或页段，按原稿顺序去重导出。</small>
                </label>
                <p v-else class="form-help">范围按原始幻灯片编号填写，留空时从第一页或到最后一页。</p>
                <label class="handout-hidden"><input v-model="hidden" type="checkbox" :disabled="busy"> 包含隐藏幻灯片</label>
            </template>
            <details class="handout-details">
                <summary>页眉、页脚与成品页码</summary>
                <div class="handout-details__fields">
                    <label class="handout-pages">页眉
                        <input v-model="headerText" :disabled="busy" :maxlength="handoutMarginTextLimit" placeholder="例如：季度复盘">
                    </label>
                    <label class="handout-pages">页脚
                        <input v-model="footerText" :disabled="busy" :maxlength="handoutMarginTextLimit" placeholder="例如：讨论稿 · V2">
                    </label>
                    <label class="handout-hidden"><input v-model="showPageNumbers" type="checkbox" :disabled="busy"> 显示成品页码</label>
                    <template v-if="layout !== 'outline'">
                        <label class="handout-hidden"><input v-model="showSlideFrames" type="checkbox" :disabled="busy"> 显示画面边框</label>
                        <label class="handout-hidden"><input v-model="showSlideNumbers" type="checkbox" :disabled="busy"> 显示原稿页码</label>
                    </template>
                </div>
            </details>
            <p v-if="wordAvailable" class="form-help">
                {{ layout === 'notes' ? 'Word 讲义中，幻灯片画面以图片插入，讲稿文字可编辑。' : 'Word 文字提纲只包含可编辑的标题和正文文字。' }}
                <span v-if="paper === 'custom'">Word 纸张每边最大 {{ wordPaperMaxMm }} 毫米。</span>
            </p>
            <p v-if="busy" class="form-help" role="status">正在从已保存的演示文稿生成讲义…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div v-if="result" class="handout-result">
                <strong role="status">{{ result.status }} · {{ result.count }} {{ result.output === 'pdf' ? '页' : '张幻灯片' }}</strong>
                <a v-if="result.output === 'pdf'" class="document-dialog__link" :href="result.url" target="_blank" rel="noopener">预览 PDF</a>
                <a class="document-dialog__link" :href="result.url" :download="result.name">{{ result.downloadLabel }}</a>
                <p v-if="result.missing" class="form-help">{{ result.missing }} 处字体缺字以 Unicode 编号显示。</p>
            </div>
            <div class="document-dialog__footer">
                <ElButton v-if="busy" @click="cancel">取消等待</ElButton>
                <ElButton v-else @click="visible = false">关闭</ElButton>
                <ElButton v-if="layout === 'outline'" native-type="button" :disabled="busy" :loading="activeOutput === 'markdown'"
                    @click="generate('markdown')">生成 Markdown</ElButton>
                <ElButton v-if="wordAvailable" native-type="button" :disabled="busy" :loading="activeOutput === 'docx'"
                    @click="generate('docx')">生成 Word 讲义</ElButton>
                <ElButton type="primary" native-type="submit" :loading="activeOutput === 'pdf'" :disabled="busy">生成 PDF 讲义</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName } from '@/utils/comparisonExportFiles.js';
import { compactPdfPageRange, expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';

import { handoutCustomPaperFields, handoutMarginTextLimit, handoutPaperMaxMm, handoutPaperMinMm, presentationHandoutLayouts, presentationHandoutPapers,
    supportsHandoutSlideOrder } from '@/utils/presentationHandoutLayouts.js';

/**
 * 按当前讲义设置生成 PDF、Word 或 Markdown，设置变化或关闭时释放下载地址。
 * @author WangYunL
 * @date 2026-12-19
 */
const form = ref(null);
const visible = ref(false);
const file = shallowRef(null);
const inspectionSelection = shallowRef(null);
const layout = ref('notes');
const wordAvailable = computed(() => layout.value === 'notes' || layout.value === 'outline');
const wordPaperMaxMm = 558.8;
const formats = {
    pdf: {
        mediaType: 'application/pdf', countHeader: 'X-Office-Handout-Pages',
        status: '讲义已生成', downloadLabel: '下载讲义 PDF', suffix: '-讲义.pdf', error: '未取得完整的讲义 PDF。'
    },
    markdown: {
        mediaType: 'text/markdown', countHeader: 'X-Office-Outline-Slides',
        status: '文字提纲已生成', downloadLabel: '下载 Markdown', suffix: '-文字提纲.md', error: '未取得完整的 Markdown 提纲。'
    },
    docx: {
        mediaType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        countHeader: 'X-Office-Handout-Slides', status: 'Word 讲义已生成', downloadLabel: '下载 Word 讲义', error: '未取得完整的 Word 讲义。'
    }
};
const paper = ref('a4');
const shortEdgeMm = ref(210);
const longEdgeMm = ref(297);
// 纸型和方向独立选择，重新打开时使用原纵向默认。@author WangYunL
const orientation = ref('portrait');
const slideOrder = ref('row');
const margins = ref('standard');
const first = ref('');
const last = ref('');
// 连续范围与指定页分别保留输入，只发送当前模式的页码。@author WangYunL
const customPages = ref(false);
const pageRange = ref('');
const maxHandoutSlides = 160;
const hidden = ref(false);
// 页眉、页脚和页码设置仅用于本次导出，重新打开时恢复默认。@author WangYunL @date 2026-12-19
const headerText = ref('');
const footerText = ref('');
const showPageNumbers = ref(true);
const showSlideFrames = ref(true);
const showSlideNumbers = ref(true);
const activeOutput = ref('');
const busy = computed(() => Boolean(activeOutput.value));
const error = ref('');
const result = shallowRef(null);
let operation;

/**
 * 打开讲义导出面板，重置先前的设置和成品。
 * @param {object} source 文件库中的演示文稿。
 * @param {object|null} selection 放映前检查传入的原页号、版本及隐藏页选项，可留空。
 * @returns {void} 显示普通讲义或问题页清单的导出选项。
 * @author WangYunL
 * @date 2026-12-19
 */
function show(source, selection = null) {
    close();
    file.value = source;
    inspectionSelection.value = selection;
    layout.value = selection ? 'twoSlides' : 'notes';
    paper.value = 'a4';
    shortEdgeMm.value = 210;
    longEdgeMm.value = 297;
    orientation.value = 'portrait';
    slideOrder.value = 'row';
    margins.value = 'standard';
    first.value = '';
    last.value = '';
    customPages.value = false;
    pageRange.value = '';
    hidden.value = Boolean(selection?.includeHidden);
    headerText.value = '';
    footerText.value = '';
    showPageNumbers.value = true;
    showSlideFrames.value = true;
    showSlideNumbers.value = true;
    visible.value = true;
}

/**
 * 释放上一次生成的临时附件。
 * @returns {void} 清空当前预览和下载入口。
 * @author WangYunL
 * @date 2026-12-19
 */
function clearResult() {
    if (result.value) URL.revokeObjectURL(result.value.url);
    result.value = null;
}

/**
 * 中止当前请求，允许用户重新选择导出格式。
 * @returns {void} 重置等待状态。
 * @author WangYunL
 * @date 2026-12-19
 */
function cancel() {
    operation?.abort();
    operation = undefined;
    activeOutput.value = '';
}

/**
 * 关闭面板或修改选项时作废先前的导出。
 * @returns {void} 取消旧请求并释放附件地址和提示。
 * @author WangYunL
 * @date 2026-12-19
 */
function close() {
    cancel();
    clearResult();
    error.value = '';
}

/**
 * 共用原稿页段或检查版本生成附件，依据格式分别校验响应类型和数量。
 * @param {'pdf'|'markdown'|'docx'} output 输出格式，表单默认提交 PDF。
 * @returns {Promise<void>} 成功时显示本次附件，失败时显示可重试的提示。
 * @author WangYunL
 * @date 2026-12-19
 */
async function generate(output = 'pdf') {
    if (busy.value || !file.value || !form.value?.reportValidity()) return;
    if (output === 'docx' && !wordAvailable.value) return;
    clearResult();
    error.value = '';
    if (!customPages.value && first.value && last.value && first.value > last.value) {
        error.value = '结束页应大于或等于开始页。';
        return;
    }
    const current = new AbortController();
    operation = current;
    activeOutput.value = output;
    try {
        const selection = requestPages();
        const customPaper = handoutCustomPaperFields(paper.value, shortEdgeMm.value, longEdgeMm.value);
        if (output === 'docx' && customPaper.longEdgeMm > wordPaperMaxMm) {
            throw new Error(`Word 讲义的自定义纸张边长不能超过 ${wordPaperMaxMm} 毫米。`);
        }
        const endpoint = 'onlyoffice/conversion/' + encode(file.value.id) + '/presentation-handout';
        const { blob, headers } = await request(endpoint + (output === 'pdf' ? '' : '?output=' + output), {
            method: 'POST', json: { layout: layout.value, paper: paper.value, orientation: orientation.value, margins: margins.value,
                slideOrder: supportsHandoutSlideOrder(layout.value) ? slideOrder.value : 'row',
                includeHidden: hidden.value, headerText: headerText.value, footerText: footerText.value,
                showPageNumbers: showPageNumbers.value, showSlideFrames: showSlideFrames.value,
                showSlideNumbers: showSlideNumbers.value, ...customPaper, ...selection },
            binary: true, includeHeaders: true, signal: current.signal
        });
        current.signal.throwIfAborted();
        const format = formats[output];
        const count = Number(headers.get(format.countHeader));
        if (!blob.size || blob.type.split(';')[0] !== format.mediaType || !Number.isSafeInteger(count) || count < 1) {
            throw new Error(format.error);
        }
        const suffix = format.suffix ?? (layout.value === 'notes' ? '-备注讲义.docx' : '-文字提纲.docx');
        result.value = {
            url: URL.createObjectURL(blob), output, count, status: format.status, downloadLabel: format.downloadLabel,
            missing: output === 'pdf' ? Number(headers.get('X-Office-Handout-Missing-Glyphs')) || 0 : 0,
            name: comparisonExportName(file.value.name, suffix)
        };
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法导出演示讲义。');
    } finally {
        if (operation === current) {
            operation = undefined;
            activeOutput.value = '';
        }
    }
}

/**
 * 从检查清单或手工选页生成请求范围，实际页数由后端校验。
 * @returns {object} 原页号和检查版本、连续起止页或去重后的指定页号。
 * @throws {Error} 指定页段语法无效或超出页数限制。
 * @author WangYunL
 * @date 2026-12-19
 */
function requestPages() {
    // 问题页使用原清单的确切页号和版本，普通讲义继续使用表单选择。@author WangYunL
    if (inspectionSelection.value) {
        return { pages: inspectionSelection.value.pages, expectedRevision: inspectionSelection.value.revision };
    }
    if (!customPages.value) return { first: first.value || null, last: last.value || null };
    const range = readPdfPageRanges(pageRange.value.replace(/[–—]/g, '-'), maxHandoutSlides);
    if (range.error) throw new Error(range.error);
    return { pages: [...new Set(expandPdfPageRanges(range.ordered))] };
}

watch([layout, paper, shortEdgeMm, longEdgeMm, orientation, slideOrder, margins, first, last, customPages, pageRange, hidden, headerText, footerText,
    showPageNumbers, showSlideFrames, showSlideNumbers], close, { flush: 'sync' });
onBeforeUnmount(close);
defineExpose({ show });
</script>

<style scoped>
.handout-name { font-weight: 650; margin: 0; overflow-wrap: anywhere; }
.handout-layout { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin: 0; padding: 0; min-width: 0; border: 0; }
.handout-layout legend { margin-bottom: 6px; }
.handout-layout label { display: flex; gap: 8px; align-items: start; padding: 10px; border: 1px solid var(--office-line); border-radius: 8px; }
.handout-layout input { margin-top: 3px; }
.handout-layout small { display: block; margin-top: 4px; color: var(--office-muted); }
.handout-fields { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.handout-fields label, .handout-pages { display: grid; gap: 5px; min-width: 0; }
.handout-fields input, .handout-fields select, .handout-pages input { box-sizing: border-box; min-width: 0; width: 100%; background: var(--office-surface); color: inherit; border: 1px solid var(--office-line); border-radius: 6px; padding: 6px; }
.handout-hidden { display: flex; align-items: center; gap: 8px; }
.handout-details { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px 10px; }
.handout-details summary { cursor: pointer; }
.handout-details__fields { display: grid; gap: 8px; margin-top: 8px; }
.handout-form p { margin: 0; }
.handout-form .document-dialog__footer { min-width: 0; flex-wrap: wrap; }
.handout-result { display: flex; flex-wrap: wrap; gap: 8px 15px; align-items: center; padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.handout-result p { width: 100%; }
@media (max-width: 490px) {
    .handout-layout { grid-template-columns: minmax(0, 1fr); }
    .handout-fields { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
