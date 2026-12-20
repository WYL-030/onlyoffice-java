<template>
    <details class="csv-column-picker">
        <summary>选择与调整导入列（{{ order.length }} / {{ width }}）</summary>
        <div class="csv-column-picker__list" role="region" aria-label="导入列顺序" tabindex="0">
            <ol>
                <li v-for="(column, index) in order" :key="column">
                    <span><strong>{{ columnLabel(index + 1) }} 列</strong> 来自 {{ sourceLabel(column) }}</span>
                    <ElButton link native-type="button" :disabled="disabled || index === 0"
                        :aria-label="'上移源 ' + columnLabel(column) + ' 列'" @click="move(index, -1)">上移</ElButton>
                    <ElButton link native-type="button" :disabled="disabled || index === order.length - 1"
                        :aria-label="'下移源 ' + columnLabel(column) + ' 列'" @click="move(index, 1)">下移</ElButton>
                    <ElButton link native-type="button" :disabled="disabled || order.length === 1"
                        :aria-label="'移除源 ' + columnLabel(column) + ' 列'" @click="remove(column)">移除</ElButton>
                </li>
            </ol>
        </div>
        <div v-if="available.length" class="csv-column-picker__restore">
            <label>添加源列
                <select v-model="pending" :disabled="disabled" aria-label="选择要添加的源列">
                    <option :value="0" disabled>选择一列</option>
                    <option v-for="column in available" :key="column" :value="column">{{ sourceLabel(column) }}</option>
                </select>
            </label>
            <ElButton native-type="button" :disabled="disabled || !pending" @click="append">添加到末尾</ElButton>
        </div>
        <ElButton link native-type="button" :disabled="disabled || natural" @click="restore">恢复全部列和原顺序</ElButton>
    </details>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton } from 'element-plus';

/** 列标识使用源序号，兼容重复和空白表头，输出使用当前排列。@author WangYunL */
const props = defineProps({
    width: { type: Number, required: true }, headings: { type: Array, default: () => [] },
    columnLabel: { type: Function, required: true }, disabled: Boolean
});
const order = defineModel({ type: Array, required: true });
const pending = ref(0);
const originals = computed(() => Array.from({ length: props.width }, (_, index) => index + 1));
const available = computed(() => originals.value.filter(column => !order.value.includes(column)));
const natural = computed(() => order.value.length === props.width && order.value.every((column, index) => column === index + 1));

function sourceLabel(column) {
    const heading = props.headings[column - 1];
    return '源 ' + props.columnLabel(column) + ' 列' + (heading ? ' · ' + heading : '');
}

function remove(column) {
    order.value = order.value.filter(value => value !== column);
}

function move(index, direction) {
    const copy = [...order.value];
    const other = index + direction;
    [copy[index], copy[other]] = [copy[other], copy[index]];
    order.value = copy;
}

function append() {
    if (available.value.includes(pending.value)) order.value = [...order.value, pending.value];
    pending.value = 0;
}

function restore() {
    order.value = originals.value;
    pending.value = 0;
}
</script>

<style scoped>
.csv-column-picker { padding: 8px 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.csv-column-picker summary { cursor: pointer; }
.csv-column-picker__list { max-height: 24dvh; overflow: auto; }
.csv-column-picker ol { list-style: none; padding: 0; margin: 4px 0; }
.csv-column-picker li, .csv-column-picker__restore { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; }
.csv-column-picker li { padding: 4px 0; border-bottom: 1px solid var(--office-line); }
.csv-column-picker li span { flex: 1 1 160px; overflow-wrap: anywhere; }
.csv-column-picker select { max-width: min(220px, 55vw); }
</style>
