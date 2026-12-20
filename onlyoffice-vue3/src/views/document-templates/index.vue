<template>
    <section class="workspace-content document-workspace template-workspace" aria-labelledby="document-templates-title">
        <WorkspacePageHeader heading-id="document-templates-title" title="我的模板" icon="copy"
            description="保存常用 Word、Excel 和 PPT 版式，随时创建新文档。">
            <ElButton type="primary" class="document-command" @click="captureFromLibrary">
                <WorkspaceIcon name="plus" />从文件库添加
            </ElButton>
        </WorkspacePageHeader>

        <section class="document-library" aria-label="模板列表">
            <header class="document-library__bar workspace-list-bar">
                <div class="workspace-list-heading"><h2>模板列表</h2><span class="workspace-list-count">{{ resultCount }}</span></div>
                <div class="document-library__filters workspace-actions">
                    <ElInput v-model="query" class="document-search" aria-label="搜索模板" placeholder="搜索模板名称" clearable>
                        <template #prefix><WorkspaceIcon name="search" /></template>
                    </ElInput>
                    <label class="document-sort">类型
                        <select v-model="type" aria-label="模板类型">
                            <option value="">全部</option>
                            <option v-for="(label, value) in typeLabels" :key="value" :value="value">{{ label }}</option>
                        </select>
                    </label>
                    <ElButton class="document-command" :loading="loading" @click="loadTemplates"><WorkspaceIcon name="refresh" />刷新</ElButton>
                </div>
            </header>
            <p v-if="listError || (loading && !templates.length)" class="list-message" role="status">{{ listError || '正在读取模板…' }}</p>
            <div v-else-if="!visibleTemplates.length" class="document-library__empty">
                <span class="document-empty__glyph" aria-hidden="true"><WorkspaceIcon :name="filtered ? 'search' : 'layers'" /></span>
                <p class="document-empty__heading">{{ filtered ? '没有匹配的模板' : '还没有个人模板' }}</p>
                <ElButton v-if="filtered" @click="resetFilters">清除筛选</ElButton>
                <ElButton v-else plain type="primary" @click="captureFromLibrary">添加第一个模板</ElButton>
            </div>
            <ul v-else class="document-template-list">
                <li v-for="item in visibleTemplates" :key="item.id" class="template-row">
                    <span class="template-type" :data-type="item.fileType">{{ typeLabels[item.fileType] }}</span>
                    <div class="template-copy">
                        <strong>{{ item.name }}</strong>
                        <span>{{ formatSize(item.size) }} · 添加于 {{ formatDate(item.createdAt) }}</span>
                    </div>
                    <div class="template-actions workspace-actions">
                        <ElButton text class="workspace-action" :aria-label="`预览 ${item.name}`" @click="preview(item)">
                            <WorkspaceIcon name="eye" />预览
                        </ElButton>
                        <ElButton type="primary" plain :aria-label="`使用模板 ${item.name}`" @click="showAction('create', item)">使用模板</ElButton>
                        <WorkspaceActionMenu>
                            <ElButton text class="workspace-action" :aria-label="`更多模板操作 ${item.name}`">更多<WorkspaceIcon name="chevron-down" /></ElButton>
                            <template #items>
                                <ElDropdownItem v-if="item.fileType === 'docx'" @click="mergeDialog.show(item)">
                                    <WorkspaceIcon name="layers" />批量生成
                                </ElDropdownItem>
                                <ElDropdownItem @click="showAction('remove', item)"><WorkspaceIcon name="trash" />移除模板</ElDropdownItem>
                            </template>
                        </WorkspaceActionMenu>
                    </div>
                </li>
            </ul>
        </section>

        <ElDialog v-model="visible" :title="dialogTitles[action]" class="document-dialog" width="min(560px, calc(100% - 28px))"
            append-to-body destroy-on-close :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving">
            <form class="document-dialog__stack" @submit.prevent="submit">
                <div v-if="action === 'capture'" class="template-field">
                    <label for="template-source">源文件</label>
                    <ElSelect id="template-source" v-model="sourceId" aria-label="源文件" placeholder="搜索或选择文件" filterable
                        popper-class="template-source-menu" :disabled="saving" :loading="sourceLoading" @change="suggestName">
                        <ElOption v-for="file in selectableSources" :key="file.id" :value="file.id" :label="file.name">
                            <span class="template-source-name">{{ file.name }}</span>
                            <small>{{ formatDate(file.updatedAt) }} · {{ formatSize(file.size) }}</small>
                        </ElOption>
                    </ElSelect>
                    <small>使用文件已保存的内容生成独立模板。</small>
                    <ElButton v-if="sourceFailed" text @click="loadSources">重试读取源文件</ElButton>
                </div>
                <p v-if="action === 'remove'" class="template-dialog-name">移除「{{ selected?.name }}」？从该模板创建的文件会保留。</p>
                <div v-else class="template-field">
                    <label for="template-name">{{ action === 'capture' ? '模板名称' : '新文件名' }}</label>
                    <ElInput id="template-name" v-model="name" :disabled="saving" maxlength="195">
                        <template v-if="extension" #append>.{{ extension }}</template>
                    </ElInput>
                </div>
                <p v-if="actionError" class="document-dialog__error" role="alert">{{ actionError }}</p>
                <div class="document-dialog__footer">
                    <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                    <ElButton v-if="action === 'create'" native-type="submit" value="save" :disabled="!canSubmit || saving">仅创建</ElButton>
                    <ElButton native-type="submit" :type="action === 'remove' ? 'danger' : 'primary'" :loading="saving" :disabled="!canSubmit">
                        {{ submitLabels[action] }}
                    </ElButton>
                </div>
            </form>
        </ElDialog>
        <DocumentTemplateMergeDialog ref="mergeDialog" :pending="pending" @open="emit('open', $event)" @reload="emit('reload')" />
    </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ElButton, ElDialog, ElDropdownItem, ElInput, ElOption, ElSelect } from 'element-plus';
import { encode, message, post, request } from '@/api/http.js';
import { formatDate, formatSize } from '@/utils/format.js';
import DocumentTemplateMergeDialog from '@/components/document/DocumentTemplateMergeDialog.vue';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import '@/assets/styles/documents.css';

/** 个人模板页只管理模板；预览、编辑和文件库刷新使用现有工作台。@author WangYunL */
defineOptions({ name: 'WorkspaceDocumentTemplates' });
const props = defineProps({ pending: { type: Array, default: () => [] } });
const emit = defineEmits(['open', 'notice', 'reload']);
const typeLabels = { docx: 'Word', xlsx: 'Excel', pptx: 'PowerPoint' };
const dialogTitles = { capture: '添加个人模板', create: '从模板创建文档', remove: '移除个人模板' };
const submitLabels = { capture: '保存模板', create: '创建并编辑', remove: '确认移除' };
const templates = ref([]);
const loading = ref(false);
const listError = ref('');
const query = ref('');
const type = ref('');
const visible = ref(false);
const action = ref('capture');
const selected = ref(null);
const saving = ref(false);
const actionError = ref('');
const sources = ref([]);
const sourceLoading = ref(false);
const sourceFailed = ref(false);
const sourceId = ref('');
const name = ref('');
const mergeDialog = ref(null);
let listRequest;
let sourceRequest;
let disposed = false;

const filtered = computed(() => Boolean(type.value || query.value.trim()));
const visibleTemplates = computed(() => {
    const keyword = query.value.trim().toLocaleLowerCase();
    return templates.value.filter(item => (!type.value || item.fileType === type.value) && item.name.toLocaleLowerCase().includes(keyword));
});
const resultCount = computed(() => filtered.value ? `${visibleTemplates.value.length} / ${templates.value.length} 份` : `${templates.value.length} 份`);
const selectableSources = computed(() => sources.value.filter(file => !props.pending.includes(file.id)));
const source = computed(() => selectableSources.value.find(file => file.id === sourceId.value));
const extension = computed(() => action.value === 'capture' ? source.value?.fileType : selected.value?.fileType);
const canSubmit = computed(() => action.value === 'remove' || Boolean(name.value.trim() && extension.value));

async function loadTemplates() {
    listRequest?.abort();
    const current = new AbortController();
    listRequest = current;
    loading.value = true;
    listError.value = '';
    try {
        const rows = await request('document-templates', { signal: current.signal });
        if (!current.signal.aborted) templates.value = rows;
    } catch (failure) {
        if (!current.signal.aborted) listError.value = message(failure, '暂时无法读取模板，请重试。');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function loadSources() {
    sourceRequest?.abort();
    const current = new AbortController();
    sourceRequest = current;
    sources.value = [];
    sourceLoading.value = true;
    sourceFailed.value = false;
    actionError.value = '';
    try {
        const files = await request('document-templates/sources', { signal: current.signal });
        if (!current.signal.aborted) sources.value = files;
    } catch (failure) {
        if (current.signal.aborted) return;
        sourceFailed.value = true;
        actionError.value = message(failure, '暂时无法读取源文件，请重试。');
    } finally {
        if (!current.signal.aborted) sourceLoading.value = false;
    }
}

function resetFilters() {
    query.value = '';
    type.value = '';
}

function showAction(kind, item = null) {
    sourceRequest?.abort();
    action.value = kind;
    selected.value = item;
    sourceId.value = '';
    name.value = item?.name.replace(/\.[^.]+$/u, '') || '';
    actionError.value = '';
    visible.value = true;
}

function captureFromLibrary() {
    showAction('capture');
    void loadSources();
}

function suggestName() {
    name.value = source.value?.name.replace(/\.[^.]+$/u, '') || '';
    actionError.value = '';
}

function preview(item) {
    emit('open', { title: item.name, source: { templateId: item.id }, mode: 'view', layout: 'full' });
}

async function submit(event) {
    if (saving.value || !canSubmit.value) return;
    const kind = action.value;
    const id = selected.value?.id;
    const fileName = name.value.trim();
    const edit = event.submitter?.value !== 'save';
    saving.value = true;
    actionError.value = '';
    try {
        if (kind === 'capture') {
            await post('document-templates', { fileId: sourceId.value, name: fileName });
            if (disposed) return;
            resetFilters();
            emit('notice', '个人模板已保存。', 'success');
            void loadTemplates();
        } else if (kind === 'remove') {
            await post(`document-templates/${encode(id)}/remove`, {});
            if (disposed) return;
            emit('notice', '个人模板已移除。', 'success');
            void loadTemplates();
        } else {
            const file = await post(`document-templates/${encode(id)}/documents`, { name: fileName });
            if (disposed) return;
            emit('notice', `已在文件库创建 ${file.name}。`, 'success');
            emit('reload');
            if (edit) emit('open', { title: file.name, source: { fileId: file.id }, mode: 'edit', layout: 'full' });
        }
        visible.value = false;
    } catch (failure) {
        if (!disposed) actionError.value = message(failure, '操作未完成，请重试。');
    } finally {
        saving.value = false;
    }
}

onMounted(loadTemplates);
onUnmounted(() => {
    disposed = true;
    listRequest?.abort();
    sourceRequest?.abort();
});
</script>

<style scoped>
/* 模板名称完整换行，窄屏中的行操作使用整行宽度。@author WangYunL */
.document-template-list { padding: 0; margin: 0; list-style: none; }
.template-row { display: grid; grid-template-columns: 6rem minmax(0, 1fr) auto; gap: 16px; align-items: center; padding: 16px 20px; }
.template-row + .template-row { border-top: 1px solid var(--office-line); }
.template-copy { display: grid; gap: 4px; overflow-wrap: anywhere; }
.template-copy span, .template-field small { color: var(--office-muted); font-size: 12px; }
.template-type { justify-self: start; padding: 4px 9px; border-radius: 6px; background: var(--office-accent-soft); color: var(--office-accent); font-size: 12px; font-weight: 650; }
.template-type[data-type='xlsx'] { background: #e7f2eb; color: #226345; }
.template-type[data-type='pptx'] { background: #fbede7; color: #933f23; }
.template-actions { justify-content: flex-end; }
.template-field { display: grid; gap: 6px; min-width: 0; }
.template-field label { font-weight: 600; }
.template-dialog-name { margin: 0; overflow-wrap: anywhere; }
:global(.template-source-menu .el-select-dropdown__item) { height: auto; white-space: normal; padding-block: 7px; line-height: 1.45; }
.template-source-name { display: block; overflow-wrap: anywhere; }
:global(.template-source-menu .el-select-dropdown__item small) { display: block; color: var(--el-text-color-secondary); }
@container workspace-page (max-width: 650px) {
    .template-row { grid-template-columns: auto minmax(0, 1fr); gap: 8px 12px; padding: 14px; }
    .template-actions { grid-column: 1 / -1; justify-content: flex-start; }
}
</style>
