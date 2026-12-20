<template>
    <ElDialog v-model="visible" :title="tabular ? '复制差异表格' : '复制差异摘要'" width="min(760px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="clear">
        <div class="document-dialog__stack">
            <p>{{ scope }} · {{ count }} 处</p>
            <p v-if="tabular" class="form-help">按列粘贴到电子表格。单元格内的制表符和换行以转义符保留，公式按文本复制。</p>
            <textarea ref="preview" class="comparison-copy-preview" :value="text"
                :class="{ 'comparison-copy-preview--table': tabular }" :wrap="tabular ? 'off' : 'soft'"
                rows="13" readonly :aria-label="tabular ? '差异表格文本' : '差异摘要纯文本'"></textarea>
            <p class="form-help" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="!tabular && downloadName" :disabled="!text" @click="download">下载 TXT</ElButton>
                <ElButton type="primary" :disabled="!text" :loading="copying" @click="copy">{{ tabular ? '复制表格' : '复制文本' }}</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { nextTick, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { comparisonChangesText } from '@/utils/comparisonChanges.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 打开时固定范围，用户确认后才写入系统剪贴板。@author WangYunL */
const visible = ref(false);
const preview = ref(null);
const copying = ref(false);
const notice = ref('');
const text = ref('');
const scope = ref('');
const count = ref(0);
const tabular = ref(false);
const downloadName = ref('');
let generation = 0;

function clear() {
    generation++;
    copying.value = false;
    notice.value = '';
    text.value = '';
    count.value = 0;
    downloadName.value = '';
}

function show(items, comparison, ordinals, selectedOnly, searchHits) {
    if (!items.length) return;
    const content = comparisonChangesText(items, comparison, ordinals, searchHits);
    showText(content, selectedOnly ? '勾选的差异' : '当前筛选结果', items.length);
    downloadName.value = comparisonExportName(comparison.revisedName, selectedOnly ? '-已选差异摘要.txt' : '-差异摘要.txt');
}

/** 表格和文字摘要使用同一套手动复制及过期回执处理。@author WangYunL */
function showText(content, label, size, asTable = false) {
    clear();
    tabular.value = asTable;
    scope.value = label;
    count.value = size;
    text.value = content;
    visible.value = true;
}

/** 下载与复制使用同一份预览文本。@author WangYunL */
function download() {
    if (!text.value || !downloadName.value) return;
    downloadComparisonBlob(new Blob([text.value], { type: 'text/plain;charset=utf-8' }), downloadName.value);
}

async function copy() {
    if (copying.value || !text.value) return;
    const current = generation;
    copying.value = true;
    notice.value = '';
    try {
        await navigator.clipboard.writeText(text.value);
        if (current === generation && visible.value) notice.value = tabular.value ? '已复制差异表格。' : '已复制差异摘要。';
    } catch {
        if (current !== generation || !visible.value) return;
        notice.value = tabular.value ? '可使用快捷键复制已选中的表格文本。' : '可使用快捷键复制已选中的摘要。';
        await nextTick();
        if (current === generation && visible.value) {
            preview.value?.focus();
            preview.value?.select();
        }
    } finally {
        if (current === generation) copying.value = false;
    }
}

defineExpose({ show, showText });
</script>

<style scoped>
/* 摘要以可选中的纯文本呈现，长行在窄屏自动换行。@author WangYunL */
.comparison-copy-preview { box-sizing: border-box; width: 100%; max-height: 55dvh; padding: 10px; resize: vertical; border: 1px solid var(--office-line); border-radius: 6px; color: inherit; background: var(--office-surface); font: inherit; }
.comparison-copy-preview--table { font-family: monospace; }
.form-help:empty { display: none; }
</style>
