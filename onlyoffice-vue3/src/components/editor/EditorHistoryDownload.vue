<template>
    <ElDropdown trigger="click" :disabled="downloading || (!original && !revised)" @command="download">
        <button type="button" class="button button--quiet" :disabled="downloading || (!original && !revised)">
            {{ downloading ? '正在下载版本…' : '下载所选版本' }}
        </button>
        <template #dropdown>
            <!-- 版本下载、压缩包和清单各使用对应的离线图标。@author WangYunL -->
            <ElDropdownMenu>
                <ElDropdownItem v-if="original" command="original"><WorkspaceIcon name="download" />下载原稿 · {{ versionLabel(original) }}</ElDropdownItem>
                <ElDropdownItem v-if="revised" command="revised"><WorkspaceIcon name="download" />下载新版 · {{ versionLabel(revised) }}</ElDropdownItem>
                <ElDropdownItem v-if="canBundle" command="bundle"><WorkspaceIcon name="compress" />打包所选版本（ZIP）</ElDropdownItem>
                <ElDropdownItem v-if="versions?.length" command="catalog" divided><WorkspaceIcon name="list" />导出版本清单（CSV）</ElDropdownItem>
            </ElDropdownMenu>
        </template>
    </ElDropdown>
</template>

<script setup>
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { computed, onBeforeUnmount, ref } from 'vue';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { exportEditorVersionList } from '@/utils/editorHistoryExport.js';

/** 下载时间线工具栏中选定的不可变版本，并沿用文件库的访问验证。@author WangYunL */
const props = defineProps({ original: Object, revised: Object, versions: Array, title: String, fileType: String, sessionKey: String });
const emit = defineEmits(['feedback']);
const downloading = ref(false);
const canBundle = computed(() => Boolean(props.sessionKey && props.original && props.revised
    && props.original.digest !== props.revised.digest));
let operation;

function versionLabel(version) {
    return version.version ? `版本 ${version.version}` : '当前打开的版本';
}

async function download(side) {
    if (side === 'catalog') {
        exportEditorVersionList(props);
        emit('feedback', '版本清单已交给浏览器保存', 'success');
        return;
    }
    if (downloading.value) return;
    const attachment = side === 'bundle' ? bundleRequest() : versionRequest(side);
    if (!attachment) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    try {
        await downloadAttachment(attachment.path, attachment.name, current.signal, attachment.options);
        if (!current.signal.aborted) emit('feedback', '版本已交给浏览器保存', 'success');
    } catch (failure) {
        if (!current.signal.aborted) emit('feedback', message(failure, '无法下载所选版本，请重试。'), 'error');
    } finally {
        if (operation === current) {
            operation = undefined;
            downloading.value = false;
        }
    }
}

function versionRequest(side) {
    const selected = side === 'original' ? props.original : props.revised;
    if (!selected) return null;
    return {
        path: `documents/${encode(selected.fileId)}/versions/${encode(selected.digest)}/download`,
        name: `${versionLabel(selected)}.${props.fileType}`
    };
}

/** 点击时冻结有序文件和摘要；服务器按当前时间线校验打包来源。@author WangYunL */
function bundleRequest() {
    if (!canBundle.value) return null;
    const reference = ({ fileId, digest }) => ({ fileId, digest });
    return {
        path: `onlyoffice/editor-history/${encode(props.sessionKey)}/bundle`,
        name: '版本留档.zip',
        options: { method: 'POST', json: { original: reference(props.original), revised: reference(props.revised) } }
    };
}

onBeforeUnmount(() => operation?.abort());
</script>
