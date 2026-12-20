<template>
    <ElDialog v-model="visible" title="校验版本留档包" width="min(580px, calc(100% - 24px))" append-to-body>
        <form class="version-verify" @submit.prevent="verify">
            <label>选择版本留档 ZIP
                <input type="file" accept=".zip,application/zip" :key="inputKey" :disabled="restoring" @change="selectFile" />
            </label>
            <p class="form-help">文件临时发送到当前工作台。校验结果说明包内文件与清单是否一致。</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <template v-if="result">
                <p role="status">{{ result.match ? '两份稿件都与清单一致' : '留档包存在不一致的稿件' }}</p>
                <p role="status">{{ signatures[result.signature] }}</p>
                <ul class="version-verify__result">
                    <li v-for="file in result.files" :key="file.role">
                        <strong>{{ file.role }}</strong>
                        <span>{{ file.entry }}</span>
                        <span>{{ statuses[file.status] }}</span>
                        <details class="version-verify__details" :open="file.status !== 'match'">
                            <summary>查看大小和摘要</summary>
                            <dl>
                                <dt>预期字节数</dt><dd>{{ file.expectedBytes }}</dd>
                                <dt>实际字节数</dt><dd>{{ file.actualBytes ?? '未读取' }}</dd>
                                <dt>预期 SHA-256</dt><dd>{{ file.expectedSha256 }}</dd>
                                <dt>实际 SHA-256</dt><dd>{{ file.actualSha256 || '未读取' }}</dd>
                                <dt>ZIP 校验码</dt><dd>{{ crcStatus(file) }}</dd>
                            </dl>
                        </details>
                        <ElButton v-if="result.match" :disabled="restoring || !!pendingRestore" @click="restore(file)">
                            恢复{{ file.role }}为副本
                        </ElButton>
                    </li>
                </ul>
            </template>
            <p v-if="createdCopy" role="status">已创建「{{ createdCopy.name }}」。</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton v-if="result" @click="exportReceipt">导出校验记录</ElButton>
                <ElButton v-if="comparablePair" :disabled="restoring || !!pendingRestore" @click="restorePair">恢复两份并比较</ElButton>
                <ElButton v-if="pendingRestore" :loading="restoring" @click="sendRestore">重试恢复</ElButton>
                <ElButton v-if="createdCopy" type="primary" @click="openCopy">编辑恢复的副本</ElButton>
                <ElButton type="primary" native-type="submit" :disabled="!file || restoring || !!pendingRestore" :loading="checking">开始校验</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { ElButton, ElDialog, ElMessageBox } from 'element-plus';
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message, request } from '@/api/http.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { comparisonExportName, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { promptRevisionCopyName } from '@/utils/revisionCopy.js';
import { newOperation } from '@/utils/operationId.js';

/** 校验每个条目的大小和摘要，切换附件或关闭时清除旧结果。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const result = shallowRef(null);
const error = ref('');
const checking = ref(false);
const restoring = ref(false);
const pendingRestore = shallowRef(null);
const createdCopy = shallowRef(null);
const emit = defineEmits(['created', 'edit-copy', 'compare-copies']);
const comparablePair = computed(() => {
    if (!result.value?.match || result.value.files.length !== 2) return false;
    const [left, right] = result.value.files.map(item => item.entry.split('.').at(-1));
    return ['docx', 'xlsx', 'pptx'].includes(left) && left === right;
});
const inputKey = ref(0);
const statuses = { match: '一致', mismatch: '内容不一致', missing: '缺少稿件' };
const signatures = {
    verified: '工作台签名有效',
    invalid: '无法验证当前工作台签名',
    unsigned: '此留档包没有签名'
};
let active;

/** 用户确认名称后重传原 ZIP，服务端复核并发布选中的单份文档。@author WangYunL */
async function restore(item) {
    const archive = file.value;
    const checked = result.value;
    if (!archive || !checked?.match || restoring.value) return;
    restoring.value = true;
    let name;
    try {
        name = await promptRevisionCopyName(item.entry);
    } finally {
        restoring.value = false;
    }
    if (!name || !visible.value || archive !== file.value || checked !== result.value) return;
    pendingRestore.value = { archive, name, side: item.role === '原稿' ? 'original' : 'revised', operationId: newOperation() };
    void sendRestore();
}

/** 确认两份独立副本的创建，保留相同操作标识供响应丢失后重试。@author WangYunL */
async function restorePair() {
    const archive = file.value;
    const checked = result.value;
    if (!archive || !comparablePair.value || restoring.value) return;
    restoring.value = true;
    let confirmed = false;
    try {
        confirmed = await ElMessageBox.confirm('将在文件库创建两份独立副本，然后按原稿、新版的顺序打开比较。', '恢复两份并比较', {
            confirmButtonText: '恢复并比较', cancelButtonText: '取消'
        }).then(() => true, () => false);
    } finally {
        restoring.value = false;
    }
    if (!confirmed || !visible.value || archive !== file.value || checked !== result.value) return;
    pendingRestore.value = { archive, pair: true, operationId: newOperation() };
    void sendRestore();
}

/** 网络失败后保留已确认的操作，重试发送同一份包、名称和操作标识。@author WangYunL */
async function sendRestore() {
    const pending = pendingRestore.value;
    if (!pending || restoring.value) return;
    restoring.value = true;
    error.value = '';
    try {
        const query = new URLSearchParams(pending.pair ? { operationId: pending.operationId }
            : { name: pending.name, side: pending.side, operationId: pending.operationId });
        const endpoint = pending.pair ? 'restore-pair' : 'restore';
        const copy = await request(`onlyoffice/version-archives/${endpoint}?${query}`, {
            method: 'POST', body: pending.archive, requestHeaders: { 'Content-Type': 'application/zip' }
        });
        if (pending.pair) {
            if (pendingRestore.value === pending) {
                visible.value = false;
                emit('compare-copies', copy, true);
            } else {
                emit('compare-copies', copy, false);
            }
            return;
        }
        emit('created', copy);
        if (pendingRestore.value === pending) {
            createdCopy.value = copy;
            pendingRestore.value = null;
        }
    } catch (failure) {
        if (pendingRestore.value === pending) {
            error.value = message(failure, '无法确认恢复结果，请重试恢复。');
            if (failure?.status >= 400 && failure.status < 500) pendingRestore.value = null;
        }
    } finally {
        restoring.value = false;
    }
}

function openCopy() {
    const copy = createdCopy.value;
    if (!copy) return;
    visible.value = false;
    emit('edit-copy', copy);
}

function reset() {
    active?.abort();
    active = undefined;
    result.value = null;
    pendingRestore.value = null;
    createdCopy.value = null;
    error.value = '';
    checking.value = false;
}

function show() {
    reset();
    file.value = null;
    inputKey.value++;
    visible.value = true;
}

function selectFile(event) {
    reset();
    file.value = event.target.files?.[0] || null;
}

function crcStatus(file) {
    if (file.crcMatches === true) return '一致';
    if (file.crcMatches === false) return '不一致';
    return '未校验';
}

/** 保存本次服务端核验记录，沿用工作台 CSV 的编码和公式转义。@author WangYunL */
function exportReceipt() {
    const checked = result.value;
    const name = file.value?.name;
    if (!checked || !name) return;
    const header = ['留档包', '校验时间（UTC）', '工作台签名', '角色', 'ZIP 条目', '内容结果',
        '预期字节数', '实际字节数', '预期 SHA-256', '实际 SHA-256', 'ZIP 校验码'];
    const rows = checked.files.map(item => [name, checked.verifiedAt, signatures[checked.signature], item.role, item.entry,
        statuses[item.status], item.expectedBytes, item.actualBytes, item.expectedSha256, item.actualSha256, crcStatus(item)]);
    const csv = new Blob([encodeComparisonCsv([header, ...rows])], { type: 'text/csv;charset=utf-8' });
    saveDownload(csv, comparisonExportName(name.replace(/\.zip$/i, ''), '-校验记录.csv'));
}

async function verify() {
    if (!file.value || checking.value) return;
    reset();
    const current = new AbortController();
    active = current;
    checking.value = true;
    try {
        const verified = await request('onlyoffice/version-archives/verify', {
            method: 'POST', body: file.value, requestHeaders: { 'Content-Type': 'application/zip' }, signal: current.signal
        });
        if (!current.signal.aborted) result.value = verified;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法校验此留档包，请重试。');
    } finally {
        if (active === current) checking.value = false;
    }
}

watch(visible, open => {
    if (!open) reset();
}, { flush: 'sync' });
onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.version-verify, .version-verify label, .version-verify__result { display: grid; gap: 8px; }
.version-verify input { max-width: 100%; }
.version-verify__result { padding-inline-start: 18px; }
.version-verify__result li span { display: block; overflow-wrap: anywhere; }
.version-verify__details { margin-block: 6px; }
.version-verify__details dl { display: grid; grid-template-columns: minmax(0, 115px) minmax(0, 1fr); gap: 4px 8px; }
.version-verify__details dd { margin: 0; overflow-wrap: anywhere; }
</style>
