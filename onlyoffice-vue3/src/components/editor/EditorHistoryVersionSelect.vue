<template>
    <div class="history-source">
        <span>{{ label }}</span>
        <ElSelect :model-value="modelValue" :aria-label="label" class="history-source__select" filterable
            :clearable="clearable" :filter-method="updateQuery" placeholder="输入关键词筛选"
            no-match-text="没有匹配的版本" no-data-text="没有匹配的版本"
            popper-class="history-version-popper" :fit-input-width="false" :popper-options="popperOptions"
            @update:model-value="$emit('update:modelValue', $event || '')" @visible-change="resetQuery">
            <ElOption v-for="option in matches" :key="option.digest" :value="option.digest" :label="option.label">
                <div class="history-version">
                    <strong>{{ option.label }}</strong>
                    <span>{{ [option.date, option.version ? option.author : null].filter(Boolean).join(' · ') }}</span>
                    <span v-if="option.note">{{ option.note }}</span>
                </div>
            </ElOption>
        </ElSelect>
    </div>
</template>

<script setup>
import { ElOption, ElSelect } from 'element-plus';
import { computed, ref } from 'vue';

/** 版本筛选只影响候选项，选稿继续用不可变摘要标识。@author WangYunL */
const props = defineProps({ modelValue: String, label: String, options: Array, clearable: Boolean });
defineEmits(['update:modelValue']);
const query = ref('');
const popperOptions = { modifiers: [{ name: 'preventOverflow', options: { padding: 12 } }] };

function normalize(value) {
    return value.normalize('NFKC').toLocaleLowerCase();
}

const items = computed(() => props.options.map(option => {
    const number = option.version ? `版本 ${option.version}` : '当前打开的版本';
    const name = option.name || option.uploadName;
    const label = name ? `${number} · ${name}` : number;
    const searchable = normalize([label, number.replace(' ', ''), option.uploadName, option.date,
        option.created, option.author, option.note].filter(Boolean).join(' '));
    return { ...option, label, searchable };
}));

const matches = computed(() => {
    const words = normalize(query.value).trim().split(/\s+/u).filter(Boolean);
    return items.value.filter(option => words.every(word => option.searchable.includes(word)));
});

function updateQuery(value) {
    query.value = value;
}

function resetQuery(open) {
    if (!open) query.value = '';
}
</script>

<style scoped>
.history-source {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
    color: var(--office-muted);
    font-size: 13px;
}
.history-source > span { white-space: nowrap; }
.history-source__select { width: clamp(150px, 18vw, 242px); }
.history-version {
    display: grid;
    gap: 3px;
    width: min(340px, calc(100vw - 75px));
    padding-block: 5px;
    line-height: 1.35;
    white-space: normal;
    overflow-wrap: anywhere;
}
.history-version span { color: var(--office-muted); font-size: 12px; }
/* 仅覆盖版本下拉框的主题固定行高，让长备注可以完整换行。@author WangYunL */
:global(.el-select__popper.history-version-popper .el-select-dropdown__list .el-select-dropdown__item) {
    display: flex;
    align-items: center;
    height: auto !important;
    min-height: 34px;
    line-height: 1.35 !important;
    white-space: normal;
}
</style>
