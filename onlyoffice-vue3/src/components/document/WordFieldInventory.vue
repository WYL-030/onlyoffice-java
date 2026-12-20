<template>
    <div class="word-fields">
        <div class="word-field-filters">
            <label>搜索域 <input v-model.trim="query" type="search" placeholder="域类型或指令"></label>
            <label>位置<select v-model="scope">
                <option value="">全部</option>
                <option v-for="option in scopes" :key="option">{{ option }}</option>
            </select></label>
            <label>状态<select v-model="state">
                <option value="">全部</option>
                <option value="dirty">标记待更新</option>
                <option value="locked">已锁定</option>
            </select></label>
            <ElButton :disabled="!matches.length" @click="download">导出域清单 CSV</ElButton>
        </div>
        <p class="form-help" role="status">当前显示 {{ matches.length }} / {{ entries.length }} 个域。状态来自已保存文件。</p>
        <p v-if="!matches.length" class="form-help">没有符合当前筛选的域。</p>
        <ol v-else class="word-field-results">
            <li v-for="entry in matches" :key="entry.number">
                <div>
                    <strong>{{ entry.type }}</strong>
                    <small>{{ entry.scope }} · 第 {{ entry.paragraph }} 段 · {{ status(entry) }}</small>
                    <code>{{ entry.instruction }}</code>
                </div>
                <ElButton v-if="entry.locatable" link :disabled="disabled" @click="emit('locate', entry)">定位原文</ElButton>
            </li>
        </ol>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 域状态和指令均按保存的文件展示，查看过程不触发重新计算。@author WangYunL */
const props = defineProps({ entries: { type: Array, required: true }, filename: { type: String, required: true }, disabled: Boolean });
const emit = defineEmits(['locate']);
const query = defineModel('query', { type: String, default: '' });
const scope = defineModel('scope', { type: String, default: '' });
const state = defineModel('state', { type: String, default: '' });
const scopes = computed(() => [...new Set(props.entries.map(entry => entry.scope))]);
const matches = computed(() => props.entries.filter(entry => (!scope.value || entry.scope === scope.value) &&
    (!state.value || entry[state.value]) && (entry.type + ' ' + entry.instruction).toLocaleLowerCase().includes(query.value.toLocaleLowerCase())));

function status(entry) {
    return [entry.locked ? '已锁定' : '可更新', entry.dirty ? '标记待更新' : '未标记待更新'].join(' · ');
}

function download() {
    const rows = matches.value.map(entry => [entry.number, entry.scope, entry.paragraph, entry.type, entry.instruction, status(entry)]);
    const csv = encodeComparisonCsv([['序号', '位置', '段落', '类型', '域指令', '状态'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(props.filename, '-域清单.csv'));
}
</script>

<style scoped>
.word-field-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 10px; }
.word-field-filters label { display: flex; align-items: center; gap: 4px; }
.word-field-filters input, .word-field-filters select { max-width: 140px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.word-field-results { list-style: none; padding: 0; margin: 0; max-height: 42vh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.word-field-results li { display: flex; align-items: start; justify-content: space-between; gap: 8px; padding: 9px; overflow-wrap: anywhere; }
.word-field-results li + li { border-top: 1px solid var(--office-line); }
.word-field-results small, .word-field-results code { display: block; }
.word-field-results small { color: var(--office-muted); }
</style>
