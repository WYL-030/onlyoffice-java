<template>
    <div class="word-links">
        <div class="word-links-filters">
            <label>搜索链接 <input v-model.trim="query" type="search" placeholder="文字或地址"></label>
            <label>类型
                <select v-model="kind" aria-label="超链接类型">
                    <option value="">全部</option>
                    <option value="external">外部链接</option>
                    <option value="document">文档内部</option>
                    <option value="review">待核对</option>
                </select>
            </label>
            <label>位置
                <select v-model="scope" aria-label="超链接位置">
                    <option value="">全部位置</option>
                    <option v-for="item in scopes" :key="item" :value="item">{{ item }}</option>
                </select>
            </label>
            <ElButton :disabled="!matches.length" @click="exportCsv">导出链接清单 CSV</ElButton>
            <!-- 副本针对全文，清单筛选用于核对链接。@author WangYunL -->
            <ElButton :disabled="disabled" @click="emit('external-copy')">下载去除外链副本</ElButton>
        </div>
        <p class="form-help" role="status">当前显示 {{ matches.length }} / {{ entries.length }} 项链接。去除外链副本应用于全文。</p>
        <p v-if="!matches.length" class="form-help">没有符合当前筛选的链接。</p>
        <ol v-else class="word-link-results">
            <li v-for="link in matches" :key="link.number">
                <div>
                    <strong>{{ link.text || '无显示文字' }}</strong>
                    <small>{{ location(link) }} · 第 {{ link.paragraph }} 段 · {{ link.source }} · {{ link.status }}</small>
                    <span v-if="link.address">{{ link.address }}</span>
                    <details v-if="link.details"><summary>链接详情</summary><small>{{ link.details }}</small></details>
                </div>
                <ElButton v-if="link.bookmark" link :disabled="disabled" @click="emit('bookmark', link.bookmark)">定位目标书签</ElButton>
            </li>
        </ol>
    </div>
</template>

<script setup>
import { computed } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 链接清单按只读文本展示，只有已匹配的内部书签提供定位。@author WangYunL */
const props = defineProps({ entries: { type: Array, required: true }, filename: { type: String, required: true }, disabled: Boolean });
const emit = defineEmits(['bookmark', 'external-copy']);
const query = defineModel('query', { type: String, default: '' });
const kind = defineModel('kind', { type: String, default: '' });
const scope = defineModel('scope', { type: String, default: '' });
const location = link => link.scope || '正文';
const scopes = computed(() => [...new Set(props.entries.map(location))]);
const matches = computed(() => {
    const key = query.value.toLocaleLowerCase();
    return props.entries.filter(link => {
        const relevant = kind.value === 'review' ? (link.kind === 'external' ? !link.address : !link.bookmark)
            : !kind.value || link.kind === kind.value;
        return relevant && (!scope.value || location(link) === scope.value)
            && (link.text + ' ' + link.address).toLocaleLowerCase().includes(key);
    });
});

function exportCsv() {
    const rows = matches.value.map(link => [
        link.number, location(link), link.paragraph, link.text, link.kind === 'external' ? '外部' : '内部', link.address, link.source, link.status
    ]);
    const data = encodeComparisonCsv([['序号', '位置', '段落', '显示文字', '类型', '地址或书签', '来源', '检查结果'], ...rows]);
    downloadComparisonBlob(new Blob([data], { type: 'text/csv;charset=utf-8' }), comparisonExportName(props.filename, '-链接清单.csv'));
}
</script>

<style scoped>
.word-links-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 10px; }
.word-links-filters label { display: flex; align-items: center; gap: 4px; }
.word-links-filters select, .word-links-filters input { max-width: 145px; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
.word-link-results { max-height: 41vh; overflow: auto; padding: 0; margin: 0; list-style: none; border: 1px solid var(--office-line); border-radius: 8px; }
.word-link-results li { display: flex; align-items: start; justify-content: space-between; gap: 6px; padding: 8px; overflow-wrap: anywhere; }
.word-link-results li + li { border-top: 1px solid var(--office-line); }
.word-link-results small, .word-link-results span { display: block; }
.word-link-results small { color: var(--office-muted); }
</style>
