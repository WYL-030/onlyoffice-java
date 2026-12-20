<template>
    <div class="blank-review" role="group" aria-label="空白页检查">
        <div class="blank-review__actions">
            <ElButton :disabled="!counts.size || !!progress" @click="run">检查空白页</ElButton>
            <ElButton v-if="progress" @click="stop('已停止检查。')">停止检查</ElButton>
        </div>
        <p v-if="progress" role="status">已检查 {{ progress.done }} / {{ progress.total }} 个已选源页</p>
        <p v-else-if="result && counts.size" role="status">疑似空白页 {{ candidates.length }} 个
            <span v-if="untested"> · 新选 {{ untested }} 页待检查</span>
            <span v-if="result.skipped"> · {{ result.skipped }} 个源页检查失败</span>
        </p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <fieldset v-if="candidates.length" class="blank-review__list">
            <legend>{{ groupLimit > 0 ? '勾选要移除或用作隔页的页面' : '勾选要移除的页' }}</legend>
            <ul>
                <li v-for="page in candidates" :key="page">
                    <label>
                        <input v-model="marked" type="checkbox" :value="page" />
                        第 {{ page }} 页<span v-if="counts.get(page) > 1"> ×{{ counts.get(page) }}</span>
                    </label>
                    <ElButton link :aria-label="`查看疑似空白的第 ${page} 页`" @click="emit('locate', page)">查看</ElButton>
                </li>
            </ul>
            <div class="blank-review__actions">
                <ElButton link :disabled="checkedPages.length === candidates.length" @click="marked = [...candidates]">勾选全部候选</ElButton>
                <ElButton :disabled="!removalCount" @click="remove">移除勾选项（{{ removalCount }}）</ElButton>
            </div>
        </fieldset>
        <div v-if="groupLimit > 0 && candidates.length" class="blank-review__split" role="group" aria-label="按空白隔页分组">
            <p v-if="!checkedPages.length">勾选内容之间的空白页，可按当前选页顺序分组。</p>
            <template v-else>
                <p role="status">去掉 {{ removalCount }} 张隔页后，保留 {{ retainedCount }} 页，共 {{ groups.length }} 组。</p>
                <ol v-if="groups.length" class="blank-review__groups" aria-label="隔页分组预览">
                    <li v-for="(group, index) in groups" :key="index">
                        第 {{ index + 1 }} 组 · {{ group.count }} 页 · {{ group.range }}
                    </li>
                </ol>
                <p v-if="splitError" class="blank-review__error" role="alert">{{ splitError }}</p>
            </template>
            <ElButton type="primary" plain :disabled="!checkedPages.length || Boolean(splitError)" @click="split">
                按隔页分组（{{ groups.length }} 组）
            </ElButton>
            <p>应用后可选择“拆分为多个 PDF”按组下载 ZIP。</p>
        </div>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { scanPdfBlankPages } from '@/utils/pdfBlankPages.js';
import { compactPdfPageRange, pdfPageRangeLimit } from '@/utils/pdfPageRanges.js';

/**
 * 核对当前 PDF 的空白页候选，用户确认后通知工作区移除选页或按隔页分组。
 * @author WangYunL
 * @date 2026-12-19
 */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    counts: { type: Map, required: true },
    orderedPages: { type: Array, default: () => [] },
    groupLimit: { type: Number, default: 0 }
});
const emit = defineEmits(['locate', 'remove', 'marks', 'split']);
const result = shallowRef(null);
const progress = shallowRef(null);
const marked = ref([]);
const notice = ref('');
let controller;

const candidates = computed(() => [...props.counts.keys()].filter(page => result.value?.candidates.has(page)));
const checkedPages = computed(() => candidates.value.filter(page => marked.value.includes(page)));
const removalCount = computed(() => checkedPages.value.reduce((count, page) => count + props.counts.get(page), 0));
const untested = computed(() => [...props.counts.keys()].filter(page => !result.value?.scanned.has(page)).length);
const selectionKey = computed(() => [...props.counts.keys()].sort((a, b) => a - b).join(','));
const groups = computed(() => props.groupLimit > 0 && checkedPages.value.length
    ? splitAtSeparators(props.orderedPages, checkedPages.value) : []);
const retainedCount = computed(() => groups.value.reduce((total, group) => total + group.count, 0));
const splitError = computed(() => {
    if (!groups.value.length) return '移除隔页后没有可保留的页面，请减少勾选。';
    if (groups.value.length === 1) return '仅剩 1 组，请勾选位于内容之间的隔页。';
    if (groups.value.length > props.groupLimit) return `当前最多可拆为 ${props.groupLimit} 组，请减少隔页或移除其他页面组。`;
    if (groups.value.some(group => group.range.length > pdfPageRangeLimit)) return '分组后的页码范围过长，请调整选页或隔页。';
    return '';
});

/**
 * 遍历当前输出页序，遇到勾选的隔页就结束分组，下一张保留页开始新组。
 * @param {number[]} pages 已选物理页序，包含倒序和重复页。
 * @param {number[]} markedPages 经用户勾选的空白页号。
 * @returns {Array<{count: number, range: string}>} 保留各组页数和有序压缩页码，省略空组。
 * @author WangYunL
 * @date 2026-12-19
 */
function splitAtSeparators(pages, markedPages) {
    const separators = new Set(markedPages);
    const parts = [];
    let current;
    for (const page of pages) {
        if (separators.has(page)) {
            current = undefined;
            continue;
        }
        if (!current) {
            current = [];
            parts.push(current);
        }
        current.push(page);
    }
    return parts.map(part => ({ count: part.length, range: compactPdfPageRange(part, true) }));
}

/**
 * 确认分组并交由工作区应用当前预览中的完整页码序列。
 * @returns {void} 通过 split 事件发送各组范围，分组无效时保留选择。
 * @author WangYunL
 * @date 2026-12-19
 */
function split() {
    if (props.groupLimit <= 0 || !checkedPages.value.length || splitError.value) return;
    emit('split', groups.value.map(group => group.range));
}

/**
 * 停止当前空白页检查。
 * @param {string} message 停止后给出的提示，默认清空。
 * @returns {void} 取消正在绘制的检查任务并重置进度。
 * @author WangYunL
 * @date 2026-12-19
 */
function stop(message = '') {
    controller?.abort();
    controller = null;
    progress.value = null;
    notice.value = message;
}

/**
 * 对每个已选物理页检查一次，检测过程中逐页更新进度。
 * @returns {Promise<void>} 检查完成后显示候选或失败提示。
 * @author WangYunL
 * @date 2026-12-19
 */
async function run() {
    if (!props.counts.size || progress.value) return;
    const pages = [...props.counts.keys()];
    const current = new AbortController();
    controller = current;
    progress.value = { done: 0, total: pages.length };
    result.value = null;
    marked.value = [];
    notice.value = '';
    try {
        const report = await scanPdfBlankPages(props.documentPdf, pages, current.signal, done => {
            if (!current.signal.aborted) progress.value = { done, total: pages.length };
        });
        if (!current.signal.aborted) result.value = report;
    } catch {
        if (!current.signal.aborted) notice.value = '暂时无法检查空白页。';
    } finally {
        if (controller === current) {
            controller = null;
            progress.value = null;
        }
    }
}

/**
 * 按原有方式移除勾选的空白页。
 * @returns {void} 通过 remove 事件发送需移除的物理页号。
 * @author WangYunL
 * @date 2026-12-19
 */
function remove() {
    if (!removalCount.value) return;
    notice.value = `已从待输出清单移除 ${removalCount.value} 项。`;
    const pages = checkedPages.value;
    marked.value = [];
    emit('remove', pages);
}

/** 变更源页范围会停止旧检查，单纯重排或复制同一源页可继续。@author WangYunL */
watch(selectionKey, () => {
    if (progress.value) stop('选页已变更，可重新检查。');
    marked.value = marked.value.filter(page => props.counts.has(page));
});
watch(candidates, pages => emit('marks', new Set(pages)));
watch(() => props.documentPdf, () => {
    stop();
    result.value = null;
    marked.value = [];
});
onBeforeUnmount(() => stop());
</script>

<style scoped>
/* 候选列表仅在检测到结果时展开，较长列表独立滚动。@author WangYunL */
.blank-review { margin-top: 10px; padding-top: 9px; border-top: 1px solid var(--office-line); }
.blank-review__actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.blank-review__actions :deep(.el-button) { margin: 0; padding-inline: 9px; }
.blank-review p { margin: 6px 0 0; color: var(--office-muted); font-size: 13px; }
.blank-review__list { min-width: 0; margin: 8px 0 0; padding: 6px 8px 8px; border: 1px solid var(--office-line); border-radius: 6px; }
.blank-review__list legend { padding-inline: 3px; font-size: 13px; }
.blank-review__list ul { max-height: min(20vh, 152px); overflow-y: auto; margin: 0 0 7px; padding: 0; list-style: none; }
.blank-review__list li { display: flex; justify-content: space-between; align-items: center; min-height: 25px; }
.blank-review__list label { display: inline-flex; align-items: center; gap: 4px; overflow-wrap: anywhere; }
.blank-review__split { min-width: 0; margin-top: 8px; }
.blank-review__split :deep(.el-button) { margin-top: 6px; }
.blank-review__split .blank-review__error { color: var(--office-error); }
.blank-review__groups { max-height: min(20vh, 152px); overflow: auto; list-style: none; margin: 5px 0 0;
    padding: 0; font-size: 13px; overflow-wrap: anywhere; }
.blank-review__groups li { padding: 3px 0; }
</style>
