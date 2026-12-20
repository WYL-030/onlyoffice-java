<template>
    <div class="filter-presets" role="group" aria-label="Word 筛选预设">
        <label>筛选预设
            <select ref="presetSelect" v-model="selected" aria-label="选择筛选预设" @change="notice = ''">
                <option value="">请选择预设</option>
                <optgroup label="常用预设">
                    <option v-for="preset in builtIns" :key="preset.id" :value="preset.id">{{ preset.name }}</option>
                </optgroup>
                <optgroup v-if="saved.length" label="我的预设">
                    <option v-for="preset in saved" :key="preset.id" :value="preset.id">{{ preset.name }}</option>
                </optgroup>
            </select>
        </label>
        <div class="filter-presets__actions">
            <button type="button" :disabled="!current || needsReview" @click="apply">应用预设</button>
            <button ref="nameButton" type="button" :aria-expanded="naming" :aria-controls="nameFormId" @click="toggleNameForm">保存当前条件</button>
            <template v-if="isCustom">
                <button type="button" @click="update">更新所选预设</button>
                <button type="button" @click="remove">删除所选预设</button>
            </template>
        </div>
        <form :id="nameFormId" v-show="naming" class="filter-presets__name" @submit.prevent="save" @keydown.esc.stop.prevent="closeNameForm">
            <label>预设名称 <input ref="nameInput" v-model.trim="name" maxlength="40" required /></label>
            <button type="submit">保存预设</button>
        </form>
        <p v-if="needsReview" role="status">核对记录就绪后可应用该预设。</p>
        <p v-if="notice" role="status">{{ notice }}</p>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, useId } from 'vue';
import { readWordFilterPresets, wordFilterPresetCriteria, wordFilterPresetId, wordFilterPresetName,
    wordFilterPresetsKey, writeWordFilterPresets } from '@/utils/wordCompareFilterPresets.js';

/** 当前文档的搜索词、章节及核对记录不写入预设。@author WangYunL */
const props = defineProps({ criteria: { type: Object, required: true }, reviewReady: Boolean });
const emit = defineEmits(['apply']);
const builtIns = [
    { id: 'numbers', name: '数字改动', criteria: wordFilterPresetCriteria({ numbersOnly: true }) },
    { id: 'pending', name: '未核对改动', criteria: wordFilterPresetCriteria({ reviewState: 'pending' }) }
];
const records = shallowRef(readWordFilterPresets());
const selected = ref('');
const naming = ref(false);
const name = ref('');
const nameInput = ref(null);
const nameButton = ref(null);
const presetSelect = ref(null);
const nameFormId = useId();
const notice = ref('');
const saved = computed(() => records.value.map(preset => ({ ...preset, id: wordFilterPresetId(preset.name) })));
const current = computed(() => [...builtIns, ...saved.value].find(preset => preset.id === selected.value));
const isCustom = computed(() => current.value?.id.startsWith('saved:'));
const needsReview = computed(() => Boolean(current.value && current.value.criteria.reviewState !== 'all' && !props.reviewReady));

function reload() {
    records.value = readWordFilterPresets();
    if (!current.value) selected.value = '';
}

function storageChanged(event) {
    if (!event.key || event.key === wordFilterPresetsKey) reload();
}

function commit(next) {
    try {
        writeWordFilterPresets(next);
        reload();
        return true;
    } catch {
        notice.value = '浏览器无法保存筛选预设。';
        return false;
    }
}

async function toggleNameForm() {
    naming.value = !naming.value;
    notice.value = '';
    if (naming.value) {
        await nextTick();
        nameInput.value?.focus();
    }
}

function closeNameForm() {
    naming.value = false;
    nameButton.value?.focus();
}

function apply() {
    if (!current.value || needsReview.value) return;
    emit('apply', current.value.criteria);
    notice.value = '已应用「' + current.value.name + '」。';
}

function save() {
    const title = wordFilterPresetName(name.value);
    if (!title) return;
    const id = wordFilterPresetId(title);
    const latest = readWordFilterPresets();
    if (latest.some(preset => wordFilterPresetId(preset.name) === id)) {
        notice.value = '预设名称已存在，可选中该预设并更新。';
        return;
    }
    if (!commit([...latest, { name: title, criteria: wordFilterPresetCriteria(props.criteria) }])) return;
    selected.value = id;
    naming.value = false;
    name.value = '';
    notice.value = '已保存「' + title + '」。';
    presetSelect.value?.focus();
}

function update() {
    if (!isCustom.value) return;
    const id = selected.value;
    const latest = readWordFilterPresets();
    if (!latest.some(preset => wordFilterPresetId(preset.name) === id)) {
        reload();
        notice.value = '该预设已移除。';
        return;
    }
    const criteria = wordFilterPresetCriteria(props.criteria);
    if (commit(latest.map(preset => wordFilterPresetId(preset.name) === id ? { ...preset, criteria } : preset))) {
        notice.value = '已更新所选预设。';
    }
}

function remove() {
    if (!isCustom.value) return;
    const id = selected.value;
    if (commit(readWordFilterPresets().filter(preset => wordFilterPresetId(preset.name) !== id))) {
        notice.value = '已删除所选预设。';
        presetSelect.value?.focus();
    }
}

onMounted(() => window.addEventListener('storage', storageChanged));
onBeforeUnmount(() => window.removeEventListener('storage', storageChanged));
</script>

<style scoped>
/* 提供紧凑的预设控件，沿用差异清单的基本表单外观。@author WangYunL */
.filter-presets { display: grid; gap: 5px; padding: 5px 12px; font-size: 12px; color: var(--office-muted); }
.filter-presets label { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: 6px; }
.filter-presets :is(select, input) { min-width: 0; max-width: 100%; }
.filter-presets__actions { display: flex; flex-wrap: wrap; gap: 4px; }
.filter-presets__name { display: flex; gap: 5px; align-items: center; min-width: 0; }
.filter-presets__name label { flex: 1; min-width: 0; }
.filter-presets__name button { flex: none; }
.filter-presets p { margin: 0; overflow-wrap: anywhere; }
</style>
