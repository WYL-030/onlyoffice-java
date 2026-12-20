<template>
    <div class="word-comments">
        <div class="word-comments-filters">
            <label>搜索批注 <input v-model.trim="query" type="search" placeholder="作者或讨论文字"></label>
            <label>状态
                <select v-model="state">
                    <option value="">全部</option>
                    <option value="open">未解决</option>
                    <option value="resolved">已解决</option>
                </select>
            </label>
            <ElButton :disabled="!matches.length" @click="exportCsv">导出批注清单 CSV</ElButton>
        </div>
        <p class="form-help" role="status">共 {{ entries.length }} 条批注讨论，当前显示 {{ matches.length }} 条。</p>
        <p v-if="!matches.length" class="form-help">没有符合筛选的批注。</p>
        <ol v-else class="word-comment-results">
            <li v-for="item in matches" :key="item.id">
                <header>
                    <strong>{{ item.author || '未署名' }}</strong>
                    <small>{{ label(item) }} · {{ item.paragraph ? '第 ' + item.paragraph + ' 段' : '无正文锚点' }}</small>
                    <ElButton v-if="item.paragraph" link :disabled="disabled" @click="emit('locate', item)">定位原文</ElButton>
                </header>
                <p>{{ item.text || '空批注' }}</p>
                <details v-if="item.replyCount">
                    <summary>回复（{{ item.replyCount }}）</summary>
                    <div v-for="(reply, index) in item.replies" :key="index" class="word-comment-reply">
                        <strong>{{ reply.author || '未署名' }}</strong>
                        <p>{{ reply.text }}</p>
                    </div>
                    <small v-if="item.replyCount > item.replies.length">显示前 {{ item.replies.length }} 条回复</small>
                </details>
            </li>
        </ol>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 以根批注为单位展示、筛选和导出讨论。@author WangYunL */
const props = defineProps({ entries: { type: Array, required: true }, filename: { type: String, required: true }, disabled: Boolean });
const emit = defineEmits(['locate']);
const query = defineModel('query', { type: String, default: '' });
const state = defineModel('state', { type: String, default: '' });
const matches = computed(() => {
    const key = query.value.toLocaleLowerCase();
    return props.entries.filter(item => {
        const status = !state.value || item.resolved === (state.value === 'resolved');
        return status && (!key || [item, ...item.replies].some(message =>
            (message.author + ' ' + message.text).toLocaleLowerCase().includes(key)));
    });
});

function label(item) {
    return item.resolved ? '已解决' : '未解决';
}

function exportCsv() {
    const rows = matches.value.map(item => [item.author || '未署名', label(item), item.paragraph || '',
        item.text, item.replyCount, item.replies.map(reply => (reply.author || '未署名') + '：' + reply.text).join('\n')]);
    const csv = encodeComparisonCsv([['作者', '状态', '正文段落', '批注', '回复总数', '回复摘要'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(props.filename, '-批注清单.csv'));
}
</script>

<style scoped>
.word-comments-filters, .word-comment-results header { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 10px; }
.word-comments-filters label { display: flex; align-items: center; gap: 4px; }
.word-comments-filters select, .word-comments-filters input { max-width: 140px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.word-comment-results { max-height: 41vh; overflow: auto; padding: 0; margin: 0; list-style: none; border: 1px solid var(--office-line); border-radius: 8px; }
.word-comment-results li { padding: 9px; overflow-wrap: anywhere; }
.word-comment-results li + li { border-top: 1px solid var(--office-line); }
.word-comment-results small { color: var(--office-muted); }
.word-comment-results p { margin: 5px 0; white-space: pre-wrap; }
.word-comment-reply { padding: 5px 0 0 10px; border-left: 2px solid var(--office-line); }
</style>
