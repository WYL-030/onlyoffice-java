<template>
    <ElDialog v-model="visible" :title="title" class="document-dialog"
        :width="forArchive ? 'min(690px, calc(100% - 28px))' : 'min(520px, calc(100% - 28px))'"
        append-to-body destroy-on-close :show-close="!uploading" :close-on-click-modal="!uploading" :close-on-press-escape="!uploading"
        @opened="focusClipboard" @closed="resetSelection">
        <LibraryZipPicker v-if="visible && forArchive && !folderPlan" v-show="!archiveReady" ref="zipPicker" :target="archiveTarget"
            @prepared="queueArchive" @cancel="visible = false" />
        <form v-if="!forArchive || archiveReady" id="upload-form" class="document-upload-form" @submit.prevent="upload">
            <p v-if="folderTarget" class="form-help document-upload-target">目标文件夹 · {{ folderTarget.path }}</p>
            <p v-else-if="!forComparison" class="form-help document-upload-target">目标位置 · {{ forFolder ? '共享文件夹根目录' : '文件库未归档' }}</p>
            <input v-if="!forArchive" id="upload-input" ref="fileInput" class="document-upload-form__input" name="file" type="file"
                :multiple="!forComparison" :accept="forFolder ? undefined : comparisonExtension || acceptedTypes" :webkitdirectory="forFolder"
                aria-describedby="upload-help" :disabled="uploading || Boolean(folderPlan)" @change="changeFile">
            <label v-if="!forArchive" for="upload-input" class="document-upload-form__drop" :class="{ 'is-disabled': uploading || folderPlan }"
                @dragover.prevent @drop.prevent="dropFile">
                <span class="document-upload-form__icon" aria-hidden="true"><WorkspaceIcon name="upload" /></span>
                <span class="document-upload-form__name">{{ selectionLabel }}</span>
            </label>
            <p v-if="forArchive" class="form-help">以下为导入后的相对路径。已有同名目录将复用，文件均另存。</p>
            <p v-else id="upload-help" class="form-help">{{ uploadHelp }}</p>
            <div v-if="canPaste" ref="clipboardTarget" class="document-upload-clipboard" role="textbox" aria-label="粘贴截图"
                aria-describedby="upload-clipboard-help" contenteditable="true" tabindex="0" inputmode="none" spellcheck="false"
                @beforeinput.prevent @paste.prevent="pasteImages" @drop.prevent="dropFile">
                <span id="upload-clipboard-help" contenteditable="false">点击此处，按 Ctrl+V 粘贴截图</span>
            </div>
            <p v-if="skippedFolderFiles && queue.length" class="form-help">已跳过 {{ skippedFolderFiles }} 个空文件或不支持的文件。</p>
            <ol v-if="showQueue" class="document-upload-queue" aria-label="上传队列">
                <li v-for="item in queue" :key="item.key">
                    <span class="document-upload-queue__name">
                        <img v-if="item.preview" :src="item.preview" alt="" class="document-upload-clipboard__preview">
                        {{ forFolder ? item.key : item.file.name }}
                    </span>
                    <span class="document-upload-queue__state" :data-state="item.state">{{ stateLabels[item.state] }}</span>
                    <span v-if="item.error" class="document-upload-queue__error">{{ item.error }}</span>
                    <button v-if="item.state === 'pending' || item.state === 'failed'" type="button" :disabled="uploading"
                        :aria-label="'移出 ' + (forArchive ? item.key : item.file.name)" @click="remove(item.key)">移出</button>
                </li>
            </ol>
            <p v-if="showQueue" class="form-help" aria-live="polite">{{ queueSummary }}</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="uploading" @click="visible = false">{{ closeLabel }}</ElButton>
                <ElButton v-if="forArchive && !folderPlan" native-type="button" :disabled="uploading"
                    @click="backToArchive">返回选择</ElButton>
                <ElButton v-if="forFolder && uploading" native-type="button" :disabled="pauseRequested" @click="pauseRequested = true">
                    {{ pauseRequested ? '正在暂停' : '暂停上传' }}
                </ElButton>
                <ElButton v-if="!forFolder && !forComparison && queue.length === 1 && actionable.length === 1"
                    native-type="submit" value="open" :disabled="uploading">上传并打开</ElButton>
                <ElButton v-if="!forArchive || actionable.length || uploading" id="upload-button" type="primary" native-type="submit"
                    :loading="uploading" :disabled="!actionable.length">
                    {{ actionLabel }}
                </ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { acceptedLibraryTypes } from '@/utils/documentFormats.js';
import { clipboardUploadImages } from '@/utils/clipboardUploadImages.js';
import { libraryRoot } from '@/hooks/useLibraryFolders.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import LibraryZipPicker from './LibraryZipPicker.vue';
import { newOperation } from '@/utils/operationId.js';

/** 本地 ZIP 仅在可管理共享目录的账号下作为独立上传来源。@author WangYunL 2026-12-19 */
const props = defineProps({ canImportZip: Boolean, folderDepth: { type: Number, default: 0 } });
const emit = defineEmits(['uploaded', 'batch-uploaded']);
const batchLimit = 20;
const folderLimit = 200;
const stateLabels = { pending: '待上传', uploading: '上传中', done: '已上传', failed: '失败' };
const supported = new Set(acceptedLibraryTypes.split(','));
const visible = ref(false);
const comparisonExtension = ref('');
let comparisonTarget;
const folderTarget = ref(null);
const forFolder = ref(false);
const forArchive = ref(false);
const archiveReady = ref(false);
const zipPicker = ref(null);
const archiveTarget = shallowRef(null);
const folderPlan = shallowRef(null);
const skippedFolderFiles = ref(0);
const pauseRequested = ref(false);
const forComparison = computed(() => Boolean(comparisonExtension.value));
const canStartZip = computed(() => props.canImportZip && !forComparison.value && !forFolder.value && !queue.value.length);
const acceptedTypes = computed(() => canStartZip.value ? acceptedLibraryTypes + ',.zip' : acceptedLibraryTypes);
const comparisonLabel = computed(() => comparisonExtension.value.slice(1).toUpperCase());
const title = computed(() => {
    if (forArchive.value) return archiveReady.value ? '确认 ZIP 导入清单' : '导入 ZIP 压缩包';
    if (forComparison.value) return '上传比较文件';
    return forFolder.value ? '上传文件夹' : '上传文档';
});
const uploadHelp = computed(() => {
    if (forComparison.value) return `请选择一份 ${comparisonLabel.value} 文件，上传后继续比较。`;
    if (forFolder.value) return `选择一个包含最多 ${folderLimit} 个受支持文件的本地文件夹，保留文件所在的目录层级。`;
    return `可同时选择或拖入最多 ${batchLimit} 个文件。` + (canStartZip.value ? '也可单独选择一个 ZIP 压缩包，预览后按目录导入。' : '');
});
const uploading = ref(false);
const fileInput = ref(null);
const clipboardTarget = ref(null);
const queue = ref([]);
const error = ref('');
const batchMode = ref(false);
let clipboardNumber = 0;
const canPaste = computed(() => !forFolder.value && !forComparison.value && !uploading.value);
const actionable = computed(() => queue.value.filter(item => item.state === 'pending' || item.state === 'failed'));
const completed = computed(() => queue.value.length > 0 && queue.value.every(item => item.state === 'done'));
/** 部分文件已保存时，明确关闭弹窗会保留上传结果。@author WangYunL */
const closeLabel = computed(() => {
    if (completed.value) return '完成';
    return queue.value.some(item => item.state === 'done') ? '关闭' : '取消';
});
const showQueue = computed(() => batchMode.value || queue.value.some(item => item.state === 'failed' || item.preview));
const selectionLabel = computed(() => {
    if (forFolder.value) return queue.value.length ? `${queue.value[0].parts[0]} · 已选 ${queue.value.length} 个文件` : '点击选择本地文件夹';
    if (queue.value.length === 1) return queue.value[0].file.name;
    return queue.value.length ? `已选 ${queue.value.length} 个文件` : '点击选择或拖入文件';
});
const actionLabel = computed(() => {
    // ZIP 正在等待当前传输结束时仍显示上传中，队列实际暂停后再显示继续入口。@author WangYunL 2026-12-19
    if (forArchive.value && uploading.value) return '正在上传';
    if (forComparison.value) return '上传并继续';
    if (forFolder.value && pauseRequested.value && actionable.value.length) return '继续上传';
    if (actionable.value.length && actionable.value.every(item => item.state === 'failed')) return '重试失败项';
    if (forFolder.value || actionable.value.length > 1) return `上传 ${actionable.value.length} 个文件`;
    return '上传文档';
});
const queueSummary = computed(() => {
    const count = state => queue.value.filter(item => item.state === state).length;
    return `已上传 ${count('done')}，失败 ${count('failed')}，待处理 ${count('pending') + count('uploading')}`;
});

/**
 * 根据入口选择普通、比较、文件夹或 ZIP 上传模式，记录本次目标目录。
 * @param {string} purpose 上传用途，省略时为普通上传。
 * @param {object|null} target 当前共享目录信息。
 * @param {string} compareTarget 比较时补传的目标位置。
 * @returns {void} 显示上传弹窗。
 * @author WangYunL 2026-12-19
 */
function show(purpose, target, compareTarget) {
    const formatByPurpose = { compare: '.docx', 'compare-pdf': '.pdf', 'compare-workbook': '.xlsx', 'compare-presentation': '.pptx' };
    comparisonExtension.value = formatByPurpose[purpose] || '';
    comparisonTarget = comparisonExtension.value ? compareTarget : undefined;
    forArchive.value = purpose === 'archive';
    forFolder.value = forArchive.value || purpose === 'folder';
    folderTarget.value = comparisonExtension.value ? null : target || null;
    archiveTarget.value = folderTarget.value ? { ...folderTarget.value, depth: props.folderDepth } : null;
    visible.value = true;
}

/**
 * 关闭弹窗后清空队列及本机 ZIP 状态。
 * @returns {void} 释放本次选择占用的资源。
 * @author WangYunL 2026-12-19
 */
function resetSelection() {
    releasePreviews(queue.value);
    queue.value = [];
    clipboardNumber = 0;
    batchMode.value = false;
    archiveReady.value = false;
    archiveTarget.value = null;
    error.value = '';
    folderTarget.value = null;
    folderPlan.value = null;
    skippedFolderFiles.value = 0;
    pauseRequested.value = false;
}

/**
 * 把通过校验的本地文件交给既有文件夹队列，用户确认后才创建目录并逐项上传。
 * @param {Array<{file:File,parts:string[],key:string,sourcePath:string}>} items 含完整目标路径的本地文件。
 * @returns {void} 显示目录和文件的最终核对清单。
 * @author WangYunL 2026-12-19
 */
function queueArchive(items) {
    if (!visible.value || !forArchive.value || uploading.value || folderPlan.value || !items.length) return;
    queue.value = items.map(item => ({ ...item, state: 'pending', error: '', operationId: newOperation() }));
    error.value = '';
    batchMode.value = true;
    archiveReady.value = true;
}

/**
 * 尚未向服务端准备目录时可重新选择，释放已解压的文件，保留原压缩包清单。
 * @returns {void} 回到本机预览。
 * @author WangYunL 2026-12-19
 */
function backToArchive() {
    if (uploading.value || folderPlan.value) return;
    queue.value = [];
    error.value = '';
    archiveReady.value = false;
}

function releasePreviews(items) {
    for (const item of items) {
        if (item.preview) URL.revokeObjectURL(item.preview);
    }
}

function focusClipboard() {
    if (canPaste.value) clipboardTarget.value?.focus({ preventScroll: true });
}

/** 粘贴只加入普通上传队列，确认上传后才提交文件。@author WangYunL */
function pasteImages(event) {
    if (!canPaste.value) return;
    const result = clipboardUploadImages(event.clipboardData, clipboardNumber);
    clipboardNumber += result.files.length;
    if (!result.files.length) {
        error.value = '剪贴板中没有可用截图，请复制 PNG、JPEG、GIF 或 WebP 图片后重试。';
        return;
    }
    addFiles(result.files, true, result.skipped);
}

/** 两种选文件方式共用队列校验，比较入口每次补传一份同类文件。@author WangYunL */
function changeFile() {
    const input = fileInput.value;
    const files = [...input.files];
    if (forFolder.value) addFolderFiles(files);
    else if (files.length) addFiles(files);
    input.value = '';
}

function isUploadable(file) {
    const extension = /\.[^.]+$/u.exec(file.name)?.[0].toLowerCase();
    return Boolean(file.size) && supported.has(extension);
}

/** 同名文件按相对路径区分，目录模式先确认整批文件数量再入队。@author WangYunL */
function addFolderFiles(files) {
    if (uploading.value || folderPlan.value) return;
    const accepted = files.filter(isUploadable);
    skippedFolderFiles.value = files.length - accepted.length;
    queue.value = [];
    batchMode.value = true;
    if (accepted.length > folderLimit) {
        error.value = `该文件夹含 ${accepted.length} 个可上传文件，一次最多 ${folderLimit} 个，请选择较小的子目录。`;
        return;
    }
    const items = accepted.map(file => {
        const key = file.webkitRelativePath || '';
        return { key, file, parts: key.split('/').slice(0, -1), state: 'pending', error: '', operationId: newOperation() };
    });
    if (!items.length || items.some(item => !item.parts.length || item.parts.includes(''))) {
        error.value = items.length ? '无法读取本地目录层级，请使用选择文件夹入口。' : '所选文件夹没有可上传的非空文件。';
        return;
    }
    queue.value = items;
    error.value = '';
}

/**
 * 普通队列为空时可单独选择或拖入一个 ZIP。混合选择继续按原上传白名单处理。
 * @param {File[]} files 当前选择或拖入的文件。
 * @param {boolean} clipboard 是否来自粘贴截图。
 * @param {number} skipped 读取剪贴板时已跳过的文件数。
 * @returns {void} 进入 ZIP 本机预览或更新普通文件队列。
 * @author WangYunL 2026-12-19
 */
function addFiles(files, clipboard = false, skipped = 0) {
    if (uploading.value || !files.length) return;
    if (canStartZip.value && files.length === 1 && /\.zip$/iu.test(files[0].name)) {
        forFolder.value = true;
        forArchive.value = true;
        void nextTick(() => zipPicker.value?.inspect(files));
        return;
    }
    if (forComparison.value && (files.length !== 1 || !files[0].name.toLowerCase().endsWith(comparisonExtension.value))) {
        error.value = `本次比较请补传一份 ${comparisonLabel.value} 文件。`;
        return;
    }
    const replace = forComparison.value || completed.value;
    if (replace) releasePreviews(queue.value);
    const next = replace ? [] : [...queue.value];
    const keys = new Set(next.map(item => item.key));
    let rejected = skipped;
    for (const file of files) {
        const key = JSON.stringify([file.name, file.size, file.lastModified]);
        if (keys.has(key)) continue;
        if (!isUploadable(file) || next.length >= batchLimit) {
            rejected++;
            continue;
        }
        next.push({ key, file, state: 'pending', error: '', operationId: folderTarget.value ? newOperation() : null,
            preview: clipboard ? URL.createObjectURL(file) : '' });
        keys.add(key);
    }
    queue.value = next;
    if (next.length > 1) batchMode.value = true;
    error.value = rejected ? `${rejected} 个文件未加入队列。请选择支持的非空文件，每批最多 ${batchLimit} 个。` : '';
}

function dropFile(event) {
    if (forFolder.value) {
        if (!uploading.value && !folderPlan.value) error.value = '请点击选区打开系统文件夹选择器。';
    } else {
        addFiles([...event.dataTransfer.files]);
    }
}

/**
 * 移除一个待上传项并同步 ZIP 预览勾选，普通队列仍释放截图资源。
 * @param {string} key 该文件在本次队列的唯一标识。
 * @returns {void} 更新现有队列，未创建目录的空 ZIP 队列返回选择步骤。
 * @author WangYunL 2026-12-19
 */
function remove(key) {
    const removed = queue.value.filter(item => item.key === key);
    releasePreviews(removed);
    if (forArchive.value && removed.length) zipPicker.value?.deselect(removed[0].sourcePath);
    queue.value = queue.value.filter(item => item.key !== key);
    if (forArchive.value && !queue.value.length && !folderPlan.value) backToArchive();
}

onBeforeUnmount(() => releasePreviews(queue.value));

/** 一次提交所选文件的相对目录，后续重试继续使用同一批远端位置。@author WangYunL */
async function prepareFolderUpload(items) {
    const directories = new Map(items.map(item => [JSON.stringify(item.parts), item.parts]));
    const keys = [...directories.keys()];
    const parent = folderTarget.value;
    const result = await request('document-folders/upload-paths', {
        method: 'POST', json: { parentId: parent?.id || libraryRoot, paths: [...directories.values()] }
    });
    if (!result.rootFolderId || !Array.isArray(result.folderIds) || result.folderIds.length !== keys.length || result.folderIds.some(id => !id)) {
        throw new Error('未能确认全部上传目录，请重试。');
    }
    const rootName = items[0].parts[0];
    folderPlan.value = {
        target: { id: result.rootFolderId, path: parent ? `${parent.path} / ${rootName}` : rootName },
        destinations: new Map(keys.map((key, index) => [key, result.folderIds[index]]))
    };
}

/** 上传成功后通知发起界面，以便比较窗口接续选择。@author WangYunL */
async function upload(event) {
    if (uploading.value || !actionable.value.length) return;
    const openAfterUpload = event.submitter?.value === 'open';
    uploading.value = true;
    pauseRequested.value = false;
    error.value = '';
    const items = [...actionable.value];
    const uploaded = [];
    try {
        if (forFolder.value && !folderPlan.value) await prepareFolderUpload(items);
        const target = folderPlan.value?.target || folderTarget.value;
        // 串行调用既有单文件接口，各项独立保存并读取最新 CSRF 凭证。@author WangYunL
        for (const item of items) {
            if (pauseRequested.value) break;
            const folderId = folderPlan.value ? folderPlan.value.destinations.get(JSON.stringify(item.parts)) : target?.id;
            if (forFolder.value && !folderId) {
                item.state = 'failed';
                item.error = '未取得该文件的目标目录';
                continue;
            }
            item.state = 'uploading';
            item.error = '';
            const body = new FormData();
            body.append('file', item.file);
            if (folderId) body.append('operationId', item.operationId);
            const endpoint = folderId ? `document-folders/${encode(folderId)}/upload` : 'documents';
            try {
                uploaded.push(await request(endpoint, { method: 'POST', body }));
                item.state = 'done';
            } catch (failure) {
                item.state = 'failed';
                item.error = message(failure, '请求未确认，请检查文件列表后重试。');
            }
        }
        if (items.length === 1 && uploaded.length === 1 && (openAfterUpload || !batchMode.value)) {
            visible.value = false;
            emit('uploaded', uploaded[0], openAfterUpload, forComparison.value, target, comparisonTarget);
        } else if (uploaded.length) {
            emit('batch-uploaded', uploaded.length, target);
        }
    } catch (failure) {
        error.value = message(failure, '无法准备上传目录，请重试。');
    } finally {
        uploading.value = false;
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 独立滚动队列保留逐项名称与状态，窄屏长文件名可以完整换行。@author WangYunL */
.document-upload-queue { max-height: min(36dvh, 260px); overflow: auto; margin: 0; padding: 0; list-style: none; border: 1px solid var(--office-line); border-radius: 8px; }
.document-upload-queue li { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: 4px 10px; padding: 8px 10px; }
.document-upload-queue li + li { border-top: 1px solid var(--office-line); }
.document-upload-queue__name, .document-upload-queue__error { overflow-wrap: anywhere; }
.document-upload-queue__state { color: var(--office-muted); }
.document-upload-queue__state[data-state='done'] { color: var(--office-success); }
.document-upload-queue__state[data-state='failed'], .document-upload-queue__error { color: var(--office-error); }
.document-upload-queue button { grid-column: 2; justify-self: end; border: 0; background: none; color: var(--office-muted); cursor: pointer; }
.document-upload-target { overflow-wrap: anywhere; }
/* 粘贴区可通过键盘聚焦，截图预览与原队列名称一起显示。@author WangYunL */
.document-upload-clipboard { border: 1px dashed var(--office-line); border-radius: 8px; padding: 10px; color: var(--office-muted); cursor: text; caret-color: transparent; }
.document-upload-clipboard:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.document-upload-clipboard__preview { float: inline-start; width: 56px; height: 40px; object-fit: contain; margin-inline-end: 8px; border: 1px solid var(--office-line); border-radius: 4px; }
</style>
