<template>
    <ElDialog v-model="moveVisible" title="移入回收站" width="min(470px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!moving" :close-on-click-modal="!moving" :close-on-press-escape="!moving">
        <div v-if="source" class="document-dialog__stack trash-dialog">
            <strong class="trash-dialog__filename">{{ source.name }}</strong>
            <p class="form-help">移入后文件会从文件库隐藏，限时分享暂停。可从回收站恢复原文件。</p>
            <p v-if="moveError" class="document-dialog__error" role="alert">{{ moveError }}</p>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton :disabled="moving" @click="moveVisible = false">取消</ElButton>
                <ElButton type="danger" :loading="moving" @click="move">移入回收站</ElButton>
            </div>
        </template>
    </ElDialog>
    <ElDialog v-model="visible" title="文件回收站" width="min(750px, calc(100% - 28px))" class="document-dialog" append-to-body>
        <div class="document-dialog__stack trash-dialog" :aria-busy="loading">
            <div class="trash-dialog__toolbar">
                <ElInput v-model="query" clearable maxlength="160" aria-label="搜索回收站文件" placeholder="搜索文件名" />
                <ElButton :loading="loading" @click="load">刷新</ElButton>
                <span role="status">{{ filtered.length }} 个文件</span>
            </div>
            <div v-if="entries.length" class="trash-dialog__toolbar">
                <ElButton size="small" :disabled="!canSelectPage" @click="selectPage">选择本页</ElButton>
                <span aria-live="polite">已选 {{ selected.size }} / {{ batchLimit }}</span>
                <ElButton v-if="selected.size" link @click="selected.clear()">清除选择</ElButton>
                <ElButton size="small" type="primary" :disabled="!selectedEntries.length || loading || restoring.size > 0"
                    @click="emit('restore-many', selectedEntries)">批量恢复</ElButton>
            </div>
            <p v-if="listError" class="document-dialog__error" role="alert">{{ listError }}</p>
            <p v-if="loading && !entries.length" class="form-help" role="status">正在读取回收站…</p>
            <p v-else-if="!listError && !filtered.length" class="trash-dialog__empty">{{ query.trim() ? '没有匹配的文件。' : '回收站为空。' }}</p>
            <ul v-if="shown.length" class="trash-dialog__list" aria-label="回收站文件">
                <li v-for="item in shown" :key="item.id">
                    <input type="checkbox" :aria-label="`选择回收文件 ${item.name}`" :checked="selected.get(item.id) === item.trashCycle"
                        :disabled="restoring.has(item.id) || (selected.size >= batchLimit && !selected.has(item.id))"
                        @change="selectItem(item, $event.target.checked)">
                    <div class="trash-dialog__item">
                        <strong class="trash-dialog__filename">{{ item.name }}</strong>
                        <small>{{ item.fileType.toUpperCase() }} · {{ formatSize(item.size) }} · {{ formatDate(item.movedAt) }} · {{ operator(item) }}</small>
                    </div>
                    <ElButton plain type="primary" :loading="restoring.has(item.id)" :aria-label="`恢复 ${item.name}`" @click="restore(item)">恢复</ElButton>
                </li>
            </ul>
            <ElPagination v-if="filtered.length > limit" v-model:current-page="page" layout="prev, pager, next" :pager-count="5"
                :total="filtered.length" :page-size="limit" />
        </div>
        <template #footer>
            <div class="document-dialog__footer"><ElButton @click="visible = false">关闭</ElButton></div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ElButton, ElDialog, ElInput, ElPagination } from 'element-plus';
import { encode, message, post, request } from '@/api/http.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { newOperation } from '@/utils/operationId.js';

/** 保留独立的移动确认与回收站列表，操作成功后通知原文件库刷新。@author WangYunL */
const props = defineProps({ session: Object });
const emit = defineEmits(['changed', 'restore-many']);
const moveVisible = ref(false);
const source = ref(null);
const moving = ref(false);
const moveError = ref('');
let action;
const visible = ref(false);
const entries = ref([]);
const query = ref('');
const page = ref(1);
const limit = 20;
const loading = ref(false);
const listError = ref('');
const restoring = reactive(new Set());
const selected = reactive(new Map());
const batchLimit = 20;
let loadingTask;

const filtered = computed(() => entries.value.filter(item => item.name.toLocaleLowerCase().includes(query.value.trim().toLocaleLowerCase())));
const shown = computed(() => filtered.value.slice((page.value - 1) * limit, page.value * limit));
const selectedEntries = computed(() => entries.value.filter(item => selected.get(item.id) === item.trashCycle));
const canSelectPage = computed(() => selected.size < batchLimit && shown.value.some(item => !selected.has(item.id) && !restoring.has(item.id)));
watch(query, () => { page.value = 1; });
watch(filtered, result => { page.value = Math.min(page.value, Math.max(1, Math.ceil(result.length / limit))); });
watch(entries, list => {
    const cycleById = new Map(list.map(item => [item.id, item.trashCycle]));
    selected.forEach((cycle, id) => {
        if (cycleById.get(id) !== cycle) selected.delete(id);
    });
});

/** 勾选绑定本轮回收周期，刷新后不将旧勾选转给新一轮回收。@author WangYunL */
function selectItem(item, checked) {
    if (!checked) selected.delete(item.id);
    else if (selected.size < batchLimit) selected.set(item.id, item.trashCycle);
}

function selectPage() {
    for (const item of shown.value) {
        if (selected.size >= batchLimit) break;
        if (!restoring.has(item.id)) selectItem(item, true);
    }
}

function confirmMove(file) {
    source.value = file;
    action = newOperation();
    moveError.value = '';
    moveVisible.value = true;
}

async function move() {
    if (moving.value || !source.value) return;
    const file = source.value;
    moving.value = true;
    moveError.value = '';
    try {
        await post(`documents/trash/${encode(file.id)}/move`, {
            operationId: action, expectedCycle: file.trashCycle || '', expectedName: file.name
        });
        moveVisible.value = false;
        emit('changed', '文件已移入回收站。');
        if (visible.value) void load();
    } catch (failure) {
        moveError.value = message(failure, '无法移动文件，请重试。');
    } finally {
        moving.value = false;
    }
}

function show() {
    query.value = '';
    page.value = 1;
    selected.clear();
    visible.value = true;
    void load();
}

async function load() {
    loadingTask?.abort();
    const task = new AbortController();
    loadingTask = task;
    loading.value = true;
    listError.value = '';
    try {
        const data = await request('documents/trash', { signal: task.signal });
        if (!task.signal.aborted) entries.value = data;
    } catch (failure) {
        if (!task.signal.aborted) listError.value = message(failure, '无法读取回收站，请重试。');
    } finally {
        if (!task.signal.aborted) loading.value = false;
    }
}

async function restore(item) {
    if (restoring.has(item.id)) return;
    restoring.add(item.id);
    listError.value = '';
    try {
        await post(`documents/trash/${encode(item.id)}/restore`, { cycle: item.trashCycle });
        removeRestored([item.id]);
        emit('changed', '文件已恢复到文件库。');
    } catch (failure) {
        listError.value = message(failure, '无法恢复文件，请重试。');
    } finally {
        restoring.delete(item.id);
    }
}

/** 单条和批量恢复都清除成功项，保留仍在回收站的所选文件。@author WangYunL */
function removeRestored(ids) {
    loadingTask?.abort();
    const restoredIds = new Set(ids);
    ids.forEach(id => selected.delete(id));
    entries.value = entries.value.filter(file => !restoredIds.has(file.id));
    if (visible.value) void load();
}

function operator(item) {
    return item.movedBy === props.session?.username && props.session?.accessMode === 'local' ? '本地工作区' : item.movedBy;
}

onBeforeUnmount(() => loadingTask?.abort());
defineExpose({ show, confirmMove, removeRestored });
</script>

<style scoped>
/* 长文件名可换行，对应恢复按钮在窄屏保留可操作宽度。@author WangYunL */
.trash-dialog__toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.trash-dialog__toolbar :deep(.el-input) { flex: 1 1 150px; min-width: 0; }
.trash-dialog__toolbar span, .trash-dialog__item small { color: var(--office-muted); }
.trash-dialog__list { max-height: 49dvh; overflow: auto; padding: 0; margin: 0; list-style: none; }
.trash-dialog__list li { display: flex; align-items: center; gap: 10px; padding: 9px 2px; border-bottom: 1px solid var(--office-line); }
.trash-dialog__list input { flex: 0 0 auto; accent-color: var(--office-accent); }
.trash-dialog__item { flex: 1; min-width: 0; display: grid; gap: 4px; }
.trash-dialog__filename { color: var(--office-ink); overflow-wrap: anywhere; }
.trash-dialog__empty { margin: 0; padding: 26px 12px; text-align: center; color: var(--office-muted); }
.trash-dialog .form-help { margin: 0; }
</style>
