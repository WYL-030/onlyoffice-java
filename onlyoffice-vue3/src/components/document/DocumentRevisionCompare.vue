<template>
    <section class="revision-compare" aria-labelledby="revision-compare-title">
        <h4 id="revision-compare-title">比较两个版本</h4>
        <div class="revision-sides">
            <label>左侧原稿
                <select v-model="original" :disabled="disabled">
                    <option v-for="choice in choices" :key="choice.key" :value="choice.key">{{ choice.label }}</option>
                </select>
            </label>
            <label>右侧新版
                <select v-model="revised" :disabled="disabled">
                    <option v-for="choice in choices" :key="choice.key" :value="choice.key">{{ choice.label }}</option>
                </select>
            </label>
        </div>
        <div class="revision-compare__footer">
            <span v-if="original === revised" class="form-help" role="status">请选择不同的版本。</span>
            <ElButton native-type="button" :disabled="disabled || original === revised" @click="swap">交换左右</ElButton>
            <ElButton native-type="button" type="primary" :disabled="disabled || !canCompare" @click="openComparison">查看差异</ElButton>
        </div>
    </section>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton } from 'element-plus';

/** 独立保存两个版本的方向，返回记录后可以继续调整选择。@author WangYunL */
const props = defineProps({
    choices: { type: Array, required: true },
    disabled: Boolean
});
const emit = defineEmits(['compare']);
const recentChange = props.choices.find(choice => choice.digest && !choice.currentContent);
const original = ref(recentChange?.key || props.choices[1]?.key || '');
const revised = ref(props.choices[0]?.key || '');
const left = computed(() => props.choices.find(choice => choice.key === original.value));
const right = computed(() => props.choices.find(choice => choice.key === revised.value));
const canCompare = computed(() => left.value && right.value && original.value !== revised.value);

function swap() {
    [original.value, revised.value] = [revised.value, original.value];
}

function openComparison() {
    if (canCompare.value && !props.disabled) emit('compare', left.value, right.value);
}
</script>

<style scoped>
/* 比较方向与操作放在记录列表上方，窄屏选择框可分行。@author WangYunL */
.revision-compare { display: grid; gap: 9px; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.revision-compare h4 { margin: 0; font-size: 14px; }
.revision-sides { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.revision-sides label { display: grid; gap: 4px; min-width: 0; }
.revision-sides select { min-width: 0; width: 100%; background: var(--office-surface); color: var(--office-ink); }
.revision-compare__footer { display: flex; flex-wrap: wrap; justify-content: flex-end; align-items: center; gap: 8px; }
.revision-compare__footer :deep(.el-button) { margin: 0; }
@media (max-width: 540px) { .revision-sides { grid-template-columns: minmax(0, 1fr); } }
</style>
