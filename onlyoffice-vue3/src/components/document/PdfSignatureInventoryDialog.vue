<template>
    <ElDialog v-model="visible" title="PDF 签名信息" class="document-dialog" width="min(730px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="pdf-signatures__filename">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取签名信息…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="report">
            <p class="form-help">以下为文件所记录的签名信息和字节范围。证书信任与签名有效性需另行验签。</p>
            <p v-if="!report.entries.length" role="status">未发现 PDF 数字签名字段。</p>
            <template v-else>
                <p role="status">共读取 {{ report.entries.length }} 个签名字段<span v-if="report.truncated">，结果已截断</span>。</p>
                <ol class="pdf-signatures__list">
                    <li v-for="entry in report.entries" :key="entry.number">
                        <div class="pdf-signatures__heading">
                            <strong>{{ entry.field || '签名字段 ' + entry.number }}</strong>
                            <ElButton v-if="entry.page" link @click="goTo(entry.page)">定位第 {{ entry.page }} 页</ElButton>
                        </div>
                        <dl>
                            <dt>字节范围</dt><dd>{{ coverage(entry) }}</dd>
                            <template v-if="entry.name"><dt>记录的签署人</dt><dd>{{ entry.name }}</dd></template>
                            <template v-if="entry.recordedTime"><dt>记录的时间</dt><dd>{{ formatDate(entry.recordedTime) }}</dd></template>
                            <template v-if="entry.reason"><dt>记录的事由</dt><dd>{{ entry.reason }}</dd></template>
                            <template v-if="entry.subFilter"><dt>签名格式</dt><dd>{{ entry.subFilter }}</dd></template>
                        </dl>
                    </li>
                </ol>
            </template>
        </template>
        <template #footer>
            <ElButton v-if="error" :disabled="loading" @click="load">重新检查</ElButton>
            <ElButton v-if="report?.entries.length" @click="download">导出签名信息 CSV</ElButton>
            <ElButton @click="close">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 签名信息绑定当前预览版本，导出和页面使用同一口径。@author WangYunL */
const props = defineProps({ copySource: { type: Object, required: true } });
const emit = defineEmits(['page']);
const visible = ref(false);
const loading = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const error = ref('');
let operation;

function show() {
    file.value = { ...props.copySource };
    visible.value = true;
    void load();
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
}

async function load() {
    cancel();
    report.value = null;
    error.value = '';
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const params = new URLSearchParams({ sourceUpdatedAt: file.value.updatedAt });
        const data = await request('pdf-signature-inspection/' + encode(file.value.id) + '?' + params, { signal: current.signal });
        if (!current.signal.aborted) report.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取 PDF 签名信息。');
    } finally {
        if (current === operation) loading.value = false;
    }
}

function coverage(entry) {
    if (entry.coverage === 'empty') return '未填写签名字段';
    if (entry.coverage === 'end') return '覆盖到当前文件末尾';
    if (entry.coverage === 'trailing') return `覆盖范围之后还有 ${entry.trailingBytes} 字节`;
    return '字节范围缺失或无效';
}

function download() {
    const rows = report.value.entries.map(entry => [entry.number, entry.field, entry.page, entry.name, entry.recordedTime,
        entry.reason, entry.subFilter, coverage(entry), entry.trailingBytes]);
    const heading = ['序号', '签名字段', '物理页', '记录的签署人', '记录时间（UTC）', '记录的事由', '签名格式', '字节范围', '尾部字节数'];
    const csv = encodeComparisonCsv([heading, ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), comparisonExportName(file.value.name, '-签名信息.csv'));
}

function goTo(page) {
    close();
    emit('page', page);
}

function close() {
    cancel();
    visible.value = false;
}

onBeforeUnmount(cancel);
defineExpose({ show, close });
</script>

<style scoped>
.pdf-signatures__filename { overflow-wrap: anywhere; }
.pdf-signatures__list { list-style: none; padding: 0; margin: 8px 0 0; max-height: 47dvh; overflow: auto; }
.pdf-signatures__list li { padding: 8px; overflow-wrap: anywhere; border: 1px solid var(--office-line); border-radius: 6px; margin-bottom: 6px; }
.pdf-signatures__heading { display: flex; align-items: start; justify-content: space-between; gap: 6px 12px; }
.pdf-signatures__list dl { display: grid; grid-template-columns: minmax(96px, 25%) minmax(0, 1fr); gap: 4px 8px; }
.pdf-signatures__list :is(dt, dd) { margin: 0; }
.pdf-signatures__list dt { color: var(--office-muted); }
</style>
