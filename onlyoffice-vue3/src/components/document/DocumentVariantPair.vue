<template>
    <div class="variant-pair">
        <label>原稿<select v-model="original">
            <option v-for="(file, index) in files" :key="file.id" :value="file.id" :disabled="file.id === revised">
                {{ option(file, index) }}
            </option>
        </select></label>
        <label>新版<select v-model="revised">
            <option v-for="(file, index) in files" :key="file.id" :value="file.id" :disabled="file.id === original">
                {{ option(file, index) }}
            </option>
        </select></label>
        <ElButton @click="swap">交换两侧</ElButton>
        <ElButton type="primary" :disabled="original === revised" @click="emit('compare', original, revised)">比较这两份</ElButton>
    </div>
</template>

<script setup>
import { ref } from 'vue';
import { ElButton } from 'element-plus';
import { formatDate, formatSize } from '@/utils/format.js';

/** 按更新时间初选两端，最终比较方向由用户确认。@author WangYunL */
const props = defineProps({ files: { type: Array, required: true } });
const emit = defineEmits(['compare']);
const original = ref(props.files[0].id);
const revised = ref(props.files.at(-1).id);

function swap() {
    [original.value, revised.value] = [revised.value, original.value];
}

function option(file, index) {
    return '第 ' + (index + 1) + ' 份 · ' + formatDate(file.updatedAt) + ' · ' + formatSize(file.size);
}
</script>

<style scoped>
.variant-pair { display: flex; align-items: end; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
.variant-pair label { display: grid; flex: 1 1 190px; min-width: 0; gap: 3px; }
.variant-pair select { width: 100%; min-width: 0; padding: 5px; background: var(--office-surface); color: inherit; border: 1px solid var(--office-line); border-radius: 5px; }
.variant-pair :deep(.el-button) { margin-left: 0; }
</style>
