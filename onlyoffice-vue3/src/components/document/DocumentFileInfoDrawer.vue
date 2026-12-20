<template>
    <ElDrawer v-model="visible" title="文件信息" size="min(450px, 100%)" append-to-body
        :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving" @close="cancel">
        <div class="document-file-info">
            <p v-if="loading" class="form-help" role="status">正在读取文件信息…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <ElButton v-if="error && !details" @click="load">重试</ElButton>
            <template v-if="details">
                <h3>{{ details.document.name }}</h3>
                <dl class="document-file-info__properties">
                    <dt>文件格式</dt><dd>{{ details.document.fileType.toUpperCase() }}</dd>
                    <dt>文件大小</dt><dd>{{ formatSize(details.document.size) }}</dd>
                    <dt>内容更新时间</dt><dd>{{ formatDate(details.document.updatedAt) }}</dd>
                    <dt>所在文件夹</dt><dd>{{ location }}</dd>
                    <template v-if="details.document.editable">
                        <dt>编辑状态</dt><dd>{{ details.document.editLocked ? '编辑已锁定' : '可编辑' }}</dd>
                    </template>
                    <dt>文件 ID</dt><dd class="document-file-info__id">{{ details.document.id }}</dd>
                </dl>
                <div class="document-file-info__link">
                    <ElButton native-type="button" @click="copyFileLink">复制内部链接</ElButton>
                    <p class="form-help">接收方需登录工作台并拥有文件读取权限。</p>
                    <p v-if="linkCopied" class="form-help" role="status">已复制内部链接。</p>
                    <label v-if="fallbackLink" class="form-help">手动复制内部链接
                        <input ref="linkField" :value="fallbackLink" readonly @focus="$event.target.select()">
                    </label>
                </div>
                <section class="document-file-info__checksum" aria-label="文件校验值">
                    <ElButton native-type="button" :loading="checksumLoading" @click="loadChecksum">
                        {{ checksum ? '重新计算 SHA-256' : '计算 SHA-256' }}
                    </ElButton>
                    <p v-if="checksumError" class="document-dialog__error" role="alert">{{ checksumError }}</p>
                    <template v-if="checksum">
                        <p class="form-help">保存时间 {{ formatDate(checksum.sourceUpdatedAt) }} · {{ checksum.size }} 字节</p>
                        <label class="form-help">SHA-256
                            <input ref="checksumField" :value="checksum.sha256" readonly @focus="$event.target.select()">
                        </label>
                        <ElButton native-type="button" @click="copyChecksum">复制校验值</ElButton>
                        <ElButton native-type="button" @click="emit('verify-local', { ...checksum, name: details.document.name })">
                            核对本地文件
                        </ElButton>
                        <p v-if="checksumNotice" class="form-help" role="status">{{ checksumNotice }}</p>
                        <label class="form-help">待核对的 SHA-256
                            <input v-model.trim="expectedChecksum" type="text" maxlength="80" autocomplete="off" spellcheck="false">
                        </label>
                        <p v-if="checksumComparison" class="form-help" role="status">{{ checksumComparison }}</p>
                    </template>
                </section>
                <form class="document-file-info__description" @submit.prevent="save">
                    <label v-if="details.canEditDescription" for="shared-file-description">共享说明</label>
                    <h4 v-else>共享说明</h4>
                    <ElInput v-if="details.canEditDescription" id="shared-file-description" v-model="draft" type="textarea"
                        :rows="6" maxlength="2000" show-word-limit :disabled="saving || loading" placeholder="填写文件用途或交接说明"
                        @input="saved = false" />
                    <p v-else class="document-file-info__text">{{ details.description.text || '暂无说明。' }}</p>
                    <p v-if="details.description.updatedAt" class="form-help">
                        说明更新时间 {{ formatDate(details.description.updatedAt) }}
                    </p>
                    <p v-if="saved" class="form-help" role="status">已保存共享说明。</p>
                    <div v-if="details.canEditDescription" class="document-file-info__actions">
                        <ElButton v-if="conflict" native-type="button" :disabled="loading" @click="load">读取最新说明</ElButton>
                        <ElButton type="primary" native-type="submit" :loading="saving" :disabled="!dirty || loading || conflict">保存说明</ElButton>
                    </div>
                </form>
            </template>
        </div>
    </ElDrawer>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { useRouter } from 'vue-router';
import { ElButton, ElDrawer, ElInput } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { libraryFolderPath } from '@/hooks/useLibraryFolders.js';
import { libraryFileAddress } from '@/utils/libraryFileLink.js';

/** 文件属性取最新详情，目录定位随现有文件夹目录刷新。@author WangYunL */
const props = defineProps({
    folders: { type: Array, default: () => [] }, locations: { type: Object, default: () => ({}) },
    folderLoading: Boolean, folderUnavailable: Boolean
});
const emit = defineEmits(['verify-local']);
const visible = ref(false);
const router = useRouter();
const details = shallowRef(null);
const fileId = ref('');
const draft = ref('');
const loading = ref(false);
const saving = ref(false);
const saved = ref(false);
const conflict = ref(false);
const error = ref('');
const linkCopied = ref(false);
const fallbackLink = ref('');
const linkField = ref(null);
const checksum = shallowRef(null);
const checksumLoading = ref(false);
const checksumError = ref('');
const checksumNotice = ref('');
const expectedChecksum = ref('');
const checksumField = ref(null);
let operation;
let linkOperation = 0;
let checksumTransfer;
let checksumCopy = 0;

const checksumComparison = computed(() => {
    const value = expectedChecksum.value.toLowerCase();
    if (!value || !checksum.value) return '';
    if (!/^[0-9a-f]{64}$/.test(value)) return '请输入 64 位十六进制校验值。';
    return value === checksum.value.sha256 ? '校验值一致。' : '校验值不一致。';
});

const dirty = computed(() => draft.value !== details.value?.description.text);
const location = computed(() => {
    if (props.folderUnavailable) return '暂时无法读取';
    if (props.folderLoading) return '正在读取…';
    const parent = props.locations[fileId.value];
    if (!parent) return '未归档';
    const byId = new Map(props.folders.map(folder => [folder.id, folder]));
    return libraryFolderPath(parent, byId).map(folder => folder.name).join(' / ') || '暂时无法读取';
});

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    saving.value = false;
    linkOperation++;
    linkCopied.value = false;
    fallbackLink.value = '';
    checksumTransfer?.abort();
    checksumTransfer = undefined;
    checksumCopy++;
    checksum.value = null;
    checksumLoading.value = false;
    checksumError.value = '';
    checksumNotice.value = '';
    expectedChecksum.value = '';
}

/** 按需读取最新保存版本，抽屉关闭或换文件后丢弃旧计算回执。@author WangYunL */
async function loadChecksum() {
    if (checksumLoading.value || !visible.value || !details.value) return;
    const current = new AbortController();
    checksumTransfer = current;
    checksumCopy++;
    checksumLoading.value = true;
    checksum.value = null;
    checksumError.value = '';
    checksumNotice.value = '';
    try {
        const result = await request(`documents/${encode(fileId.value)}/checksum`, { signal: current.signal });
        if (!current.signal.aborted) checksum.value = result;
    } catch (failure) {
        if (!current.signal.aborted) checksumError.value = message(failure, '暂时无法计算文件校验值。');
    } finally {
        if (checksumTransfer === current) {
            checksumTransfer = undefined;
            checksumLoading.value = false;
        }
    }
}

async function copyChecksum() {
    if (!checksum.value || !visible.value) return;
    const current = ++checksumCopy;
    try {
        await navigator.clipboard.writeText(checksum.value.sha256);
        if (current === checksumCopy && visible.value) checksumNotice.value = '已复制文件校验值。';
    } catch {
        if (current !== checksumCopy || !visible.value) return;
        checksumField.value?.focus();
        checksumField.value?.select();
        checksumNotice.value = '已选中校验值，可手动复制。';
    }
}

/** 浏览器拒绝写入剪贴板时，在可选中的只读输入框显示链接。@author WangYunL */
async function copyFileLink() {
    if (!details.value || !visible.value) return;
    const current = ++linkOperation;
    const address = libraryFileAddress(router, details.value.document.id);
    linkCopied.value = false;
    fallbackLink.value = '';
    try {
        await navigator.clipboard.writeText(address);
        if (current === linkOperation && visible.value) linkCopied.value = true;
    } catch {
        if (current !== linkOperation || !visible.value) return;
        fallbackLink.value = address;
        await nextTick();
        if (current === linkOperation && visible.value) linkField.value?.focus();
    }
}

function show(id) {
    cancel();
    fileId.value = id;
    details.value = null;
    visible.value = true;
    void load();
}

async function load() {
    if (loading.value || saving.value) return;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    saved.value = false;
    error.value = '';
    try {
        const result = await request(`documents/${encode(fileId.value)}/info`, { signal: current.signal });
        if (current.signal.aborted) return;
        details.value = result;
        draft.value = result.description.text;
        conflict.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法读取文件信息。');
    } finally {
        if (operation === current) {
            operation = undefined;
            loading.value = false;
        }
    }
}

/** 说明更新使用上次读取的轮次，发生冲突时保留正在编辑的内容。@author WangYunL */
async function save() {
    if (saving.value || loading.value || !dirty.value || conflict.value || !details.value?.canEditDescription) return;
    const current = new AbortController();
    operation = current;
    saving.value = true;
    error.value = '';
    saved.value = false;
    try {
        const result = await request(`documents/${encode(fileId.value)}/description`, {
            method: 'POST', signal: current.signal,
            json: { description: draft.value, expectedRevision: details.value.description.revision }
        });
        if (current.signal.aborted) return;
        details.value = result;
        draft.value = result.description.text;
        saved.value = true;
    } catch (failure) {
        if (!current.signal.aborted) {
            conflict.value = failure?.status === 409;
            error.value = message(failure, '无法保存共享说明。');
        }
    } finally {
        if (operation === current) {
            operation = undefined;
            saving.value = false;
        }
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 长文件名、路径和多行说明可在窄屏完整查看。@author WangYunL */
.document-file-info { display: grid; gap: 14px; color: var(--office-ink); overflow-wrap: anywhere; }
.document-file-info :is(h3, h4, p) { margin: 0; }
.document-file-info h3 { font-size: 17px; }
.document-file-info__properties { display: grid; grid-template-columns: minmax(90px, max-content) minmax(0, 1fr);
    gap: 8px 12px; margin: 0; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.document-file-info__properties dt { color: var(--office-muted); }
.document-file-info__properties dd { min-width: 0; margin: 0; }
.document-file-info__id { font-family: var(--el-font-family-monospace, monospace); font-size: 12px; }
.document-file-info__description { display: grid; gap: 8px; }
.document-file-info__link { display: grid; justify-items: start; gap: 6px; }
.document-file-info__link label { display: grid; gap: 5px; width: 100%; }
.document-file-info__link input { width: 100%; padding: 5px 7px; border: 1px solid var(--office-line); }
.document-file-info__checksum { display: grid; justify-items: start; gap: 6px; padding-block: 9px; border-block: 1px solid var(--office-line); }
.document-file-info__checksum label { display: grid; gap: 4px; width: 100%; }
.document-file-info__checksum input { box-sizing: border-box; width: 100%; padding: 5px 7px; border: 1px solid var(--office-line); color: var(--office-ink); background: var(--office-surface); }
.document-file-info__description label { font-weight: 650; }
.document-file-info__text { white-space: pre-wrap; }
.document-file-info__actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 6px; }
.document-file-info__actions .el-button { margin: 0; }
</style>
