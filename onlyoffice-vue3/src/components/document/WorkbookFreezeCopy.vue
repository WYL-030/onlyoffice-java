<template>
    <details class="freeze-copy">
        <summary>批量设置冻结窗格</summary>
        <fieldset :disabled="disabled || working">
            <legend>副本中的窗格</legend>
            <div class="freeze-copy__counts">
                <label>冻结顶部行数
                    <input v-model.number="rows" type="number" min="0" :max="maxRows" step="1">
                </label>
                <label>冻结左侧列数
                    <input v-model.number="columns" type="number" min="0" :max="maxColumns" step="1">
                </label>
            </div>
            <p class="form-help">两项都填 0 时清除现有的冻结或拆分窗格。</p>
            <p v-if="!validCounts" class="document-dialog__error" role="alert">请输入范围内的非负整数。</p>
            <ul aria-label="选择应用冻结设置的工作表">
                <li v-for="(sheet, index) in sheets" :key="sheet.name">
                    <label>
                        <input v-model="selected" type="checkbox" :value="index"
                            :disabled="!sheet.worksheet || (!selected.has(index) && selected.size >= limit)">
                        <span>
                            <strong>{{ sheet.name }}</strong>
                            <small>{{ sheet.worksheet ? sheet.pane : '图表工作表' }}</small>
                        </span>
                    </label>
                </li>
            </ul>
            <div class="freeze-copy__actions">
                <span role="status">已选 {{ selected.size }} / {{ limit }} 张</span>
                <ElButton link :disabled="!canSelectBatch" @click="selectBatch">勾选普通工作表</ElButton>
                <ElButton link :disabled="!selected.size" @click="selected = new Set()">清空勾选</ElButton>
                <ElButton type="primary" :loading="working" :disabled="!revision || !selected.size || !validCounts" @click="download">
                    下载冻结窗格副本 XLSX
                </ElButton>
            </div>
        </fieldset>
        <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 使用结构检查绑定的保存版本，仅将设置应用到所选普通工作表。@author WangYunL */
const props = defineProps({
    file: { type: Object, required: true },
    sheets: { type: Array, required: true },
    revision: { type: String, required: true },
    disabled: Boolean
});
const emit = defineEmits(['stale']);
const limit = 20;
const maxRows = 1048575;
const maxColumns = 16383;
const rows = ref(1);
const columns = ref(0);
const selected = ref(new Set());
const working = ref(false);
const notice = ref('');
const error = ref('');
const eligible = computed(() => props.sheets.flatMap((sheet, index) => sheet.worksheet ? [index] : []));
const canSelectBatch = computed(() => selected.value.size < limit && eligible.value.some(index => !selected.value.has(index)));
const validCounts = computed(() => Number.isInteger(rows.value) && rows.value >= 0 && rows.value <= maxRows
    && Number.isInteger(columns.value) && columns.value >= 0 && columns.value <= maxColumns);
let operation;

function selectBatch() {
    const choices = new Set([...selected.value, ...eligible.value]);
    selected.value = new Set([...choices].slice(0, limit));
}

async function download() {
    if (props.disabled || working.value || !props.revision || !selected.value.size || !validCounts.value) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    notice.value = '';
    error.value = '';
    try {
        await downloadAttachment('documents/' + encode(props.file.id) + '/workbook-structure/freeze-copy',
            '冻结窗格副本.xlsx', current.signal, { method: 'POST', json: { revision: props.revision, sheets: [...selected.value],
                rows: rows.value, columns: columns.value } });
        if (!current.signal.aborted) notice.value = '窗格副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            error.value = message(failure, '暂时无法下载冻结窗格副本');
            if (failure?.status === 409) emit('stale');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(() => operation?.abort());
</script>

<style scoped>
.freeze-copy { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px; }
.freeze-copy summary { cursor: pointer; }
.freeze-copy fieldset { border: 0; padding: 0; margin: 8px 0 0; min-width: 0; }
.freeze-copy__counts, .freeze-copy__actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.freeze-copy__counts label { display: grid; gap: 4px; }
.freeze-copy__counts input { box-sizing: border-box; max-width: 130px; border: 1px solid var(--office-line); border-radius: 6px; padding: 5px; color: inherit; background: var(--office-surface); }
.freeze-copy ul { padding: 0; margin: 8px 0; list-style: none; max-height: 27dvh; overflow: auto; }
.freeze-copy li { padding: 6px 0; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.freeze-copy li label { display: flex; align-items: flex-start; gap: 8px; }
.freeze-copy li small { display: block; color: var(--office-muted); }
.freeze-copy__actions :deep(.el-button) { margin: 0; }
</style>
