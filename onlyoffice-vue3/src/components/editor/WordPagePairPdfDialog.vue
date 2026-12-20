<template>
    <ElDialog v-model="visible" title="批量导出 Word 页对 PDF"
        :width="artifact ? 'min(1140px, calc(100% - 28px))' : 'min(540px, calc(100% - 28px))'"
        class="document-dialog" append-to-body destroy-on-close
        :show-close="!locating" :close-on-click-modal="!locating" :close-on-press-escape="!locating" @close="stop">
        <form v-if="!artifact" class="document-dialog__stack" @submit.prevent="generate(false)">
            <p>每组占一张纸，按输入顺序配对，最多 {{ wordPdfPagePairLimit }} 组。输入短横线（-）表示该侧无对应页。</p>
            <div class="word-page-pdf-settings">
                <label for="word-pdf-paper">纸型
                    <select id="word-pdf-paper" v-model="paper" :disabled="busy">
                        <option value="A4">A4</option>
                        <option value="A3">A3</option>
                    </select>
                </label>
                <label for="word-pdf-layout">纸面排版
                    <select id="word-pdf-layout" v-model="layout" :disabled="busy">
                        <option value="SIDE_BY_SIDE">横向 · 左右并排</option>
                        <option value="TOP_BOTTOM">纵向 · 上下排列</option>
                    </select>
                </label>
            </div>
            <label for="word-pdf-original-pages">原稿页码</label>
            <ElInput id="word-pdf-original-pages" v-model="original" maxlength="500" placeholder="例如 1, 3-5" :disabled="busy" />
            <label for="word-pdf-revised-pages">新版页码</label>
            <ElInput id="word-pdf-revised-pages" v-model="revised" maxlength="500" placeholder="例如 2, 4-6" :disabled="busy" />
            <p v-if="pairs.length" role="status">
                共 {{ pairs.length }} 组 · 首组 {{ pairs[0].originalPage ?? '无对应页' }} → {{ pairs[0].revisedPage ?? '无对应页' }}
            </p>
            <p v-else-if="original && revised" class="form-help">两侧须有相同数量的有效项，且每组至少一侧有页码。</p>
            <details v-if="pairs.length" :open="expandList" class="word-page-pdf-pairs">
                <summary>核对页对清单</summary>
                <div class="word-page-pdf-pairs__scroll">
                    <table aria-label="待导出页对">
                        <thead><tr><th scope="col">组</th><th scope="col">原稿</th><th scope="col">新版</th><th scope="col">操作</th></tr></thead>
                        <tbody>
                            <tr v-for="(pair, index) in pairs" :key="index">
                                <th scope="row">{{ index + 1 }}</th>
                                <td>{{ pair.originalPage ?? '无对应页' }}</td>
                                <td>{{ pair.revisedPage ?? '无对应页' }}</td>
                                <td>
                                    <div class="word-page-pdf-pairs__actions">
                                        <ElButton link native-type="button" :disabled="busy"
                                            :aria-label="'定位第 ' + (index + 1) + ' 组'" @click="locatePair(pair)">定位</ElButton>
                                        <ElButton link native-type="button" :disabled="busy || index === 0"
                                            :aria-label="'上移第 ' + (index + 1) + ' 组'" @click="movePair(index, -1)">上移</ElButton>
                                        <ElButton link native-type="button" :disabled="busy || index === pairs.length - 1"
                                            :aria-label="'下移第 ' + (index + 1) + ' 组'" @click="movePair(index, 1)">下移</ElButton>
                                        <ElButton link native-type="button" :disabled="busy"
                                            :aria-label="'移除第 ' + (index + 1) + ' 组'" @click="removePair(index)">移除</ElButton>
                                    </div>
                                </td>
                            </tr>
                        </tbody>
                    </table>
                </div>
            </details>
            <p v-if="locating" role="status">正在定位到 Word 页对…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="locating" @click="visible = false">{{ working ? '取消导出' : '关闭' }}</ElButton>
                <ElButton native-type="button" :disabled="busy || !canSaveCollection" @click="saveCollection">保存清单并关闭</ElButton>
                <ElButton native-type="button" :disabled="busy || !pairs.length" @click="generate(true)">预览 PDF</ElButton>
                <ElButton type="primary" native-type="submit" :loading="working" :disabled="locating || !pairs.length">下载 PDF</ElButton>
            </div>
        </form>
        <template v-else>
            <p class="form-help">{{ paper }} · {{ layout === 'TOP_BOTTOM' ? '纵向，上下排列' : '横向，左右并排' }}</p>
            <div class="word-page-pdf-preview">
                <PortablePdfPreview :url="artifact.url" />
            </div>
            <div class="document-dialog__footer">
                <ElButton @click="clearPreview">返回页码设置</ElButton>
                <ElButton type="primary" @click="savePreview">下载预览 PDF</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { message, request } from '@/api/http.js';
import { attachmentName, saveDownload } from '@/utils/attachmentDownload.js';
import { parseWordPdfPageList, wordPdfPagePairLimit } from '@/utils/wordComparisonPages.js';

/** 按键入的顺序配对页码，复用当前快照的导出和定位。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const emit = defineEmits(['save-collection']);
const visible = ref(false);
const original = ref('');
const revised = ref('');
const paper = ref('A4');
/** 排版随本次预览和定位草稿保留，新的导出仍默认横向。@author WangYunL */
const layout = ref('SIDE_BY_SIDE');
const working = ref(false);
const locating = shallowRef(null);
const busy = computed(() => working.value || Boolean(locating.value));
const error = ref('');
const PortablePdfPreview = defineAsyncComponent(() => import('@/components/document/PortablePdfPreview.vue'));
const artifact = shallowRef(null);
const hasCollection = ref(false);
const expandList = ref(false);
const pairs = computed(() => {
    const left = parseWordPdfPageList(original.value);
    const right = parseWordPdfPageList(revised.value);
    return left && right && left.length === right.length && left.every((page, index) => page !== null || right[index] !== null)
        ? left.map((page, index) => ({ originalPage: page, revisedPage: right[index] })) : [];
});
const canSaveCollection = computed(() => pairs.value.length > 0
    || (hasCollection.value && !original.value.trim() && !revised.value.trim()));
let snapshot;
let view;
let operation;
let collection;
let resumeAfterLocate = false;

function stop() {
    operation?.abort();
    operation = null;
    working.value = false;
    locating.value = null;
    clearPreview();
}

function clearPreview() {
    if (artifact.value) URL.revokeObjectURL(artifact.value.url);
    artifact.value = null;
}

/** 已收集的页对会回填到窗口，显式保存才更新工作台清单。@author WangYunL */
function show(source, mode, rows) {
    stop();
    const resume = resumeAfterLocate && source === snapshot && mode === view && rows === collection;
    resumeAfterLocate = false;
    snapshot = source;
    view = mode;
    collection = rows;
    hasCollection.value = rows.length > 0;
    expandList.value = resume || hasCollection.value;
    if (!resume) {
        updatePairLists(rows);
        paper.value = 'A4';
        layout.value = 'SIDE_BY_SIDE';
    }
    visible.value = true;
}

function dismiss() {
    resumeAfterLocate = false;
    visible.value = false;
    stop();
}

/** 保存是显式操作，清空两栏后保存可清除本视图清单。@author WangYunL */
function saveCollection() {
    if (busy.value || !canSaveCollection.value) return;
    emit('save-collection', { source: snapshot, view, rows: pairs.value });
    visible.value = false;
}

/** 编辑的是整组页对，同时回填两侧页码，确保列表和实际提交顺序一致。@author WangYunL */
function updatePairLists(rows) {
    original.value = rows.map(pair => pair.originalPage ?? '-').join(', ');
    revised.value = rows.map(pair => pair.revisedPage ?? '-').join(', ');
    error.value = '';
}

function movePair(index, direction) {
    const target = index + direction;
    if (busy.value || target < 0 || target >= pairs.value.length) return;
    const rows = [...pairs.value];
    const [pair] = rows.splice(index, 1);
    rows.splice(target, 0, pair);
    updatePairLists(rows);
}

function removePair(index) {
    if (!busy.value) updatePairLists(pairs.value.filter((_, position) => index !== position));
}

/** 跳转成功后返回画布，重新打开同一清单时恢复本次页码和纸型。@author WangYunL */
async function locatePair(pair) {
    if (busy.value) return;
    const current = { source: snapshot, view, pair };
    locating.value = current;
    error.value = '';
    const fallback = '未能定位页对，请确认文档已打开且页码在当前范围内。';
    try {
        const moved = await props.locate(current);
        if (locating.value !== current) return;
        if (moved) {
            resumeAfterLocate = true;
            visible.value = false;
        } else {
            error.value = fallback;
        }
    } catch (failure) {
        if (locating.value === current) error.value = message(failure, fallback);
    } finally {
        if (locating.value === current) locating.value = null;
    }
}

/** 预览和下载使用同一个已生成的附件，避免预览后重复转换。@author WangYunL */
async function generate(preview) {
    if (busy.value || !pairs.value.length) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    error.value = '';
    try {
        const { blob, headers } = await request('onlyoffice/compare/page-pair-pdf', {
            method: 'POST', json: { ...snapshot, view, paper: paper.value, layout: layout.value, pagePairs: pairs.value },
            signal: current.signal, binary: true, includeHeaders: true
        });
        if (current.signal.aborted) return;
        const name = attachmentName(headers, 'Word页对.pdf');
        if (preview) {
            artifact.value = { blob, name, url: URL.createObjectURL(blob) };
        } else {
            saveDownload(blob, name);
            visible.value = false;
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法导出 Word 页对 PDF。');
    } finally {
        if (operation === current) working.value = false;
    }
}

function savePreview() {
    if (artifact.value) saveDownload(artifact.value.blob, artifact.value.name);
}

onBeforeUnmount(stop);
defineExpose({ show, dismiss });
</script>

<style scoped>
/* 预览共用 PDF 阅读器，保持独立滚动区域。@author WangYunL */
.word-page-pdf-preview { height: min(67dvh, 760px); min-height: 240px; }
.word-page-pdf-preview :deep(.portable-pdf) { height: 100%; }
.word-page-pdf-settings { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 130px), 1fr)); gap: 8px; }
.word-page-pdf-settings label { display: grid; gap: 4px; min-width: 0; }
.word-page-pdf-settings select { width: 100%; min-height: 32px; padding: 4px 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px; }
.word-page-pdf-pairs summary { cursor: pointer; }
.word-page-pdf-pairs__scroll { max-height: min(31dvh, 300px); overflow: auto; margin-block-start: 6px; }
.word-page-pdf-pairs table { width: 100%; border-collapse: collapse; font-size: 13px; }
.word-page-pdf-pairs :is(td, th) { border-block-end: 1px solid var(--office-line); padding: 4px 6px; text-align: start; }
.word-page-pdf-pairs thead { position: sticky; top: 0; background: var(--office-surface); }
.word-page-pdf-pairs__actions { display: flex; flex-wrap: wrap; gap: 2px 8px; }
.word-page-pdf-pairs__actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
.document-dialog__footer { flex-wrap: wrap; gap: 8px; }
.document-dialog__footer :deep(.el-button + .el-button) { margin-inline-start: 0; }
</style>
