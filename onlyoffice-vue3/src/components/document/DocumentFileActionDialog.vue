<template>
    <ElDialog v-model="visible" :title="title" width="min(520px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving"
        @opened="nameField?.select()" @closed="releaseImage">
        <form v-if="source" class="document-dialog__stack file-action" @submit.prevent="submit(false)">
            <dl class="file-action__source">
                <dt>{{ copying ? '来源文件' : '当前文件名' }}</dt>
                <dd>{{ source.name }}</dd>
            </dl>
            <label for="document-action-name">{{ copying ? '副本文件名' : '新文件名' }}
                <ElInput id="document-action-name" ref="nameField" v-model="stem" :maxlength="stemLimit"
                    :disabled="saving" aria-describedby="document-action-help" @input="clearError">
                    <template #append>{{ extension }}</template>
                </ElInput>
            </label>
            <p id="document-action-help" class="form-help">{{ help }}</p>
            <p v-if="stem.trim()" class="file-action__preview">{{ targetName }}</p>
            <div v-if="copying && (imageFile || destinations.length > 1)" class="file-action__destination">
                <label for="document-copy-folder">保存位置</label>
                <ElSelect id="document-copy-folder" v-model="folderId" :disabled="saving" filterable fit-input-width
                    popper-class="document-copy-folder-options" @change="clearError">
                    <ElOption v-for="option in destinations" :key="option.id" :value="option.id" :label="option.label" :title="option.label" />
                </ElSelect>
                <p v-if="folderId !== libraryRoot && selectedDestination" class="form-help">{{ selectedDestination.label }}</p>
            </div>
            <p v-if="imageIssue || error" class="document-dialog__error" role="alert">{{ imageIssue || error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                <ElButton v-if="conflict" native-type="button" type="primary" @click="refresh">刷新文件库</ElButton>
                <template v-else>
                    <ElButton v-if="copying" native-type="button" :disabled="!canSubmit || saving" @click="submit(true)">
                        {{ imageFile ? '保存并查看' : source.editable ? '复制并编辑' : '复制并查看' }}
                    </ElButton>
                    <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!canSubmit">
                        {{ imageFile ? '保存副本' : copying ? '创建副本' : '保存名称' }}
                    </ElButton>
                </template>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElInput, ElOption, ElSelect } from 'element-plus';
import { encode, message, post, request } from '@/api/http.js';
import { libraryFolderPath, libraryRoot } from '@/hooks/useLibraryFolders.js';
import { newOperation } from '@/utils/operationId.js';
import { formatSize } from '@/utils/format.js';

/** 保留文件格式与完整名称，同一请求重试复用副本操作标识。@author WangYunL */
const emit = defineEmits(['saved', 'refresh']);
const props = defineProps({ folders: { type: Array, default: () => [] } });
const visible = ref(false);
const source = ref(null);
const copying = ref(false);
// 图片副本使用本次裁剪结果的字节和扩展名，原文件仅提供来源名称。@author WangYunL 2026-12-19
const imageFile = shallowRef(null);
const stem = ref('');
const nameField = ref(null);
const saving = ref(false);
const error = ref('');
const conflict = ref(false);
const folderId = ref(libraryRoot);
let operationId;
const title = computed(() => imageFile.value ? '另存图片副本' : copying.value ? '创建副本' : '重命名文件');
const help = computed(() => {
    if (imageFile.value) return `将调整后的图片另存为独立文件（${formatSize(imageFile.value.size)}），原图保持不变。`;
    return copying.value ? '使用当前已保存内容创建独立文件。' : '扩展名固定，改名后可使用新名称查找文档。';
});
const extension = computed(() => {
    const name = imageFile.value?.name || source.value?.name;
    return name ? name.slice(name.lastIndexOf('.')) : '';
});
const stemLimit = computed(() => 200 - extension.value.length);
const targetName = computed(() => stem.value.trim() + extension.value);
/** 保存位置展示完整的祖先路径，重命名继续按原文件入口提交。@author WangYunL */
const destinations = computed(() => {
    const byId = new Map(props.folders.map(folder => [folder.id, folder]));
    const options = props.folders.map(folder => ({
        id: folder.id, label: libraryFolderPath(folder.id, byId).map(ancestor => ancestor.name).join(' / ')
    })).sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'));
    return [{ id: libraryRoot, label: '未归档' }, ...options];
});
const selectedDestination = computed(() => destinations.value.find(option => option.id === folderId.value));
// 图片上传与文件库副本采用相同的文件名约束。目录授权变化时要求重新选择位置。@author WangYunL 2026-12-19
const imageIssue = computed(() => {
    if (!imageFile.value) return '';
    if (!selectedDestination.value) return '原保存位置已不可用，请重新选择保存位置。';
    const name = stem.value.trim();
    if (name.length > stemLimit.value || /[\\/:*?"<>|\p{Cc}\p{Cs}]/u.test(stem.value) || name.endsWith('.')
        || /^(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?: *\..*)?$/iu.test(name)) {
        return '请检查副本文件名，避免路径符号、保留名称和结尾的句点。';
    }
    return '';
});
const canSubmit = computed(() => !imageIssue.value && !!stem.value.trim() &&
    (copying.value ? !!selectedDestination.value : targetName.value !== source.value?.name));

/**
 * 图片优先使用已生成的建议名称，重名时和普通副本一样按序追加后缀。
 * @param {string} base 不含扩展名的候选名称。
 * @param {object[]} files 当前文件库的文件元数据。
 * @returns {string} 以完整 Unicode 码点截断的可用名称。
 * @author WangYunL 2026-12-19
 */
function suggestCopy(base, files) {
    const names = new Set(files.map(file => file.name.toLowerCase()));
    let index = imageFile.value ? 0 : 1;
    while (true) {
        const suffix = index === 0 ? '' : index === 1 ? ' - 副本' : ` - 副本 (${index})`;
        const limit = stemLimit.value - suffix.length;
        let prefix = base.slice(0, limit);
        if (/[\ud800-\udbff]$/.test(prefix)) prefix = prefix.slice(0, -1);
        const candidate = prefix.trimEnd() + suffix;
        if (!names.has((candidate + extension.value).toLowerCase())) return candidate;
        index++;
    }
}

/**
 * 打开原文件改名或复制操作，清除之前编辑图片时的暂存文件。
 * @param {object} file 原文档元数据。
 * @param {string} action 普通复制或改名命令。
 * @param {object[]} files 文件库中用于检查副本重名的条目。
 * @returns {void} 初始化本次文件操作。
 * @author WangYunL 2026-12-19
 */
function show(file, action, files) {
    if (saving.value) return;
    imageFile.value = null;
    source.value = file;
    copying.value = action === 'copy';
    folderId.value = libraryRoot;
    const base = file.name.slice(0, -extension.value.length);
    stem.value = copying.value ? suggestCopy(base, files) : base;
    clearError();
    visible.value = true;
}

/**
 * 暂存已经编码的图片，只有用户确认后才向所选目录上传。
 * @param {object} sourceFile 预览的原图元数据。
 * @param {File} generatedFile 编辑后生成的 PNG 或 JPEG 文件。
 * @param {object[]} files 当前文件库的文件元数据。
 * @param {string} preferredFolderId 优先保存到的源目录标识，无权限时改选未归档。
 * @returns {void} 打开图片副本保存弹窗。
 * @author WangYunL 2026-12-19
 */
function showImageCopy(sourceFile, generatedFile, files, preferredFolderId) {
    if (saving.value || !generatedFile?.size || !/\.(?:png|jpe?g)$/iu.test(generatedFile.name)) return;
    source.value = sourceFile;
    copying.value = true;
    imageFile.value = generatedFile;
    folderId.value = destinations.value.some(item => item.id === preferredFolderId) ? preferredFolderId : libraryRoot;
    stem.value = suggestCopy(generatedFile.name.slice(0, -extension.value.length), files);
    clearError();
    visible.value = true;
}

/**
 * 关闭动画结束后释放图片字节，弹窗已重新打开时保留新操作。
 * @returns {void} 清空已关闭弹窗的临时图片。
 * @author WangYunL 2026-12-19
 */
function releaseImage() {
    if (!visible.value) imageFile.value = null;
}

function clearError() {
    error.value = '';
    conflict.value = false;
    operationId = undefined;
}

function refresh() {
    visible.value = false;
    emit('refresh');
}

/**
 * 发布当前图片字节，向共享目录重试相同请求时复用操作标识。
 * @param {object|null} destination 共享文件夹，未归档时为空。
 * @returns {Promise<object>} 服务端新建的独立图片元数据。
 * @author WangYunL 2026-12-19
 */
function uploadImage(destination) {
    const body = new FormData();
    body.append('file', imageFile.value, targetName.value);
    if (destination) body.append('operationId', operationId ||= newOperation());
    const path = destination ? `document-folders/${encode(destination.id)}/upload` : 'documents';
    return request(path, { method: 'POST', body });
}

/**
 * 提交已确认的改名或副本，生成的图片始终使用独立的文件上传入口。
 * @param {boolean} openCopy 保存后是否查看或编辑副本。
 * @returns {Promise<void>} 成功时通知文件库刷新，失败时保留当前名称和位置。
 * @author WangYunL 2026-12-19
 */
async function submit(openCopy) {
    if (!visible.value || !canSubmit.value || saving.value || conflict.value) return;
    saving.value = true;
    error.value = '';
    try {
        const destination = copying.value && folderId.value !== libraryRoot ? selectedDestination.value : null;
        const action = imageFile.value ? 'image-copy' : copying.value ? 'copy' : 'rename';
        let result;
        if (imageFile.value) {
            result = await uploadImage(destination);
            if (!result?.id) throw new Error('未能确认保存结果，请先在文件库中核对图片。');
        } else {
            const body = { name: targetName.value };
            if (copying.value) body.operationId = operationId ||= newOperation();
            else body.expectedName = source.value.name;
            result = destination
                ? await post(`document-folders/${encode(destination.id)}/copy`, { ...body, sourceId: source.value.id })
                : await post(`documents/${encode(source.value.id)}/${action}`, body);
        }
        visible.value = false;
        emit('saved', result, action, openCopy, destination);
    } catch (failure) {
        conflict.value = !imageFile.value && failure?.status === 409;
        const uncertain = imageFile.value && folderId.value === libraryRoot;
        error.value = message(failure, uncertain ? '未能确认保存结果，请先在文件库中核对图片。' : `${title.value}失败，请重试。`);
    } finally {
        saving.value = false;
    }
}

defineExpose({ show, showImageCopy });
</script>

<style scoped>
/* 原名称和提交名称随内容换行，长中文或连续编号也可完整阅读。@author WangYunL */
.file-action__source { margin: 0; padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.file-action__source dt { color: var(--office-muted); font-size: 13px; }
.file-action__source dd { margin: 4px 0 0; color: var(--office-ink); font-weight: 600; }
.file-action__preview, .file-action__source dd { overflow-wrap: anywhere; }
.file-action__preview { margin: 0; color: var(--office-ink); }
.file-action .form-help { margin: 0; }
.file-action__destination { display: grid; gap: 6px; min-width: 0; overflow-wrap: anywhere; }
</style>
