<template>
    <ElDialog v-model="visible" title="PDF 链接对照" class="document-dialog"
        width="min(900px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在扫描链接（{{ scanned }} / {{ total }} 页）…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取 PDF 链接，请关闭后重试。</p>
        <p v-else-if="report?.restricted" role="status">至少一份 PDF 的权限设置限制复制内容，无法比较链接。</p>
        <template v-else-if="report">
            <p v-if="report.partial" role="alert">部分页面或链接未能扫描，未配对的条目标为待核对。</p>
            <p v-if="report.rows.length" role="status">{{ changed }} 项有变化<span v-if="uncertain">，{{ uncertain }} 项待核对</span></p>
            <div v-if="report.rows.length" class="link-compare-tools">
                <label>查找链接 <input v-model.trim="query" type="search" maxlength="160"></label>
                <label><input v-model="hideSame" type="checkbox"> 隐藏相同链接</label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="rows.length" class="link-compare-scroll">
                <table class="link-compare-table" aria-label="原稿和新版 PDF 链接">
                    <thead>
                        <tr>
                            <th scope="col">变化</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in rows" :key="(row.original?.ordinal || '') + ':' + (row.revised?.ordinal || '')">
                            <th scope="row">
                                {{ row.status }}
                                <small v-if="row.changed.length">{{ row.changed.join('、') }}</small>
                                <small v-if="row.uncertain && row.status !== '待核对'">部分目标待核对</small>
                            </th>
                            <td v-for="(side, index) in comparisonKeys" :key="side">
                                <template v-if="row[side]">
                                    <div class="link-compare-position">
                                        <button type="button" class="button button--quiet"
                                            :aria-label="files[index].label + '链接来源第 ' + row[side].page + ' 页'"
                                            @click="go(files[index].key, row[side].page)">来源第 {{ row[side].page }} 页</button>
                                        <span>{{ pdfLinkLabels[row[side].type] }}</span>
                                    </div>
                                    <small v-if="row.changed.includes('位置') && row[side].rect?.length">{{ coordinates(row[side].rect) }}</small>
                                    <button v-if="row[side].targetPage" type="button" class="button button--quiet"
                                        :aria-label="files[index].label + '链接目标第 ' + row[side].targetPage + ' 页'"
                                        @click="go(files[index].key, row[side].targetPage)">目标第 {{ row[side].targetPage }} 页</button>
                                    <small v-if="row[side].view">视图 {{ row[side].view.map(value => value ?? '默认').join(' · ') }}</small>
                                    <div v-if="row[side].address" class="link-compare-address" dir="ltr">{{ row[side].address }}</div>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="report.rows.length">没有符合条件的链接。</p>
            <p v-else-if="!report.partial">两份 PDF 均未发现链接。</p>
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
import { comparePdfLinks } from '@/utils/pdfLinkComparison.js';
import { pdfLinkLabels } from '@/utils/pdfLinks.js';

/** 链接目标只以文本展示，页码按钮沿用当前工作台的页对导航。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const comparisonKeys = ['original', 'revised'];
const { visible, loading, failed, files, report, scanned, total, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfLinks);
const hideSame = ref(false);
const query = ref('');
const notice = ref('');
const changed = computed(() => report.value?.rows?.filter(row => ['新增', '删除', '修改'].includes(row.status)).length || 0);
const uncertain = computed(() => report.value?.rows?.filter(row => row.uncertain).length || 0);
const rows = computed(() => {
    const needle = query.value.toLocaleLowerCase();
    return (report.value?.rows || []).filter(row =>
        (!hideSame.value || row.status !== '相同') && (!needle || comparisonKeys.some(side => {
            const item = row[side];
            if (!item) return false;
            const label = pdfLinkLabels[item.type];
            return [item.address, label, item.page, item.targetPage].some(value =>
                value != null && String(value).toLocaleLowerCase().includes(needle));
        })));
});
function coordinates(rect) { return '矩形（点）' + rect.map(value => Math.round(value * 2) / 2).join('、'); }

function show(sides, documents, pagePairs, summary) {
    hideSame.value = false;
    query.value = '';
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该链接的页码不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 两侧链接按列阅读，长地址以纯文本换行。@author WangYunL */
.link-compare-tools, .link-compare-position { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.link-compare-tools { margin-bottom: 8px; }
.link-compare-tools input[type=search] { max-width: 44vw; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); }
.link-compare-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.link-compare-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.link-compare-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.link-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.link-compare-table thead th:first-child { width: 17%; }
.link-compare-table small { display: block; color: var(--office-muted); }
.link-compare-address { margin-top: 4px; unicode-bidi: isolate; }
</style>
