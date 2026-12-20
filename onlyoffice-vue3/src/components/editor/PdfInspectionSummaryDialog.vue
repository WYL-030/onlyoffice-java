<template>
    <ElDialog v-model="visible" title="PDF 专项检查汇总" class="document-dialog"
        width="min(850px, calc(100% - 24px))" append-to-body destroy-on-close @closed="showPendingDetail">
        <dl class="inspection-files">
            <template v-for="file in files" :key="file.key">
                <dt>{{ file.label }}</dt><dd>{{ file.name }}</dd>
            </template>
        </dl>
        <p v-if="busy" role="status">正在检查{{ currentLabel }}，已处理 {{ finished }} / {{ rows.length }} 项。</p>
        <p v-else-if="stopped" role="status">检查已停止，已处理的结果仍可导出。</p>
        <p v-else role="status">检查已结束，请查看每项结果状态。</p>
        <p v-if="archiveFailed" class="document-dialog__error" role="alert">暂时无法生成报告，请重试。</p>
        <div class="inspection-scroll">
            <table class="inspection-table" aria-label="PDF 检查项目与变化计数">
                <thead>
                    <tr><th scope="col">检查项</th><th scope="col">结果状态</th><th scope="col">新增</th><th scope="col">删除</th>
                        <th scope="col">修改</th><th scope="col">待核对</th><th scope="col">明细</th></tr>
                </thead>
                <tbody>
                    <tr v-for="row in rows" :key="row.key">
                        <th scope="row">{{ row.label }}</th>
                        <td>{{ row.state }}</td>
                        <td>{{ row.added ?? '—' }}</td>
                        <td>{{ row.removed ?? '—' }}</td>
                        <td>{{ row.modified ?? '—' }}</td>
                        <td>{{ row.uncertain ?? '—' }}</td>
                        <td>
                            <button type="button" class="button button--quiet" :disabled="busy || archiving"
                                :aria-label="'查看' + row.label + '明细'" @click="openDetail(row.key)">查看</button>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
        <template #footer>
            <ElButton v-if="busy" @click="stop">停止检查</ElButton>
            <ElButton v-else :disabled="archiving" @click="run">重新检查</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton :disabled="busy || archiving || !finished" @click="downloadPdfInspectionSummary(files, rows)">下载汇总 CSV</ElButton>
            <ElButton type="primary" :loading="archiving" :disabled="busy || !hasDetails" @click="downloadArchive">下载汇总与明细 ZIP</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { downloadPdfInspectionSummary, initialPdfInspectionRows, inspectPdfPair, summarizePdfInspection } from '@/utils/pdfInspectionSummary.js';
import { downloadPdfInspectionArchive } from '@/utils/pdfInspectionArchive.js';

/** 专项按同一对照快照顺序执行，停止后保留已经完成的结果。@author WangYunL */
const emit = defineEmits(['detail']);
const visible = ref(false);
const busy = ref(false);
const stopped = ref(false);
const archiving = ref(false);
const archiveFailed = ref(false);
const files = shallowRef([]);
const rows = shallowRef([]);
const currentLabel = computed(() => rows.value.find(row => row.state === '检查中')?.label || 'PDF');
const finished = computed(() => rows.value.filter(row => !['检查中', '未检查', '已停止'].includes(row.state)).length);
const hasDetails = computed(() => rows.value.some(row => row.state === '已完成' || row.state === '部分完成'));
let request;
let archiveRequest;
let pendingDetail;
let snapshot;
let currentPairs;
let reports = new Map();

function cancel() {
    request?.abort();
    request = null;
}

function stop() {
    cancel();
    busy.value = false;
    stopped.value = true;
    rows.value = rows.value.map(row => row.state === '检查中' ? { ...row, state: '已停止' } : row);
}

function show(sides, documents, pagePairs) {
    visible.value = true;
    if (documents === snapshot && pagePairs === currentPairs) return;
    snapshot = documents;
    currentPairs = pagePairs;
    files.value = sides;
    void run();
}

async function run() {
    cancel();
    archiveFailed.value = false;
    pendingDetail = undefined;
    reports = new Map();
    const current = new AbortController();
    request = current;
    rows.value = initialPdfInspectionRows();
    busy.value = true;
    stopped.value = false;
    try {
        await inspectPdfPair(snapshot, currentPairs, current.signal, (result, detail) => {
            if (request !== current) return;
            if (detail !== undefined) reports.set(result.key, detail);
            rows.value = rows.value.map(row => row.key === result.key ? result : row);
        });
    } catch {
        if (request === current) rows.value = rows.value.map(row => row.state === '检查中' ? { ...row, state: '读取失败' } : row);
    } finally {
        if (request === current) {
            busy.value = false;
            request = null;
        }
    }
}

/** 直接打包本轮结果，关闭弹窗可取消尚未完成的 ZIP。@author WangYunL */
async function downloadArchive() {
    if (busy.value || archiving.value || !hasDetails.value) return;
    const current = new AbortController();
    archiveRequest = current;
    archiving.value = true;
    archiveFailed.value = false;
    try {
        await downloadPdfInspectionArchive(files.value, rows.value, reports, current.signal);
    } catch {
        if (archiveRequest === current) archiveFailed.value = true;
    } finally {
        if (archiveRequest === current) {
            archiveRequest = null;
            archiving.value = false;
        }
    }
}

function cancelArchive() {
    archiveRequest?.abort();
    archiveRequest = null;
    archiving.value = false;
    archiveFailed.value = false;
}

function openDetail(key) {
    pendingDetail = key;
    visible.value = false;
}

function showPendingDetail() {
    if (!pendingDetail) return;
    const key = pendingDetail;
    pendingDetail = undefined;
    const currentReports = reports;
    emit('detail', key, {
        report: currentReports.get(key),
        resume() { if (currentReports === reports) visible.value = true; },
        publish(result) {
            if (currentReports !== reports) return;
            if (result !== undefined) currentReports.set(key, result);
            rows.value = rows.value.map(row => row.key === key ? { key, label: row.label, ...summarizePdfInspection(result) } : row);
        }
    });
}

function reset() {
    cancel();
    visible.value = false;
    busy.value = false;
    pendingDetail = undefined;
    snapshot = undefined;
    currentPairs = undefined;
    reports = new Map();
    rows.value = [];
}

watch(visible, opened => {
    if (opened) return;
    cancelArchive();
    if (busy.value) stop();
}, { flush: 'sync' });
onBeforeUnmount(() => { cancel(); cancelArchive(); });
defineExpose({ show, reset });
</script>

<style scoped>
/* 两侧文件名完整换行，窄窗口可横向浏览计数表。@author WangYunL */
.inspection-files { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 8px; margin: 0 0 10px; }
.inspection-files dd { margin: 0; overflow-wrap: anywhere; }
.inspection-scroll { max-height: 48dvh; overflow: auto; border: 1px solid var(--office-line); }
.inspection-table { width: 100%; min-width: 460px; border-collapse: separate; border-spacing: 0; }
.inspection-table :is(th, td) { padding: 7px; text-align: start; border-bottom: 1px solid var(--office-line); }
.inspection-table thead th { position: sticky; top: 0; background: var(--office-surface); }
</style>
