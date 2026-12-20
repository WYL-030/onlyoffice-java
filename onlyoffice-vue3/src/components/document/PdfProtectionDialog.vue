<template>
    <ElDialog v-model="visible" title="下载加密 PDF" class="document-dialog" width="min(460px, calc(100% - 24px))"
        append-to-body destroy-on-close>
        <p v-if="loading" role="status">正在读取可用的加密规格…</p>
        <form v-if="bits" class="pdf-protection__form" @submit.prevent="generate">
            <p class="pdf-protection__hint">使用 AES-{{ bits }} 加密下载副本。</p>
            <label>打开密码
                <input v-model="password" type="password" autocomplete="new-password" :maxlength="bits === 128 ? 32 : 127"
                    required :disabled="saving" />
            </label>
            <label>确认密码
                <input v-model="repeat" type="password" autocomplete="new-password" :maxlength="bits === 128 ? 32 : 127"
                    required :disabled="saving" />
            </label>
            <p v-if="password && !valid" class="document-dialog__error" role="alert">{{ hint }}</p>
            <p v-else-if="repeat && repeat !== password" class="document-dialog__error" role="alert">两次输入的密码不一致。</p>
            <p v-else class="pdf-protection__hint">{{ hint }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!valid || repeat !== password">生成并下载</ElButton>
            </div>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" class="pdf-protection__hint" role="status">{{ notice }}</p>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 密码字段仅用于加密下载请求，关闭窗口或下载完成后清空。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const bits = ref(null);
const loading = ref(false);
const saving = ref(false);
const password = ref('');
const repeat = ref('');
const error = ref('');
const notice = ref('');
let transfer;

const hint = computed(() => bits.value === 128
    ? '此规格支持 1 至 32 个可打印 ASCII 字符。'
    : '此规格支持 UTF-8 长度不超过 127 字节的密码。');
const valid = computed(() => {
    const value = password.value;
    return Boolean(value.trim()) && (bits.value === 128 ? /^[\x20-\x7e]{1,32}$/.test(value)
        : !/[\p{Cc}\p{Cs}]/u.test(value) && new TextEncoder().encode(value).length <= 127);
});

function release() {
    transfer?.abort();
    transfer = null;
    password.value = '';
    repeat.value = '';
}

async function show(source) {
    release();
    file.value = source;
    visible.value = true;
    loading.value = true;
    saving.value = false;
    bits.value = null;
    notice.value = '';
    error.value = '';
    const current = new AbortController();
    transfer = current;
    try {
        const options = await request('pdf-protection', { signal: current.signal });
        if (!current.signal.aborted) bits.value = options.keyBits;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法读取 PDF 加密规格。');
    } finally {
        if (transfer === current) {
            transfer = null;
            loading.value = false;
        }
    }
}

async function generate() {
    if (!file.value || saving.value || !valid.value || repeat.value !== password.value) return;
    const current = new AbortController();
    transfer = current;
    saving.value = true;
    error.value = '';
    notice.value = '';
    try {
        await downloadAttachment(`pdf-protection/${encode(file.value.id)}`, 'PDF-加密副本.pdf', current.signal, {
            method: 'POST',
            json: { password: password.value, keyBits: bits.value, sourceUpdatedAt: file.value.updatedAt }
        });
        if (!current.signal.aborted) {
            password.value = '';
            repeat.value = '';
            notice.value = '已生成加密副本并开始下载。';
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '不能下载加密 PDF。');
    } finally {
        if (transfer === current) {
            transfer = null;
            saving.value = false;
        }
    }
}

watch(visible, opened => { if (!opened) release(); }, { flush: 'sync' });
onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 密码输入统一纵排，窄窗口保留足够的操作宽度。@author WangYunL */
.pdf-protection__form, .pdf-protection__form label { display: grid; gap: 7px; }
.pdf-protection__form p { margin: 0; }
.pdf-protection__form input {
    min-width: 0; padding: 7px 9px; border: 1px solid var(--office-line);
    color: var(--office-ink); background: var(--office-surface); border-radius: 6px;
}
.pdf-protection__hint { color: var(--office-muted); }
</style>
