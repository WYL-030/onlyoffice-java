<template>
    <details class="pdf-text-redaction" aria-label="文字脱敏查找">
        <summary>按文字查找</summary>
        <form @submit.prevent="search">
            <fieldset :disabled="disabled || !!progress">
                <legend class="pdf-text-redaction__label">查找文字</legend>
                <input v-model="query" type="search" maxlength="160" aria-label="要脱敏的文字" placeholder="输入文字或编号" />
                <div class="pdf-text-redaction__actions">
                    <select v-model="scope" aria-label="查找文字范围">
                        <option value="all">全文</option>
                        <option value="current">当前页</option>
                    </select>
                    <label><input v-model="caseSensitive" type="checkbox" />区分大小写</label>
                    <ElButton native-type="submit" :disabled="!validQuery">查找文字</ElButton>
                </div>
            </fieldset>
        </form>
        <div v-if="progress" class="pdf-text-redaction__actions">
            <span role="status">{{ progress.phase === 'layout' ? '正在定位匹配页' : '正在查找' }} {{ progress.done }} / {{ progress.total }} 页</span>
            <ElButton link @click="stop">停止查找</ElButton>
        </div>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template v-if="result">
            <p role="status">找到 {{ result.candidates.length }} 处可定位候选</p>
            <p v-if="result.skipped" role="status">{{ result.skipped }} 页文字层读取失败。</p>
            <p v-if="result.unpositioned" role="status">{{ result.unpositioned }} 处匹配未取得可用坐标，可手动框选。</p>
            <ol v-if="visible.length" class="pdf-text-redaction__results" aria-label="文字脱敏候选">
                <li v-for="item in visible" :key="item.id">
                    <ElButton link :disabled="disabled" :aria-label="`查看第 ${item.page} 页第 ${item.ordinal} 处`"
                        @click="emit('preview', item)">第 {{ item.page }} 页 · 第 {{ item.ordinal }} 处</ElButton>
                    <ElButton link :disabled="disabled || isMarked(item)" :aria-label="`标记第 ${item.page} 页第 ${item.ordinal} 处`"
                        @click="emit('mark', [item])">{{ isMarked(item) ? '已标记' : '标记' }}</ElButton>
                </li>
            </ol>
            <div v-if="pageCount > 1" class="pdf-text-redaction__actions" aria-label="候选分页" role="group">
                <ElButton link :disabled="index <= 1" @click="index--">上一组</ElButton>
                <span>{{ index }} / {{ pageCount }}</span>
                <ElButton link :disabled="index >= pageCount" @click="index++">下一组</ElButton>
            </div>
            <ElButton v-if="result.candidates.length" :disabled="disabled || !unmarked.length" @click="emit('mark', unmarked)">
                标记全部候选（{{ unmarked.length }}）
            </ElButton>
        </template>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { findRedactionCandidates } from '@/utils/pdfTextRedaction.js';

/** 搜索只生成候选，经操作者确认才写入当前脱敏清单。@author WangYunL */
const props = defineProps({
    documentPdf: { type: Object, required: true },
    currentPage: { type: Number, required: true },
    markedKeys: { type: Set, required: true },
    disabled: Boolean
});
const emit = defineEmits(['preview', 'mark', 'searching']);
const query = ref('');
const scope = ref('all');
const caseSensitive = ref(false);
const progress = shallowRef(null);
const result = shallowRef(null);
const notice = ref('');
const index = ref(1);
const perPage = 12;
let controller;

const validQuery = computed(() => Boolean(query.value.normalize('NFKC').replace(/[\s\p{Cf}]/gu, '')));
const visible = computed(() => result.value?.candidates.slice((index.value - 1) * perPage, index.value * perPage) || []);
const pageCount = computed(() => Math.ceil((result.value?.candidates.length || 0) / perPage));
const unmarked = computed(() => result.value?.candidates.filter(item => !isMarked(item)) || []);

function isMarked(item) {
    return item.rectangles.every((_, i) => props.markedKeys.has(`${item.id}:${i}`));
}

function cancel() {
    controller?.abort();
    controller = null;
    progress.value = null;
    emit('searching', false);
}

function reset() {
    cancel();
    result.value = null;
    notice.value = '';
    index.value = 1;
    emit('preview', null);
}

function stop() {
    reset();
    notice.value = '已停止查找。';
}

async function search() {
    if (props.disabled || !validQuery.value || progress.value) return;
    reset();
    const current = new AbortController();
    controller = current;
    const pages = scope.value === 'current' ? [props.currentPage] :
        Array.from({ length: props.documentPdf.numPages }, (_, offset) => offset + 1);
    progress.value = { phase: 'search', done: 0, total: pages.length };
    emit('searching', true);
    try {
        const report = await findRedactionCandidates(props.documentPdf, { pages, query: query.value.trim(), caseSensitive: caseSensitive.value },
            current.signal, (phase, done, total) => {
                if (!current.signal.aborted) progress.value = { phase, done, total };
            });
        if (!current.signal.aborted) result.value = {
            ...report, candidates: report.candidates.map((item, offset) => ({ ...item, ordinal: offset + 1 }))
        };
    } catch {
        if (!current.signal.aborted) notice.value = '暂时无法定位 PDF 文字，可继续手动框选。';
    } finally {
        if (controller === current) cancel();
    }
}

watch([query, scope, caseSensitive, () => scope.value === 'current' ? props.currentPage : 0], reset);
onBeforeUnmount(cancel);
</script>

<style scoped>
/* 候选与手动画框并存，可在原页上核对再标记。@author WangYunL */
.pdf-text-redaction { margin-bottom: 9px; }
.pdf-text-redaction p { margin: 5px 0; color: var(--office-muted); }
.pdf-text-redaction fieldset { min-width: 0; }
.pdf-text-redaction__label { padding: 0; font-size: 12px; }
.pdf-text-redaction input[type="search"] { width: 100%; margin: 3px 0 5px; }
.pdf-text-redaction input[type="search"], .pdf-text-redaction select {
    min-width: 0; box-sizing: border-box; padding: 4px; border: 1px solid var(--office-line); border-radius: 6px;
    color: var(--office-ink); background: var(--office-surface);
}
.pdf-text-redaction__actions, .pdf-text-redaction__results li { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 7px; }
.pdf-text-redaction__actions label { display: inline-flex; align-items: center; gap: 3px; }
.pdf-text-redaction__actions :deep(.el-button), .pdf-text-redaction__results :deep(.el-button) { margin: 0; }
.pdf-text-redaction__results { margin: 3px 0; padding: 0; list-style: none; max-height: 20dvh; overflow: auto; }
.pdf-text-redaction__results li { justify-content: space-between; }
</style>
