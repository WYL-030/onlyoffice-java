<template>
    <ElDialog v-model="visible" title="校验本地文件 SHA-256" class="document-dialog" width="min(590px, calc(100% - 28px))"
        append-to-body destroy-on-close @close="stop">
        <form class="document-dialog__stack local-checksum" @submit.prevent="calculate">
            <p v-if="reference.name && reference.sha256 === expected.toLowerCase()" class="form-help">
                目标文件库版本 · {{ reference.name }} · {{ formatDate(reference.sourceUpdatedAt) }}
            </p>
            <p v-if="supported" class="form-help">文件仅在浏览器内读取，最多 128 MiB。</p>
            <p v-else class="form-help">当前地址无法使用浏览器的 SHA-256。请用 HTTPS 或本机回环地址打开工作台。</p>
            <label>本地文件 <input type="file" aria-label="选择待校验的本地文件" :disabled="!supported" @change="choose"></label>
            <p v-if="file">{{ file.name }} · {{ formatSize(file.size) }}</p>
            <label>预期 SHA-256（可选）
                <ElInput v-model.trim="expected" aria-label="预期 SHA-256" maxlength="80" clearable placeholder="输入 64 位十六进制校验值" />
            </label>
            <p v-if="expected && !validExpected" class="form-help">SHA-256 应为 64 位十六进制字符。</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <label v-if="digest">本地文件 SHA-256
                <ElInput ref="digestInput" :model-value="digest" aria-label="本地文件 SHA-256" readonly />
            </label>
            <p v-if="digest && validExpected && expected" role="status">{{ digest === expected.toLowerCase() ? '校验值一致。' : '校验值不一致。' }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="visible = false">关闭</ElButton>
                <ElButton v-if="busy" native-type="button" @click="cancel">取消计算</ElButton>
                <ElButton v-if="digest" native-type="button" @click="copyDigest">复制校验值</ElButton>
                <ElButton v-if="!busy" native-type="submit" type="primary" :disabled="!file || !supported">计算 SHA-256</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { formatDate, formatSize } from '@/utils/format.js';

/** 计算与比较均在本地，切换文件或关闭弹窗时终止计算任务。@author WangYunL */
const supported = Boolean(globalThis.crypto?.subtle && globalThis.Worker);
const limit = 128 * 1024 * 1024;
const visible = ref(false);
const file = shallowRef(null);
const expected = ref('');
const reference = shallowRef({});
const digest = ref('');
const digestInput = ref(null);
const busy = ref(false);
const error = ref('');
const notice = ref('');
const validExpected = computed(() => /^[\da-f]{64}$/i.test(expected.value));
let worker;

function stop() {
    worker?.terminate();
    worker = undefined;
    busy.value = false;
}

function resetFile() {
    stop();
    file.value = null;
    digest.value = '';
    error.value = '';
    notice.value = '';
}

function show(source = {}) {
    resetFile();
    expected.value = source.sha256 || '';
    reference.value = source;
    visible.value = true;
}

function choose(event) {
    const selected = event.target.files?.[0];
    event.target.value = '';
    if (!selected) return;
    resetFile();
    if (selected.size > limit) {
        error.value = '请选择不超过 128 MiB 的文件。';
        return;
    }
    file.value = selected;
}

function calculate() {
    if (!supported || busy.value || !file.value) return;
    digest.value = '';
    error.value = '';
    notice.value = '正在计算本地文件校验值…';
    busy.value = true;
    try {
        const current = new Worker(new URL('../../utils/fileChecksumWorker.js', import.meta.url), { type: 'module' });
        worker = current;
        current.onmessage = ({ data }) => {
            if (worker !== current) return;
            digest.value = data.sha256 || '';
            error.value = data.error || '';
            notice.value = '';
            stop();
        };
        current.onerror = () => {
            if (worker !== current) return;
            error.value = '无法启动本地校验，请重试。';
            notice.value = '';
            stop();
        };
        current.postMessage(file.value);
    } catch {
        error.value = '无法启动本地校验，请重试。';
        notice.value = '';
        stop();
    }
}

function cancel() {
    stop();
    notice.value = '已取消计算。';
}

async function copyDigest() {
    const value = digest.value;
    try {
        await navigator.clipboard.writeText(value);
        if (visible.value && digest.value === value) notice.value = '已复制校验值。';
    } catch {
        if (!visible.value || digest.value !== value) return;
        digestInput.value?.select();
        notice.value = '已选中校验值，可手动复制。';
    }
}

onBeforeUnmount(stop);
defineExpose({ show });
</script>

<style scoped>
.local-checksum label { display: grid; gap: 6px; min-width: 0; }
.local-checksum input { max-width: 100%; }
.local-checksum p { margin: 0; overflow-wrap: anywhere; }
</style>
