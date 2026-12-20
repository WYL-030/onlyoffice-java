<template>
    <ElDialog v-model="visible" title="PDF 目录差异" class="document-dialog"
        width="min(850px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在核对两份 PDF 的目录…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取目录，请关闭后重试。</p>
        <template v-else>
            <p v-if="rows.length" role="status">{{ changed }} 项有变化<span v-if="uncertain">，{{ uncertain }} 项待核对</span></p>
            <div v-if="rows.length" class="outline-compare-tools">
                <label>查找标题 <input v-model.trim="query" type="search" maxlength="160"></label>
                <label><input v-model="hideSame" type="checkbox"> 隐藏相同目录项</label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="filtered.length" class="outline-compare-scroll">
                <table class="outline-compare-table" aria-label="原稿和新版 PDF 目录">
                    <thead>
                        <tr>
                            <th scope="col">变化</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in filtered" :key="(row.original?.id ?? '') + ':' + (row.revised?.id ?? '')">
                            <th scope="row">
                                {{ row.status }}
                                <small v-if="row.changed.length">{{ row.changed.join('、') }}</small>
                                <small v-if="row.uncertain && row.status !== '待核对'">部分目标待核对</small>
                            </th>
                            <td v-for="(side, index) in comparisonKeys" :key="side">
                                <template v-if="row[side]">
                                    <div>{{ row[side].path.join(' › ') }}</div>
                                    <button v-if="row[side].page" type="button" class="button button--quiet"
                                        :aria-label="files[index].label + '第 ' + row[side].page + ' 页'"
                                        @click="go(files[index].key, row[side].page)">第 {{ row[side].page }} 页</button>
                                    <small v-else>{{ row[side].dest ? '目标不可读取' : '分组标题' }}</small>
                                    <small v-if="row[side].page">{{ pdfOutlineTargetViewLabel(row[side].view) || '目标视图待核对' }}</small>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="rows.length">没有符合条件的目录项。</p>
            <p v-else>两份 PDF 均未发现内部目录。</p>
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
import { comparePdfOutlines, pdfOutlineTargetViewLabel } from '@/utils/pdfOutlineComparison.js';

/** 章节路径与两侧物理页码并排显示，目录落点复用页对导航。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const comparisonKeys = ['original', 'revised'];
const { visible, loading, failed, files, report, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfOutlines);
const query = ref('');
const hideSame = ref(false);
const notice = ref('');
const rows = computed(() => report.value || []);
const changed = computed(() => rows.value.filter(row => ['新增', '删除', '修改'].includes(row.status)).length);
const uncertain = computed(() => rows.value.filter(row => row.uncertain).length);
const filtered = computed(() => {
    const needle = query.value.toLocaleLowerCase();
    return rows.value.filter(row =>
        (!hideSame.value || row.status !== '相同') && (!needle || comparisonKeys.some(side =>
            row[side]?.path.join(' ').toLocaleLowerCase().includes(needle))));
});
function show(sides, documents, pagePairs, summary) {
    hideSame.value = false;
    query.value = '';
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该目录目标不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 章节路径允许换行，两个版本在窄视口内仍保持按列对齐。@author WangYunL */
.outline-compare-tools { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 8px; }
.outline-compare-tools input[type=search] { max-width: 44vw; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); }
.outline-compare-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.outline-compare-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.outline-compare-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.outline-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.outline-compare-table thead th:first-child { width: 17%; }
.outline-compare-table small { display: block; color: var(--office-muted); }
</style>
