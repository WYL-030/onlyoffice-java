<template>
    <ElDialog v-model="visible" title="筛选文件大小" class="document-dialog" width="min(490px, calc(100% - 24px))"
        append-to-body destroy-on-close>
        <form class="file-size-filter" @submit.prevent="apply">
            <div class="file-size-filter__presets" role="group" aria-label="常用大小范围">
                <ElButton v-for="preset in presets" :key="preset.label" native-type="button" @click="fill(preset)">
                    {{ preset.label }}
                </ElButton>
            </div>
            <div class="file-size-filter__limits">
                <div v-for="field in fields" :key="field.key" class="file-size-filter__field">
                    <label :for="id + field.key">{{ field.label }}</label>
                    <input :id="id + field.key" v-model="draft[field.key].value" type="text" inputmode="decimal" placeholder="不限"
                        :aria-invalid="Boolean(result.error)" :aria-describedby="result.error ? id + 'error' : id + 'hint'">
                    <select v-model="draft[field.key].unit" :aria-label="field.label + '单位'">
                        <option v-for="unit in libraryFileSizeUnits" :key="unit" :value="unit">{{ unit }}</option>
                    </select>
                </div>
            </div>
            <p :id="id + 'hint'" class="form-help">每级按 1024 换算，包含上下限。留空表示该侧不限。</p>
            <p v-if="result.error" :id="id + 'error'" class="document-dialog__error" role="alert">{{ result.error }}</p>
            <p v-else class="form-help" role="status">筛选范围 · {{ describeLibraryFileSize(result.range) || '不限大小' }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="fill({ min: null, max: null })">清除大小</ElButton>
                <ElButton native-type="button" @click="visible = false">取消</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="Boolean(result.error)">应用筛选</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, reactive, ref, useId } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { describeLibraryFileSize, libraryFileSizeInput, libraryFileSizeUnits, parseLibraryFileSizes } from '@/utils/libraryFileSizes.js';

/** 两端分别选单位，快捷范围与清除操作只更新草稿。@author WangYunL @date 2026-12-19 */
const emit = defineEmits(['apply']);
const id = useId();
const visible = ref(false);
const fields = [{ key: 'min', label: '最小值' }, { key: 'max', label: '最大值' }];
const draft = reactive({ min: libraryFileSizeInput(null), max: libraryFileSizeInput(null) });
const megabyte = 1024 ** 2;
const presets = [
    { label: '1 MB 以内', min: null, max: megabyte },
    { label: '1–10 MB', min: megabyte, max: 10 * megabyte },
    { label: '10 MB 及以上', min: 10 * megabyte, max: null }
];
const result = computed(() => {
    try {
        return { range: parseLibraryFileSizes(draft) };
    } catch (failure) {
        return { error: failure.message };
    }
});

/**
 * 从字节边界填入可精确还原的大小和单位。
 * @param {{min: number|null, max: number|null}} range 已应用条件或常用范围。
 * @returns {void} 更新弹窗草稿。
 * @author WangYunL
 * @date 2026-12-19
 */
function fill({ min, max }) {
    draft.min = libraryFileSizeInput(min);
    draft.max = libraryFileSizeInput(max);
}

/**
 * 用文件库的当前条件打开筛选弹窗，放弃上一次未应用的输入。
 * @param {{min: number|null, max: number|null}} range 当前整数字节条件。
 * @returns {void} 展示新的筛选草稿。
 * @author WangYunL
 * @date 2026-12-19
 */
function show(range) {
    fill(range);
    visible.value = true;
}

/**
 * 提交已通过校验的大小条件。
 * @returns {void} 通过 apply 事件传递整数字节上下限并关闭弹窗。
 * @author WangYunL
 * @date 2026-12-19
 */
function apply() {
    if (!result.value.range) return;
    emit('apply', result.value.range);
    visible.value = false;
}

defineExpose({ show });
</script>

<style scoped>
.file-size-filter { display: grid; gap: 12px; min-width: 0; }
.file-size-filter p { margin: 0; overflow-wrap: anywhere; }
.file-size-filter__presets { display: flex; flex-wrap: wrap; gap: 8px; }
.file-size-filter__presets :deep(.el-button) { margin: 0; }
.file-size-filter__limits { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 175px), 1fr)); gap: 12px; }
.file-size-filter__field { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 5px; }
.file-size-filter__field label { grid-column: 1 / -1; }
.file-size-filter__field :is(input, select) {
    min-width: 0; padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 6px;
    color: var(--office-ink); background: var(--office-surface);
}
</style>
