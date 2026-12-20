<template>
    <ElDialog v-model="visible" title="核对所选文件" width="min(640px, calc(100% - 24px))" append-to-body @close="clearImport">
        <p role="status" class="form-help">已选 {{ files.length }} 项<span v-if="hiddenCount">，{{ hiddenCount }} 项不在当前列表中</span>。</p>
        <p v-if="!files.length" class="form-help">当前没有勾选的文件。</p>
        <ol v-else class="library-selection" aria-label="批量操作顺序">
            <li v-for="(file, index) in files" :key="file.id">
                <div>
                    <strong>{{ index + 1 }}. {{ file.name }}</strong>
                    <small v-if="!visibleIds.has(file.id)">不在当前列表中</small>
                </div>
                <div class="library-selection__actions">
                    <ElButton :disabled="index === 0" :aria-label="'上移 ' + file.name" @click="emit('move', file.id, -1)">上移</ElButton>
                    <ElButton :disabled="index === files.length - 1" :aria-label="'下移 ' + file.name" @click="emit('move', file.id, 1)">下移</ElButton>
                    <ElButton link :aria-label="'取消勾选 ' + file.name" @click="emit('remove', file.id)">取消勾选</ElButton>
                </div>
            </li>
        </ol>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <section v-if="preview.length" class="library-selection-import" aria-label="核对要导入的文件">
            <h3>导入核对</h3>
            <p class="form-help" role="status">
                可应用 {{ applicable.length }} 项 · 已变化 {{ changedCount }} 项 · 当前不可选 {{ unavailableCount }} 项
            </p>
            <label v-if="changedCount"><input v-model="includeChanged" type="checkbox" :disabled="disabled"> 纳入已变化的文件</label>
            <ol class="library-selection" aria-label="导入清单顺序">
                <li v-for="entry in preview" :key="entry.id">
                    <div>
                        <strong>{{ entry.file?.name || entry.name }}</strong>
                        <small v-if="!entry.file">当前不可选</small>
                        <small v-else-if="entry.changed">名称或更新时间已变化<span v-if="entry.file.name !== entry.name"> · 原名称 {{ entry.name }}</span></small>
                        <small v-else-if="!visibleIds.has(entry.id)">不在当前列表中</small>
                    </div>
                </li>
            </ol>
            <p v-if="mergedCount > limit" class="form-help">追加后会超过 {{ limit }} 项，可替换当前勾选或先取消部分勾选。</p>
            <div class="library-selection__actions">
                <ElButton link @click="clearImport">取消导入</ElButton>
                <ElButton :disabled="disabled || !applicable.length || mergedCount > limit" @click="apply(false)">追加可用项</ElButton>
                <ElButton type="primary" :disabled="disabled || !applicable.length" @click="apply(true)">替换当前勾选</ElButton>
            </div>
        </section>
        <template #footer>
            <input ref="picker" type="file" accept=".json,application/json" hidden @change="readPlan">
            <ElButton :disabled="disabled || reading" @click="picker?.click()">导入勾选清单</ElButton>
            <ElButton :disabled="!files.length || reading" @click="exportPlan">导出勾选清单</ElButton>
            <ElButton @click="visible = false">完成</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { readLibrarySelection, selectionPlanSizeLimit, writeLibrarySelection } from '@/utils/librarySelectionPlan.js';

/** 直接展示文件库的当前勾选状态，移除或调序由文件库统一处理。@author WangYunL */
const props = defineProps({
    files: { type: Array, required: true },
    candidates: { type: Array, required: true },
    visibleIds: { type: Set, required: true },
    limit: { type: Number, required: true },
    disabled: Boolean
});
const emit = defineEmits(['move', 'remove', 'apply']);
const visible = ref(false);
const picker = ref(null);
const imported = shallowRef([]);
const reading = ref(false);
const includeChanged = ref(false);
const error = ref('');
let readSequence = 0;
const hiddenCount = computed(() => props.files.filter(file => !props.visibleIds.has(file.id)).length);
const preview = computed(() => {
    const current = new Map(props.candidates.map(file => [file.id, file]));
    return imported.value.map(entry => {
        const file = current.get(entry.id);
        const changed = Boolean(file && (file.name !== entry.name || file.updatedAt !== entry.updatedAt));
        return { ...entry, file, changed };
    });
});
const changedCount = computed(() => preview.value.filter(entry => entry.changed).length);
const unavailableCount = computed(() => preview.value.filter(entry => !entry.file).length);
const applicable = computed(() => preview.value.filter(entry => entry.file && (!entry.changed || includeChanged.value)));
const mergedCount = computed(() => new Set([...props.files.map(file => file.id), ...applicable.value.map(entry => entry.id)]).size);

function show() {
    visible.value = true;
}

function clearImport() {
    readSequence++;
    imported.value = [];
    error.value = '';
    includeChanged.value = false;
    reading.value = false;
}

function exportPlan() {
    if (!props.files.length) return;
    const text = writeLibrarySelection(props.files);
    saveDownload(new Blob([text], { type: 'application/json;charset=utf-8' }), '文件库勾选清单.json');
}

/** 读取期间保留现有勾选，用户应用后才交由文件库更新。@author WangYunL */
async function readPlan(event) {
    const [file] = event.target.files;
    event.target.value = '';
    if (!file || props.disabled) return;
    clearImport();
    const sequence = readSequence;
    reading.value = true;
    try {
        if (file.size > selectionPlanSizeLimit) throw new Error('勾选清单最多 32 KiB。');
        const result = readLibrarySelection(await file.text(), props.limit);
        if (sequence === readSequence) imported.value = result;
    } catch (failure) {
        if (sequence === readSequence) error.value = failure.message || '暂时无法读取勾选清单。';
    } finally {
        if (sequence === readSequence) reading.value = false;
    }
}

function apply(replace) {
    if (props.disabled || !applicable.value.length || (!replace && mergedCount.value > props.limit)) return;
    emit('apply', { ids: applicable.value.map(entry => entry.id), replace });
    clearImport();
}

defineExpose({ show });
</script>

<style scoped>
/* 核对清单可独立滚动，长文件名完整换行。@author WangYunL */
.library-selection { padding: 0; list-style: none; max-height: 48dvh; overflow: auto; }
.library-selection li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 5px 10px; padding: 8px 0; border-bottom: 1px solid var(--office-line); }
.library-selection li > div:first-child { flex: 1 1 190px; min-width: 0; overflow-wrap: anywhere; }
.library-selection small { display: block; color: var(--office-muted); }
.library-selection__actions { display: flex; flex-wrap: wrap; gap: 5px; }
.library-selection__actions .el-button { margin: 0; }
.library-selection-import { border-top: 1px solid var(--office-line); margin-top: 12px; padding-top: 8px; }
.library-selection-import h3 { margin: 0 0 5px; font-size: 14px; }
.library-selection-import .library-selection { max-height: 28dvh; margin: 6px 0; }
</style>
