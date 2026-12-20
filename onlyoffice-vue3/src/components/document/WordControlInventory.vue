<template>
    <section class="word-controls" aria-label="内容控件检查">
        <div class="control-filters">
            <label>搜索控件 <input v-model.trim="query" type="search" placeholder="标题、标记、类型或绑定路径"></label>
            <label>部位 <select v-model="scope">
                <option value="">全部</option>
                <option v-for="option in scopes" :key="option">{{ option }}</option>
            </select></label>
            <label>状态 <select v-model="state">
                <option value="">全部</option>
                <option value="untagged">无标记</option>
                <option value="shared">共用标记</option>
                <option value="placeholder">显示占位</option>
                <option value="locked">有锁定设置</option>
                <option value="bound">已配置绑定</option>
            </select></label>
            <ElButton :disabled="!matched.length" @click="download">导出控件清单 CSV</ElButton>
        </div>
        <p role="status" class="form-help">当前显示 {{ matched.length }} / {{ entries.length }} 个控件<template
            v-if="matched.length > pageSize">，第 {{ page }} / {{ pageCount }} 页</template>。</p>
        <p v-if="!matched.length" class="form-help">{{ entries.length ? '没有符合当前筛选的控件。' : '已保存文件中没有检测到内容控件。' }}</p>
        <ol v-else class="control-results">
            <li v-for="entry in shown" :key="entry.number">
                <div class="control-description">
                    <strong>{{ entry.title || entry.type }}</strong>
                    <small>{{ location(entry) }} · {{ entry.placement }} · {{ entry.type }}</small>
                    <span>标记 <code v-if="entry.tag">{{ entry.tag }}</code><template v-else>无</template>
                        <template v-if="tagCounts.get(entry.tag) > 1"> · {{ tagCounts.get(entry.tag) }} 个控件共用</template>
                    </span>
                    <small>{{ flags(entry) }}</small>
                    <span v-if="entry.bindingPath">绑定路径 <code>{{ entry.bindingPath }}</code></span>
                    <span v-if="entry.extendedBindingPath">扩展绑定路径 <code>{{ entry.extendedBindingPath }}</code></span>
                </div>
                <ElButton v-if="entry.locatable" link :disabled="disabled" @click="emit('locate', entry)">定位原文</ElButton>
            </li>
        </ol>
        <div v-if="pageCount > 1" class="control-paging">
            <ElButton :disabled="page <= 1" @click="page--">上一页</ElButton>
            <ElButton :disabled="page >= pageCount" @click="page++">下一页</ElButton>
        </div>
    </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 共用标记按整份文档的原值计数，筛选与导出使用同一批结果。@author WangYunL */
const props = defineProps({ entries: { type: Array, required: true }, filename: { type: String, required: true }, disabled: Boolean });
const emit = defineEmits(['locate']);
const query = defineModel('query', { type: String, default: '' });
const scope = defineModel('scope', { type: String, default: '' });
const state = defineModel('state', { type: String, default: '' });
const page = ref(1);
const pageSize = 40;
const scopes = computed(() => [...new Set(props.entries.map(entry => entry.scope))]);
const tagCounts = computed(() => {
    const counts = new Map();
    for (const { tag } of props.entries) {
        if (tag) counts.set(tag, (counts.get(tag) || 0) + 1);
    }
    return counts;
});
const states = {
    untagged: entry => !entry.tag,
    shared: entry => tagCounts.value.get(entry.tag) > 1,
    placeholder: entry => entry.placeholder,
    locked: entry => entry.lock !== '未锁定',
    bound: entry => entry.bound,
};
const matched = computed(() => {
    const key = query.value.toLocaleLowerCase();
    return props.entries.filter(entry => (!scope.value || entry.scope === scope.value) &&
        (!state.value || states[state.value](entry)) &&
        [entry.title, entry.tag, entry.type, entry.bindingPath, entry.extendedBindingPath].some(value => value.toLocaleLowerCase().includes(key)));
});
const pageCount = computed(() => Math.ceil(matched.value.length / pageSize));
const shown = computed(() => matched.value.slice((page.value - 1) * pageSize, page.value * pageSize));
watch([query, scope, state, () => props.entries], () => { page.value = 1; });

function location(entry) {
    return entry.scope + (entry.paragraph ? ' · 第 ' + entry.paragraph + ' 段' : '');
}

function flags(entry) {
    return [entry.lock, entry.placeholder && '显示占位', entry.bound && '已配置绑定'].filter(Boolean).join(' · ');
}

function download() {
    const rows = matched.value.map(entry => [entry.number, entry.scope, entry.paragraph || '', entry.placement,
        entry.type, entry.title, entry.tag, tagCounts.value.get(entry.tag) || '', entry.lock, entry.placeholder ? '是' : '否',
        entry.bound ? '是' : '否', entry.bindingPath, entry.extendedBindingPath]);
    const header = ['序号', '部位', '段落', '放置范围', '类型', '标题', '标记', '使用该标记的控件数',
        '锁定设置', '显示占位', '已配置绑定', '绑定路径', '扩展绑定路径'];
    const csv = encodeComparisonCsv([header, ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(props.filename, '-控件清单.csv'));
}
</script>

<style scoped>
.control-filters, .control-paging { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.control-filters label { display: flex; align-items: center; gap: 5px; }
.control-filters input, .control-filters select {
    max-width: 175px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px;
    background: var(--office-surface); color: inherit;
}
.control-results { list-style: none; padding: 0; margin: 0; max-height: 42vh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.control-results li { display: flex; justify-content: space-between; align-items: start; gap: 8px; padding: 9px; }
.control-results li + li { border-top: 1px solid var(--office-line); }
.control-description { min-width: 0; display: grid; gap: 2px; overflow-wrap: anywhere; }
.control-description small { color: var(--office-muted); }
.control-paging { justify-content: end; margin-top: 8px; }
</style>
