<template>
    <ElDialog v-model="visible" title="PDF 内嵌附件对照" class="document-dialog"
        width="min(860px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在读取附件和页内批注（已扫描 {{ scanned }} / {{ total }} 页）…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法检查附件，请关闭后重试。</p>
        <p v-else-if="report?.restricted" role="status">至少一份 PDF 的权限设置限制复制内容，无法比较附件。</p>
        <template v-else-if="report">
            <p v-if="report.partial" role="alert">仅完成部分扫描，未配对的附件标为待核对。</p>
            <div v-if="report.rows.length" class="attachment-tools">
                <p role="status">{{ changed }} 项有变化<span v-if="uncertain">，{{ uncertain }} 项待核对</span></p>
                <label><input v-model="changedOnly" type="checkbox"> 隐藏相同附件</label>
            </div>
            <div v-if="rows.length" class="attachment-scroll">
                <table class="attachment-table" aria-label="原稿和新版 PDF 内嵌附件">
                    <thead>
                        <tr>
                            <th scope="col">附件</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="(row, index) in rows" :key="index" :class="{ 'attachment-changed': row.status !== '相同' }">
                            <th scope="row">{{ row.name }}<small>{{ row.status }}</small></th>
                            <td v-for="file in files" :key="file.key">
                                <template v-if="row[file.key]">
                                    <span>{{ location(row[file.key]) }} · {{ size(row[file.key]) }}</span>
                                    <small v-if="row[file.key].description">{{ row[file.key].description }}</small>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="report.rows.length">当前没有差异或待核对项。</p>
            <p v-else-if="!report.partial">两份 PDF 均未发现内嵌附件。</p>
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
import { comparePdfAttachments } from '@/utils/pdfAttachmentComparison.js';
import { formatSize } from '@/utils/format.js';

/** 附件内容用于本地比较，关闭弹窗即取消当前检查。@author WangYunL */
const { visible, loading, failed, files, report, scanned, total, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfAttachments);
const changedOnly = ref(false);
const changed = computed(() => report.value?.rows?.filter(row => row.status !== '相同' && row.status !== '待核对').length || 0);
const uncertain = computed(() => report.value?.rows?.filter(row => row.status === '待核对').length || 0);
const rows = computed(() => {
    const items = report.value?.rows || [];
    return changedOnly.value ? items.filter(row => row.status !== '相同') : items;
});
function location(file) { return file.page ? '第 ' + file.page + ' 页批注' : '文档级附件'; }
function size(file) { return file.size === undefined ? '内容不可读' : formatSize(file.size); }

function show(sides, documents, pagePairs, summary) {
    changedOnly.value = false;
    return showDetail(sides, documents, pagePairs, summary);
}

defineExpose({ show });
</script>

<style scoped>
/* 文件名与描述可以换行，长清单在弹窗内部滚动。@author WangYunL */
.attachment-tools { display: flex; justify-content: space-between; gap: 8px; flex-wrap: wrap; margin-bottom: 8px; }
.attachment-tools p { margin: 0; }
.attachment-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.attachment-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.attachment-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.attachment-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.attachment-table small { display: block; color: var(--office-muted); }
.attachment-table .attachment-changed { background: var(--el-color-primary-light-9); }
</style>
