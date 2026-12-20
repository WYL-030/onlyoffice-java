<template>
    <ElDialog v-model="visible" title="下载为" width="min(480px, calc(100% - 28px))" class="document-dialog"
        append-to-body @close="cancel">
        <form v-if="source" class="document-dialog__stack download-format" @submit.prevent="download">
            <strong>{{ source.name }}</strong>
            <p v-if="loading" class="form-help" role="status">正在读取可用格式…</p>
            <p v-else-if="!formats.length && !error" class="form-help">此文件暂无其他可下载格式。</p>
            <label v-if="formats.length" class="download-format__choice">
                下载格式
                <select v-model="format" aria-label="下载格式" :disabled="downloading">
                    <option v-for="item in formats" :key="item" :value="item">{{ formatNames[item] || item.toUpperCase() }}</option>
                </select>
            </label>
            <p v-if="format === 'md'" class="form-help">导出已保存的 Word 正文及表格，保留标题层级和列表。</p>
            <div v-else-if="format === 'md-zip'" class="download-format__archive">
                <strong>解压后打开 README.md</strong>
                <p>正文中的内嵌图片将保存在 images 文件夹，请与正文一起移动。外链图片不会下载。</p>
                <p>图片使用嵌入的原始文件，可能包含 Word 中裁剪掉的区域，分享前请核对。</p>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="visible = false">{{ downloading ? '取消下载' : '关闭' }}</ElButton>
                <ElButton v-if="error && !formats.length" native-type="button" @click="loadFormats">重试</ElButton>
                <ElButton type="primary" native-type="submit" :loading="downloading" :disabled="loading || !format">转换并下载</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 单文件格式由服务端返回，关闭弹窗时取消待收取的附件。@author WangYunL */
const emit = defineEmits(['downloaded']);
const visible = ref(false);
const source = shallowRef(null);
const formats = ref([]);
const format = ref('');
// 图文 ZIP 是独立的下载格式，仍由后端按普通 DOCX 的读取权限提供。@author WangYunL 2026-12-20
const formatNames = { md: 'Markdown (.md)', 'md-zip': 'Markdown 含图片（ZIP）' };
const error = ref('');
const loading = ref(false);
const downloading = ref(false);
let operation;
let preferredFormat = '';

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
}

/**
 * 工具入口可指定首选格式，普通下载继续使用服务器返回的第一项。
 * @param {object} file 文档来源。
 * @param {string} preferred 本次打开时优先选择的格式标识。
 * @returns {void} 加载当前文件可用的格式。
 * @author WangYunL 2026-12-20
 */
function show(file, preferred = '') {
    cancel();
    preferredFormat = preferred;
    source.value = file;
    format.value = '';
    formats.value = [];
    visible.value = true;
    void loadFormats();
}

function endpoint(action) {
    return `onlyoffice/conversion/${encode(source.value.id)}/${action}`;
}

/**
 * 加载并校验首选下载格式，避免旧服务默默切换到其他格式。
 * @returns {Promise<void>} 更新格式选择或显示提示。
 * @author WangYunL 2026-12-20
 */
async function loadFormats() {
    if (loading.value) return;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    error.value = '';
    try {
        const items = await request(endpoint('download-formats'), { signal: current.signal });
        if (current.signal.aborted) return;
        formats.value = items;
        if (preferredFormat && !items.includes(preferredFormat)) {
            error.value = '当前服务未提供所选格式，请手动选择其他格式。';
        } else {
            format.value = preferredFormat || items[0] || '';
        }
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法取得可用的下载格式。');
    } finally {
        if (operation === current) {
            operation = undefined;
            loading.value = false;
        }
    }
}

/**
 * 下载已选择的附件，图文包使用 ZIP 作为后备扩展名。
 * @returns {Promise<void>} 触发浏览器下载并报告格式，失败时保留选择。
 * @author WangYunL 2026-12-20
 */
async function download() {
    if (downloading.value || !format.value) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    error.value = '';
    try {
        const selected = format.value;
        const suffix = selected === 'md-zip' ? 'zip' : selected;
        await downloadAttachment(endpoint('download-as'), `下载文件.${suffix}`, current.signal,
            { method: 'POST', json: { format: selected } });
        if (current.signal.aborted) return;
        emit('downloaded', selected === 'md' ? 'Markdown' : formatNames[selected] || selected.toUpperCase());
        visible.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '转换下载失败，请重试。');
    } finally {
        if (operation === current) {
            operation = undefined;
            downloading.value = false;
        }
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 长文件名可完整换行，格式选择在窄屏和键盘操作下保持可用。@author WangYunL */
.download-format strong { overflow-wrap: anywhere; }
.download-format__archive { display: grid; gap: 6px; padding: 12px; border-radius: 8px; background: var(--office-table-head); overflow-wrap: anywhere; }
.download-format__archive p { margin: 0; font-size: 13px; line-height: 1.6; }
.download-format__choice { display: grid; gap: 6px; }
.download-format__choice select { min-height: 36px; padding-inline: 9px; color: var(--office-ink);
    background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
</style>
