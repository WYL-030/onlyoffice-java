<template>
    <ElDialog v-model="visible" title="PDF 批注对照" class="document-dialog"
        width="min(920px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在扫描批注（{{ scanned }} / {{ total }} 页）…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取 PDF 批注，请关闭后重试。</p>
        <p v-else-if="report?.restricted" role="status">至少一份 PDF 的权限设置限制复制内容，无法比较批注。</p>
        <template v-else-if="report">
            <p v-if="report.partial" role="alert">部分页面未能读取，未配对的批注标为待核对。</p>
            <p v-if="report.rows.length" role="status">{{ changed }} 项有变化<span v-if="uncertain">，{{ uncertain }} 项待核对</span></p>
            <div v-if="report.rows.length" class="comment-compare-tools">
                <label>查找批注 <input v-model.trim="query" type="search" maxlength="160"></label>
                <label><input v-model="hideSame" type="checkbox"> 隐藏相同批注</label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="rows.length" class="comment-compare-scroll">
                <table class="comment-compare-table" aria-label="原稿和新版 PDF 批注">
                    <thead>
                        <tr>
                            <th scope="col">批注变化</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in rows" :key="(row.original?.key || '') + ':' + (row.revised?.key || '')">
                            <th scope="row">{{ row.status }}<small v-if="row.changed.length">{{ row.changed.join('、') }}</small></th>
                            <td v-for="(side, index) in comparisonKeys" :key="side">
                                <template v-if="row[side]">
                                    <div class="comment-compare-meta">
                                        <button type="button" class="button button--quiet"
                                            :aria-label="files[index].label + '第 ' + row[side].page + ' 页'"
                                            @click="go(files[index].key, row[side].page)">第 {{ row[side].page }} 页</button>
                                        <span>{{ pdfCommentLabels[row[side].type] }}</span>
                                        <span>{{ row[side].author || '未署名' }}</span>
                                    </div>
                                    <small v-if="row[side].modified">{{ row[side].modified }}</small>
                                    <small v-if="row[side].parentPage">原批注第 {{ row[side].parentPage }} 页</small>
                                    <div v-if="row[side].text" class="comment-compare-text"
                                        :class="{ 'comment-compare-changed': row.changed.includes('正文') }">{{ row[side].text }}</div>
                                    <small v-else>无正文</small>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="report.rows.length">没有符合条件的批注。</p>
            <p v-else-if="!report.partial">两份 PDF 均未发现可对照的批注。</p>
        </template>
        <template #footer>
            <ElButton v-if="hasSummary" @click="backToSummary">返回检查汇总</ElButton>
            <ElButton @click="visible = false">{{ loading ? '取消' : '关闭' }}</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { usePdfInspectionDetail } from '@/hooks/usePdfInspectionDetail.js';
import { ElButton, ElDialog } from 'element-plus';
import { comparePdfComments } from '@/utils/pdfCommentComparison.js';
import { pdfCommentLabels } from '@/utils/pdfComments.js';

/** 在同一个对照会话内查看批注差异，点击页码复用原页对导航。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const comparisonKeys = ['original', 'revised'];
const { visible, loading, failed, files, report, scanned, total, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfComments);
const hideSame = ref(false);
const query = ref('');
const notice = ref('');
const changed = computed(() => report.value?.rows?.filter(row => ['新增', '删除', '修改'].includes(row.status)).length || 0);
const uncertain = computed(() => report.value?.rows?.filter(row => row.status === '待核对').length || 0);
const rows = computed(() => {
    const needle = query.value.toLocaleLowerCase();
    return (report.value?.rows || []).filter(row =>
        (!hideSame.value || row.status !== '相同') && (!needle || comparisonKeys.some(side => {
            const item = row[side];
            return item && (item.text.toLocaleLowerCase().includes(needle) || item.author.toLocaleLowerCase().includes(needle));
        })));
});
function show(sides, documents, pagePairs, summary) {
    hideSame.value = false;
    query.value = '';
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该批注所在页不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 批注正文保持换行，长清单在弹窗内滚动。@author WangYunL */
.comment-compare-tools, .comment-compare-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.comment-compare-tools { margin-bottom: 8px; }
.comment-compare-tools input[type=search] { max-width: 44vw; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); }
.comment-compare-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.comment-compare-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.comment-compare-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.comment-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.comment-compare-table thead th:first-child { width: 18%; }
.comment-compare-table small { display: block; color: var(--office-muted); }
.comment-compare-text { margin-top: 5px; white-space: pre-wrap; }
.comment-compare-changed { background: var(--el-color-primary-light-9); }
</style>
