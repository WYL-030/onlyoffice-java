<template>
    <ElDialog v-model="visible" title="文字差异前后文" class="document-dialog" width="min(960px, calc(100% - 28px))"
        append-to-body destroy-on-close @close="stop">
        <div v-if="item" class="context-view">
            <div class="context-view__navigation">
                <strong aria-live="polite">#{{ ordinal }} · {{ item.label }}</strong>
                <div v-if="entries.length > 1" class="context-view__steps" role="group" aria-label="切换文字差异">
                    <ElButton :disabled="index <= 0 || copying || savingReview" @click="move(-1)">上一项</ElButton>
                    <span role="status">第 {{ index + 1 }} / {{ entries.length }} 项</span>
                    <ElButton :disabled="index >= entries.length - 1 || copying || savingReview" @click="move(1)">下一项</ElButton>
                </div>
            </div>
            <p v-if="loading" class="form-help" role="status">正在读取前后文…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }} <ElButton link @click="load">重试</ElButton></p>
            <div v-if="data" class="context-view__whitespace">
                <label><input v-model="showWhitespace" type="checkbox" />显示空白符</label>
                <span v-if="showWhitespace">· 空格 / ⍽ 不换行空格 / □ 全角空格 / ⇥ 制表符 / ↵ 换行 / ␣ 其他空白</span>
            </div>
            <div v-if="data" class="context-view__pair">
                <section v-for="side in sides" :key="side.key" class="context-view__side" :class="side.key">
                    <div class="context-view__source">
                        <strong>{{ side.label }}</strong>
                        <span>{{ side.name }}</span>
                        <ElButton v-if="side.context?.changed" link :disabled="copying || savingReview"
                            :aria-label="'复制' + side.label + '改动'" @click="copySide(side)">复制改动</ElButton>
                    </div>
                    <template v-if="side.context">
                        <p class="context-view__position">{{ side.context.label }}</p>
                        <p class="context-view__text"><span>{{ side.context.leadingClipped ? '…' : '' }}{{ shown(side.context.leading) }}</span><component
                            :is="side.key === 'original' ? 'del' : 'ins'" v-if="side.context.changed">{{ shown(side.context.changed) }}{{ side.context.changedClipped ? '…' : '' }}</component><span>{{ shown(side.context.trailing) }}{{ side.context.trailingClipped ? '…' : '' }}</span></p>
                    </template>
                    <p v-else class="context-view__position">此处没有对应段落</p>
                </section>
            </div>
            <div v-if="data" class="context-view__copy">
                <label><input v-model="copyContext" type="checkbox" />两栏对照包含前后文</label>
                <ElButton :disabled="copying || savingReview" @click="copyPair">复制两栏对照</ElButton>
            </div>
            <div v-if="reviewReady || reviewLoading || reviewError" class="context-view__review">
                <span role="status">{{ reviewStatus }}</span>
                <ElButton v-if="reviewReady" :disabled="!canReview" @click="confirmReview(false)">
                    {{ currentReviewed ? '取消核对' : '标为已核对' }}
                </ElButton>
                <ElButton v-if="reviewReady && !currentReviewed && index < entries.length - 1" type="primary"
                    :disabled="!canReview" @click="confirmReview(true)">核对并查看下一项</ElButton>
                <p v-if="reviewError" role="alert" class="document-dialog__error">{{ reviewError }}
                    <ElButton v-if="!reviewReady" link :disabled="reviewLoading" @click="emit('reload-review')">重新读取记录</ElButton>
                </p>
            </div>
            <p v-if="copyNotice" class="form-help" role="status">{{ copyNotice }}</p>
            <textarea v-if="manualCopy" ref="copyOutput" class="context-view__copy-output" :value="manualCopy"
                aria-label="待手动复制的文字" rows="4" readonly />
        </div>
        <template #footer>
            <ElButton v-if="item" :disabled="!locateReady" @click="locate">在 Word 中定位</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 展开当前差异才加载前后文，关闭时释放读取任务。@author WangYunL */
const props = defineProps({
    snapshotRequest: { type: Object, required: true },
    comparison: { type: Object, required: true },
    locateReady: Boolean,
    reviewed: { type: Set, required: true },
    reviewPending: { type: Set, required: true },
    reviewReady: Boolean,
    reviewLoading: Boolean,
    reviewError: String,
    reviewBatchPending: Boolean,
    reviewChange: { type: Function, required: true }
});
const emit = defineEmits(['locate', 'reload-review']);
const visible = ref(false);
const showWhitespace = ref(false);
const entries = shallowRef([]);
const index = ref(-1);
const item = computed(() => entries.value[index.value]?.change);
const ordinal = computed(() => entries.value[index.value]?.ordinal);
const data = shallowRef(null);
const loading = ref(false);
const error = ref('');
const copyContext = ref(false);
const copying = ref(false);
const copyNotice = ref('');
const manualCopy = ref('');
const copyOutput = ref(null);
const currentReviewed = computed(() => props.reviewed.has(item.value?.id));
const savingReview = computed(() => props.reviewPending.has(item.value?.id));
const canReview = computed(() => data.value && !copying.value && props.reviewReady &&
    !props.reviewLoading && !props.reviewBatchPending && !savingReview.value);
const reviewStatus = computed(() => {
    if (savingReview.value) return '正在保存个人核对…';
    if (props.reviewLoading) return '正在读取个人核对…';
    if (props.reviewReady) return currentReviewed.value ? '个人核对 · 已核对' : '个人核对 · 待核对';
    return '个人核对状态暂不可用';
});
const whitespaceSymbols = { ' ': '·', '\u00a0': '⍽', '\u3000': '□', '\t': '⇥', '\n': '↵\n', '\r': '↵\n' };
let transfer;
const sides = computed(() => [
    { key: 'original', label: '原稿', name: props.comparison.originalName, context: data.value?.original },
    { key: 'revised', label: '新版', name: props.comparison.revisedName, context: data.value?.revised }
]);

function stop() {
    transfer?.abort();
    transfer = null;
    loading.value = false;
    resetCopy();
}

/** 复制状态只属于当前打开的差异。@author WangYunL */
function resetCopy() {
    copying.value = false;
    copyNotice.value = '';
    manualCopy.value = '';
}

async function load() {
    stop();
    const current = new AbortController();
    transfer = current;
    loading.value = true;
    error.value = '';
    try {
        const result = await request('onlyoffice/compare/text-context', {
            method: 'POST', json: { ...props.snapshotRequest, changeId: item.value.id }, signal: current.signal
        });
        if (!current.signal.aborted) data.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取文字前后文。');
    } finally {
        if (transfer === current) loading.value = false;
    }
}

function show(changeId, sequence) {
    const first = sequence.findIndex(entry => entry.change.id === changeId);
    if (first < 0) return;
    entries.value = sequence;
    copyContext.value = false;
    visible.value = true;
    openEntry(first);
}

/** 切换时保留复制范围，清除上一项数据并取消尚未完成的读取。@author WangYunL */
function openEntry(target) {
    index.value = target;
    data.value = null;
    showWhitespace.value = item.value.whitespaceOnly === 'true';
    void load();
}

function move(offset) {
    const target = index.value + offset;
    if (!copying.value && !savingReview.value && entries.value[target]) openEntry(target);
}

/** 只在服务器确认且仍停留在发起该操作的窗口时继续下一项。@author WangYunL */
async function confirmReview(next) {
    if (!canReview.value) return;
    const current = transfer;
    const saved = await props.reviewChange(item.value.id);
    if (next && saved && current === transfer && visible.value) move(1);
}

/** 空白符只在前后文弹窗转换为可见符号，换行仍保留原行边界。@author WangYunL */
function shown(text) {
    if (!showWhitespace.value) return text;
    return text.replace(/\p{White_Space}/gu, char => whitespaceSymbols[char] || '␣');
}

/** 从原始字段生成纯文本，显示空白符的开关只作用于画面。@author WangYunL */
function copySide(side) {
    const context = side.context;
    if (!context?.changed) return;
    void copyText(context.changed, context.changedClipped ? '已复制可见范围内的' + side.label + '改动。' : '已复制' + side.label + '改动。');
}

function copyPair() {
    if (!data.value) return;
    const withContext = copyContext.value;
    const blocks = sides.value.map(({ label, name, context }) => {
        const source = [label, name, context?.label].filter(Boolean).join(' · ');
        if (!context) return source + '\n（没有对应段落）';
        const change = context.changed + (context.changedClipped ? '…' : '');
        const text = withContext
            ? (context.leadingClipped ? '…' : '') + context.leading + change + context.trailing + (context.trailingClipped ? '…' : '')
            : change;
        return source + '\n' + (text || '（此侧无改动文字）');
    });
    const header = '#' + ordinal.value + ' · ' + item.value.label + (withContext ? '（含前后文）' : '（改动文字）');
    void copyText([header, ...blocks].join('\n\n'), '已复制两栏对照。');
}

async function copyText(text, success) {
    const current = transfer;
    if (copying.value || !current) return;
    copying.value = true;
    copyNotice.value = '';
    manualCopy.value = '';
    try {
        await navigator.clipboard.writeText(text);
        if (transfer === current && visible.value) copyNotice.value = success;
    } catch {
        if (transfer !== current || !visible.value) return;
        manualCopy.value = text;
        copyNotice.value = '已选中待复制的文字，可按 Ctrl+C 复制。';
        await nextTick();
        if (transfer === current && visible.value) {
            copyOutput.value?.focus();
            copyOutput.value?.select();
        }
    } finally {
        if (transfer === current) copying.value = false;
    }
}

function locate() {
    visible.value = false;
    emit('locate', item.value);
}

onBeforeUnmount(stop);
defineExpose({ show });
</script>

<style scoped>
/* 仅对真正变化的文字着色，保留 Word 原有的换行与空格。@author WangYunL */
.context-view { display: grid; gap: 10px; }
.context-view p { margin: 0; }
.context-view__navigation, .context-view__steps { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; }
.context-view__navigation { justify-content: space-between; overflow-wrap: anywhere; }
.context-view__steps :deep(.el-button) { margin: 0; }
.context-view__pair { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 12px; }
.context-view__side { min-width: 0; padding: 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.context-view__source { display: grid; gap: 3px; margin-bottom: 8px; overflow-wrap: anywhere; }
.context-view__position { color: var(--office-muted); font-size: 12px; }
.context-view__whitespace { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; color: var(--office-muted); }
.context-view__whitespace label { display: flex; align-items: center; gap: 5px; }
.context-view__whitespace input { accent-color: var(--office-accent); }
.context-view__copy { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.context-view__copy label { display: flex; align-items: center; gap: 5px; }
.context-view__copy input { accent-color: var(--office-accent); }
.context-view__review { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 10px; }
.context-view__review :deep(.el-button) { margin: 0; }
.context-view__review p { flex-basis: 100%; }
.context-view__source :deep(.el-button) { justify-self: start; }
.context-view__copy-output { width: 100%; resize: vertical; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); }
.context-view__text { padding-top: 5px; white-space: pre-wrap; overflow-wrap: anywhere; }
.context-view__text del { color: var(--el-color-danger); background: var(--el-color-danger-light-9); }
.context-view__text ins { color: var(--el-color-success); background: var(--el-color-success-light-9); }
@media (max-width: 640px) {
    .context-view__pair { grid-template-columns: minmax(0,1fr); }
}
</style>
