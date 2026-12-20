<template>
    <details class="sheet-batch">
        <summary>多表 CSV 打包下载</summary>
        <fieldset :disabled="working || disabled">
            <legend>选择要导出的工作表（{{ selected.length }} / {{ limit }}）</legend>
            <div class="sheet-batch__toolbar">
                <ElButton link :disabled="!visibleSheets.length" @click="selectVisible">选择可见表</ElButton>
                <ElButton link :disabled="!selected.length" @click="selected = []">清空</ElButton>
                <label><input v-model="includeHidden" type="checkbox"> 包含所选表的隐藏行列</label>
            </div>
            <ul class="sheet-batch__choices">
                <li v-for="(sheet, index) in sheets" :key="index">
                    <label><input v-model="selected" type="checkbox" :value="index" :disabled="!selected.includes(index) && selected.length >= limit">
                        <span>{{ sheet.name }}<small v-if="sheet.visibility !== 'VISIBLE'"> · {{ sheet.visibility === 'VERY_HIDDEN' ? '深度隐藏' : '隐藏' }}</small></span>
                    </label>
                </li>
            </ul>
            <p class="form-help">每张表使用自己的数据范围。隐藏工作表需单独勾选。</p>
            <ElButton type="primary" :loading="working" :disabled="disabled || !selected.length" @click="download">下载多表 ZIP</ElButton>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        </fieldset>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, ref } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 使用结构检查返回的同一个工作簿版本打包选中的页签。@author WangYunL */
const props = defineProps({ file: { type: Object, required: true }, sheets: { type: Array, required: true },
    revision: { type: String, required: true }, separator: { type: String, required: true }, disabled: Boolean });
const emit = defineEmits(['stale']);
const limit = 20;
const selected = ref([]);
const includeHidden = ref(false);
const working = ref(false);
const notice = ref('');
const error = ref('');
const visibleSheets = computed(() => props.sheets.flatMap((sheet, index) => sheet.visibility === 'VISIBLE' ? [index] : []));
let operation;

function selectVisible() {
    selected.value = visibleSheets.value.slice(0, limit);
}

async function download() {
    if (working.value || props.disabled || !props.revision || !selected.value.length) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    error.value = '';
    notice.value = '';
    try {
        const result = await request('documents/' + encode(props.file.id) + '/workbook-structure/csv/batch', {
            method: 'POST', binary: true, includeHeaders: true, signal: current.signal,
            json: { revision: props.revision, sheets: [...selected.value].sort((a, b) => a - b), includeHidden: includeHidden.value,
                separator: props.separator }
        });
        current.signal.throwIfAborted();
        downloadComparisonBlob(result.blob, comparisonExportName(props.file.name, '-工作表数据.zip'));
        notice.value = '生成 ' + result.headers.get('X-Office-Exported-Sheets') + ' 张，跳过 '
            + result.headers.get('X-Office-Skipped-Sheets') + ' 张。详情见 ZIP 内的处理清单。';
    } catch (failure) {
        if (!current.signal.aborted) {
            error.value = message(failure, '暂时无法打包工作表数据');
            if (failure?.status === 409) emit('stale');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(() => operation?.abort());
</script>

<style scoped>
.sheet-batch { border: 1px solid var(--office-line); border-radius: 8px; padding: 8px; }
.sheet-batch summary { cursor: pointer; }
.sheet-batch fieldset { min-width: 0; margin: 8px 0 0; padding: 6px 0 0; border: 0; }
.sheet-batch__toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.sheet-batch__toolbar :deep(.el-button) { margin: 0; }
.sheet-batch__choices { list-style: none; margin: 6px 0; padding: 0; max-height: 22vh; overflow: auto; }
.sheet-batch__choices label { display: flex; gap: 8px; align-items: start; padding: 4px 0; overflow-wrap: anywhere; }
.sheet-batch__choices small { color: var(--office-muted); }
</style>
