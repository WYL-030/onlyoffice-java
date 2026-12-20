<template>
    <div class="word-pictures">
        <div class="word-pictures__filters">
            <label>搜索图片 <input v-model.trim="query" type="search" placeholder="名称、标题或说明"></label>
            <label>位置 <select v-model="scope" aria-label="图片位置">
                <option value="">全部位置</option><option v-for="item in scopes" :key="item">{{ item }}</option>
            </select></label>
            <label>状态 <select v-model="state" aria-label="图片说明状态">
                <option value="">全部状态</option><option value="review">待核对</option>
                <option v-for="(label, code) in labels" :key="code" :value="code">{{ label }}</option>
            </select></label>
            <ElButton :disabled="!matches.length" @click="download">导出图片清单 CSV</ElButton>
            <ElButton v-if="draftCount" :disabled="disabled" @click="emit('review')">核对替代文字（{{ draftCount }}）</ElButton>
        </div>
        <p class="form-help" role="status">显示 {{ matches.length }} / {{ report.entries.length }} 张 · 待核对 {{ reviewCount }} 张</p>
        <p v-if="report.truncated" class="form-help">仅检查前 {{ report.entries.length }} 张图片。</p>
        <p v-if="!matches.length" class="form-help">没有符合当前筛选的图片。</p>
        <ol v-else class="word-pictures__results">
            <li v-for="entry in matches" :key="entry.number">
                <div>
                    <strong>{{ entry.name || '图片 ' + entry.number }}</strong>
                    <small>{{ entry.scope }} · 第 {{ entry.paragraph }} 段 · {{ labels[entry.state] }}</small>
                    <span v-if="entry.title">标题 · {{ entry.title }}</span>
                    <span v-if="entry.description">说明 · {{ entry.description }}</span>
                </div>
                <div class="word-pictures__actions">
                    <ElButton v-if="entry.canEditDescription" link type="primary" :disabled="disabled" @click="emit('describe', entry)">填写替代文字</ElButton>
                    <ElButton v-if="entry.locatable" link :disabled="disabled" @click="emit('locate', entry)">定位所在段落</ElButton>
                </div>
            </li>
        </ol>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 筛选和 CSV 使用相同清单，定位仅使用服务器提供的正文段落。@author WangYunL */
const props = defineProps({
    report: { type: Object, required: true },
    filename: { type: String, required: true },
    draftCount: { type: Number, default: 0 },
    disabled: Boolean
});
const emit = defineEmits(['locate', 'describe', 'review']);
const query = defineModel('query', { type: String, default: '' });
const scope = defineModel('scope', { type: String, default: '' });
const state = defineModel('state', { type: String, default: '' });
const labels = { missing: '缺少说明', 'title-only': '仅有标题', described: '已有说明', decorative: '装饰图片' };
const needsReview = entry => entry.state === 'missing' || entry.state === 'title-only';
const scopes = computed(() => [...new Set(props.report.entries.map(entry => entry.scope))]);
const reviewCount = computed(() => props.report.entries.filter(needsReview).length);
const matches = computed(() => {
    const key = query.value.toLocaleLowerCase();
    return props.report.entries.filter(entry => {
        const statusMatches = state.value === 'review' ? needsReview(entry) : !state.value || entry.state === state.value;
        return statusMatches && (!scope.value || entry.scope === scope.value)
            && [entry.name, entry.title, entry.description].some(value => value.toLocaleLowerCase().includes(key));
    });
});

function download() {
    const rows = matches.value.map(entry => [entry.number, entry.scope, entry.paragraph, entry.name, entry.title,
        entry.description, labels[entry.state]]);
    const csv = encodeComparisonCsv([['序号', '位置', '段落', '图片名', '标题', '说明', '状态'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(props.filename, '-图片说明.csv'));
}
</script>

<style scoped>
.word-pictures__filters { display: flex; flex-wrap: wrap; gap: 7px 10px; align-items: center; }
.word-pictures__filters :is(input, select) { max-width: 145px; padding: 5px; color: inherit; background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.word-pictures__results { list-style: none; padding: 0; margin: 0; max-height: 42dvh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.word-pictures__results li { display: flex; align-items: start; justify-content: space-between; gap: 8px; padding: 8px; overflow-wrap: anywhere; }
.word-pictures__results li + li { border-top: 1px solid var(--office-line); }
.word-pictures__results :is(small, span) { display: block; }
.word-pictures__results small { color: var(--office-muted); }
.word-pictures__actions { display: flex; gap: 4px 8px; flex-wrap: wrap; }
.word-pictures__actions :deep(.el-button) { margin: 0; }
</style>
