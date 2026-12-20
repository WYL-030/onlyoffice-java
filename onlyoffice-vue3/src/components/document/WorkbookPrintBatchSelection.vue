<template>
    <details v-if="sheets.length > 1" ref="panel" class="workbook-print-batch">
        <summary>展开多表合并打印</summary>
        <div role="group" aria-label="选择合并打印的工作表" class="workbook-print-batch__choices">
            <label v-for="sheet in sheets" :key="sheet">
                <input type="checkbox" :checked="selected.includes(sheet)" :disabled="busy || (selected.length >= limit && !selected.includes(sheet))"
                    @change="toggle(sheet, $event.target.checked)"> {{ sheet }}
            </label>
        </div>
        <details v-if="selected.length > 1" class="workbook-print-batch__options">
            <summary>统一设置已选表的打印标题</summary>
            <WorkbookPrintLayoutFields v-model="commonTitles" titles-only sheet="全部已选表" :disabled="busy || disabled" />
            <ElButton size="small" :disabled="busy || disabled" @click="applyCommonTitles">应用到已选工作表</ElButton>
        </details>
        <ol v-if="selected.length" aria-label="当前合并顺序">
            <li v-for="(sheet, index) in selected" :key="sheet">
                <span>{{ sheet }}</span>
                <ElButton link :disabled="busy || index === 0" :aria-label="`上移 ${sheet}`" @click="move(index, -1)">上移</ElButton>
                <ElButton link :disabled="busy || index === selected.length - 1" :aria-label="`下移 ${sheet}`" @click="move(index, 1)">下移</ElButton>
                <details class="workbook-print-batch__options">
                    <summary>临时打印设置{{ overrides.has(sheet) ? '（已设置）' : '' }}</summary>
                    <label>临时范围
                        <input :value="options(sheet).range || ''" :disabled="busy" :aria-label="`${sheet} 临时打印范围`"
                            placeholder="例如 B2:F20" maxlength="24" @input="setRange(sheet, $event.target.value.trim())">
                    </label>
                    <WorkbookPrintLayoutFields :model-value="options(sheet)" :sheet="sheet" :disabled="busy"
                        @update:model-value="value => update(sheet, value)" />
                    <ElButton v-if="overrides.has(sheet)" size="small" :disabled="busy" @click="update(sheet, {})">使用保存设置</ElButton>
                    <p v-if="workbookPrintAreaError(options(sheet).range)" class="document-dialog__error" role="alert">
                        {{ workbookPrintAreaError(options(sheet).range) }}
                    </p>
                </details>
            </li>
        </ol>
        <p class="form-help">选择 2 至 {{ limit }} 张表，PDF 按清单顺序合并。</p>
        <ElButton :disabled="busy || disabled || selected.length < 2 || invalidRange"
            @click="emit('prepare', snapshotOptions())">生成合并打印预览</ElButton>
        <ElButton v-if="overrides.size" :disabled="busy || disabled || selected.length < 2 || invalidRange"
            @click="emit('copy-layout', snapshotOptions())">下载多表打印设置副本</ElButton>
        <ElButton v-if="canSave && overrides.size" :disabled="busy || disabled || selected.length < 2 || invalidRange"
            @click="emit('save-layout', snapshotOptions())">保存并编辑多表副本</ElButton>
    </details>
</template>

<script setup>
import { computed, reactive, ref } from 'vue';
import { ElButton } from 'element-plus';
import { workbookPrintAreaError } from '@/utils/workbookPrintOptions.js';
import WorkbookPrintLayoutFields from './WorkbookPrintLayoutFields.vue';

/** 选中顺序与按钮调整共同决定合并打印的物理页顺序。@author WangYunL */
defineProps({
    sheets: { type: Array, required: true },
    busy: Boolean,
    disabled: Boolean,
    canSave: Boolean
});
const emit = defineEmits(['prepare', 'copy-layout', 'save-layout', 'change']);
const limit = 12;
const selected = ref([]);
const panel = ref(null);
const overrides = reactive(new Map());
const commonTitles = ref({});
const emptyOptions = {};
const invalidRange = computed(() => selected.value.some(sheet => workbookPrintAreaError(options(sheet).range)));

function options(sheet) {
    return overrides.get(sheet) ?? emptyOptions;
}

/** 临时配置按工作表保存，调整顺序时配置随表保留。@author WangYunL */
function update(sheet, values) {
    setOverride(sheet, values);
    emit('change');
}

function setOverride(sheet, values) {
    const active = Object.fromEntries(Object.entries(values).filter(([, value]) => value));
    if (Object.keys(active).length) overrides.set(sheet, active);
    else overrides.delete(sheet);
}

/** 批量仅替换两个标题选项，保留已有范围、纸张和缩放。@author WangYunL */
function applyCommonTitles() {
    for (const sheet of selected.value) {
        const updated = { ...options(sheet) };
        delete updated.repeatRows;
        delete updated.repeatColumns;
        setOverride(sheet, { ...updated, ...commonTitles.value });
    }
    emit('change');
}

function setRange(sheet, range) {
    update(sheet, { ...options(sheet), range });
}

function snapshotOptions() {
    const sheets = [...selected.value];
    const choices = sheets.filter(sheet => overrides.has(sheet)).map(sheet => ({ sheet, ...options(sheet) }));
    return choices.length ? { sheets, overrides: choices } : { sheets };
}

/** 按预设还原合并顺序及每张表自己的临时设置。@author WangYunL */
function applyOptions(options) {
    if (panel.value) panel.value.open = true;
    selected.value = [...options.sheets];
    overrides.clear();
    commonTitles.value = {};
    for (const { sheet, ...settings } of options.overrides ?? []) {
        overrides.set(sheet, settings);
    }
}

function optionsForPreset() {
    return selected.value.length >= 2 && !invalidRange.value ? snapshotOptions() : null;
}

defineExpose({ applyOptions, optionsForPreset });

function toggle(sheet, checked) {
    if (checked) selected.value.push(sheet);
    else {
        selected.value = selected.value.filter(name => name !== sheet);
        overrides.delete(sheet);
    }
    emit('change');
}

function move(index, offset) {
    const updated = [...selected.value];
    const [sheet] = updated.splice(index, 1);
    updated.splice(index + offset, 0, sheet);
    selected.value = updated;
    emit('change');
}
</script>

<style scoped>
.workbook-print-batch { margin: 10px 0; }
.workbook-print-batch summary { cursor: pointer; }
.workbook-print-batch__choices { display: flex; flex-wrap: wrap; gap: 8px 12px; margin-top: 8px; }
.workbook-print-batch__choices label, .workbook-print-batch li span { overflow-wrap: anywhere; }
.workbook-print-batch li { padding-block: 2px; }
.workbook-print-batch li span { margin-inline-end: 8px; }
.workbook-print-batch__options { margin: 4px 0 8px; }
.workbook-print-batch__options input { max-width: 50vw; }
.workbook-print-batch__options .workbook-print-layout-fields { margin: 4px 0; }
</style>
