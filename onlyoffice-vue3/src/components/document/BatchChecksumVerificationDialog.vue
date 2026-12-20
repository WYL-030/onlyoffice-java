<template>
    <ElDialog v-model="visible" title="校验 ZIP 文件清单" width="min(690px, calc(100% - 24px))" append-to-body
        destroy-on-close @close="cancel">
        <form class="zip-checksum" @submit.prevent="verify">
            <label>选择含 SHA256SUMS.txt 的 ZIP
                <input type="file" accept=".zip,application/zip" :disabled="busy" @change="choose">
            </label>
            <p v-if="file" class="form-help">{{ file.name }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <template v-if="result">
                <p role="status">{{ result.matched ? '校验通过，所有文件均与清单一致。' : '校验未通过，请查看下面的条目。' }}</p>
                <details>
                    <summary>压缩包 SHA-256</summary>
                    <code>{{ result.archiveSha256 }}</code>
                </details>
                <label v-if="!result.matched" class="zip-checksum__filter">
                    <input v-model="onlyDifferences" type="checkbox"> 只看差异
                </label>
                <ul class="zip-checksum__items" aria-label="逐项校验结果">
                    <li v-for="item in visibleItems" :key="item.name">
                        <strong>{{ item.name }}</strong>
                        <span :data-status="item.status">{{ labels[item.status] }}</span>
                        <details v-if="item.expected && item.status !== 'MATCHED'">
                            <summary>查看校验值</summary>
                            <div>清单 <code>{{ item.expected }}</code></div>
                            <div v-if="item.actual">实际 <code>{{ item.actual }}</code></div>
                        </details>
                    </li>
                </ul>
            </template>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="visible = false">{{ busy ? '取消校验' : '关闭' }}</ElButton>
                <ElButton v-if="result" native-type="button" @click="exportReceipt">导出校验记录 CSV</ElButton>
                <ElButton type="primary" native-type="submit" :disabled="!file" :loading="busy">开始校验</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 校验附件走独立接口，关闭或换包时放弃上次回执。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const result = shallowRef(null);
const checkedAt = ref('');
const onlyDifferences = ref(false);
const error = ref('');
const busy = ref(false);
const limit = 204 * 1024 * 1024;
const labels = { MATCHED: '一致', MISMATCH: '内容不同', MISSING: '缺少文件', UNLISTED: '未列入清单' };
let transfer;
const visibleItems = computed(() => (result.value?.items || []).filter(item => !onlyDifferences.value || item.status !== 'MATCHED'));

function cancel() {
    transfer?.abort();
    transfer = undefined;
    busy.value = false;
}

function show() {
    cancel();
    file.value = null;
    result.value = null;
    onlyDifferences.value = false;
    error.value = '';
    visible.value = true;
}

function choose(event) {
    const selected = event.target.files?.[0];
    event.target.value = '';
    file.value = null;
    result.value = null;
    onlyDifferences.value = false;
    error.value = '';
    if (!selected) return;
    if (!/\.zip$/i.test(selected.name) || !selected.size || selected.size > limit) {
        error.value = '请选择非空且不超过 204 MiB 的 ZIP。';
        return;
    }
    file.value = selected;
}

async function verify() {
    if (!file.value || busy.value) return;
    const current = new AbortController();
    transfer = current;
    busy.value = true;
    result.value = null;
    onlyDifferences.value = false;
    error.value = '';
    try {
        const response = await request('documents/verify-zip-checksums', {
            method: 'POST', body: file.value, requestHeaders: { 'Content-Type': 'application/zip' }, signal: current.signal
        });
        if (!current.signal.aborted) {
            checkedAt.value = new Date().toISOString();
            result.value = response;
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法校验该 ZIP。');
    } finally {
        if (transfer === current) {
            transfer = undefined;
            busy.value = false;
        }
    }
}

/** 记录始终包含整包结果，筛选只影响屏幕显示。@author WangYunL */
function exportReceipt() {
    if (!result.value || !file.value) return;
    const { matched, items, archiveSha256 } = result.value;
    const rows = [['压缩包', '压缩包 SHA-256', '校验完成时间（UTC）', '整体结果', '包内文件', '条目结果', '清单 SHA-256', '实测 SHA-256']];
    for (const item of items) {
        rows.push([file.value.name, archiveSha256, checkedAt.value, matched ? '通过' : '未通过',
            item.name, labels[item.status], item.expected, item.actual]);
    }
    saveDownload(new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' }), 'ZIP 校验记录.csv');
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 长包内名称和校验值允许换行，结果清单独立滚动。@author WangYunL */
.zip-checksum { display: grid; gap: 9px; overflow-wrap: anywhere; }
.zip-checksum label { display: grid; gap: 6px; }
.zip-checksum .zip-checksum__filter { display: flex; align-items: center; }
.zip-checksum p { margin: 0; }
.zip-checksum__items { max-height: 42dvh; overflow: auto; list-style: none; padding: 0; margin: 0; }
.zip-checksum__items li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 4px 10px; padding: 7px 0; border-bottom: 1px solid var(--office-line); }
.zip-checksum__items span { color: var(--office-error); }
.zip-checksum__items span[data-status='MATCHED'] { color: var(--office-success); }
.zip-checksum__items details { grid-column: 1 / -1; }
</style>
