<template>
    <ElDialog v-model="visible" :title="picking ? '选择文件' : fileScope ? '查找此文件的工具' : '文档工具'"
        width="min(520px, calc(100% - 24px))" append-to-body
        @opened="focusSearch" @closed="runSelection">
        <DocumentToolFilePicker v-if="picking" :tool="picking.tool" :files="candidates" :folder-path="folderPath"
            @select="selectFile" @back="backToTools" />
        <div v-else class="document-tools">
            <p v-if="fileScope" class="document-tools__filename">{{ fileScope.name }}</p>
            <input ref="searchField" v-model="query" class="document-tools__search" type="search" maxlength="120"
                role="combobox" aria-label="查找文档工具" aria-autocomplete="list" :aria-controls="listId" aria-expanded="true"
                :aria-activedescendant="results[active] ? optionId(results[active].key) : undefined"
                placeholder="搜索工具名称或关键词" @keydown="searchKey">
            <div v-if="storageKey && activeTool" class="document-tools__actions">
                <button type="button" @click="togglePin(activeTool.key)">
                    {{ pinned.includes(activeTool.key) ? '取消固定' : '固定' }}「{{ activeTool.label }}」
                </button>
                <button v-if="!query.trim() && recent.length" type="button" @click="clearRecent">清除最近使用</button>
            </div>
            <p v-if="!results.length" class="document-tools__empty" role="status">没有匹配的文档工具。</p>
            <ul :id="listId" ref="resultList" class="document-tools__list" role="listbox" aria-label="文档工具">
                <li v-for="(item, index) in results" :id="optionId(item.key)" :key="item.key" role="option"
                    :aria-selected="index === active" @mousedown.prevent @click="select(item)">
                    <WorkspaceIcon :name="item.icon" aria-hidden="true" />
                    {{ item.label }}
                    <small v-if="pinned.includes(item.key)">已固定</small>
                    <small v-else-if="!query.trim() && recent.includes(item.key)">最近使用</small>
                    <small v-else-if="!fileScope && item.formats">选文件</small>
                </li>
            </ul>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, ref, shallowRef, useId, watch } from 'vue';
import { ElDialog } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import DocumentToolFilePicker from './DocumentToolFilePicker.vue';
import { readSession, writeSession } from '@/utils/sessionStorage.js';
import { documentFileToolKeys, documentFileTools, globalFileTools } from '@/utils/documentFileTools.js';

/** 使用原有命令键和权限条件，名称与关键词共用一份工具清单。@author WangYunL */
const props = defineProps({
    canUploadFolder: Boolean, canUseExternal: Boolean, canUseTrash: Boolean, username: String,
    files: { type: Array, required: true },
    folderPath: { type: Function, required: true },
    fileToolDisabled: { type: Function, required: true }
});
const emit = defineEmits(['command']);
const visible = ref(false);
const fileScope = shallowRef(null);
const picking = shallowRef(null);
const disabledKeys = shallowRef([]);
const query = ref('');
const active = ref(0);
const searchField = ref(null);
const resultList = ref(null);
const recent = ref([]);
const pinned = ref([]);
const recentLimit = 5;
const storageKey = computed(() => props.username ? `onlyoffice:recent-document-tools:${props.username}` : '');
const pinKey = computed(() => props.username ? `onlyoffice:pinned-document-tools:${props.username}` : '');
const listId = useId();
const optionId = key => `${listId}-${key}`;
let selection;
const tools = [
    { key: 'upload-folder', label: '上传文件夹', icon: 'folder', terms: '目录 批量', allowed: 'canUploadFolder' },
    // ZIP 在本机展开后沿用共享目录的上传权限。@author WangYunL 2026-12-19
    { key: 'import-zip', label: '导入 ZIP 压缩包', icon: 'upload', terms: 'zip 解压 预览 导入文件夹 批量上传 解包', allowed: 'canUploadFolder' },
    { key: 'markdown-word', label: 'Markdown 创建 Word', icon: 'word', terms: 'md docx 导入 文本' },
    { key: 'csv-excel', label: 'CSV 导入 Excel', icon: 'sheet', terms: 'xlsx tsv 剪贴板 粘贴 分列 导入表格' },
    { key: 'conversion-queue', label: '格式转换', icon: 'convert', terms: '批量 转换队列 导出 docx xlsx pptx pdf' },
    { key: 'pdf-pages', label: 'PDF 页面整理', icon: 'pages', terms: '合并 拆分 旋转 提取 调整页序' },
    // 让用户可以从“草稿”和“续填”找到个人表单入口。@author WangYunL 2026-12-20
    { key: 'pdf-forms', label: 'PDF 表单', icon: 'form', terms: '填写 提交 预览 个人草稿 继续填写 续填 历史字段' },
    { key: 'templates', label: '我的模板', icon: 'copy', terms: '个人模板 批量生成 样稿 填写表 套打' },
    { key: 'shares', label: '文档分享', icon: 'share', terms: '共享 只读 链接 到期 撤销' },
    { key: 'compare', label: '比较 Word 文档', icon: 'word', terms: 'docx 对比 差异' },
    { key: 'compare-pdf', label: '比较 PDF', icon: 'pdf', terms: '对比 差异' },
    { key: 'compare-workbook', label: '比较 Excel 工作簿', icon: 'sheet', terms: 'xlsx 对比 差异 表格' },
    { key: 'compare-presentation', label: '比较 PPTX 幻灯片', icon: 'slides', terms: '演示文稿 对比 差异' },
    { key: 'compare-presentation-pdf', label: '比较 PPTX 与 PDF', icon: 'slides', terms: '演示文稿 对比 差异' },
    { key: 'compare-word-pdf', label: '比较 Word 与 PDF', icon: 'word', terms: 'docx 对比 差异' },
    { key: 'compare-workbook-pdf', label: '比较 Excel 与 PDF', icon: 'sheet', terms: 'xlsx 对比 差异 表格' },
    { key: 'recent', label: '最近比较', icon: 'history', terms: '历史 记录 对比' },
    { key: 'duplicates', label: '查找重复文件', icon: 'search', terms: '重复 文件 同名 查重' },
    { key: 'verify-version-archive', label: '校验版本留档包', icon: 'shield', terms: '版本 归档 完整性 ZIP' },
    { key: 'verify-zip-checksums', label: '校验 ZIP 文件清单', icon: 'shield', terms: 'SHA-256 SHA256 校验值 交接 压缩包 完整性' },
    { key: 'verify-local-checksum', label: '校验本地文件 SHA-256', icon: 'shield', terms: '单文件 散件 哈希 SHA256 校验值 完整性' },
    { key: 'external', label: '外部文档', icon: 'link', terms: '链接 URL', allowed: 'canUseExternal' },
    { key: 'pdf', label: '临时 Word 转 PDF', icon: 'pdf', terms: 'docx 格式 转换' },
    { key: 'diagnostics', label: '文档服务诊断', icon: 'settings', terms: 'ONLYOFFICE 健康 连接 检查' },
    { key: 'trash', label: '回收站', icon: 'trash', terms: '恢复 已删除', allowed: 'canUseTrash' }
];
const permitted = computed(() => fileScope.value
    ? documentFileTools(fileScope.value).filter(item => !disabledKeys.value.includes(item.key))
    : [...tools.filter(item => !item.allowed || props[item.allowed]), ...globalFileTools]);
const candidates = computed(() => {
    if (!picking.value || picking.value.account !== storageKey.value) return [];
    const key = picking.value.tool.key;
    return props.files.filter(file => !props.fileToolDisabled(file, key)
        && documentFileTools(file).some(tool => tool.key === key));
});
const knownKeys = new Set([...tools.map(item => item.key), ...documentFileToolKeys]);
const formatTerms = { docx: 'docx word', xlsx: 'xlsx excel', pptx: 'pptx powerpoint', pdf: 'pdf' };
/** 空搜索优先排列固定项，随后显示去重后的最近使用，权限条件始终生效。@author WangYunL */
const results = computed(() => {
    const words = query.value.normalize('NFKC').toLocaleLowerCase().trim().split(/\s+/u).filter(Boolean);
    if (!words.length) {
        const byKey = new Map(permitted.value.map(item => [item.key, item]));
        return [...new Set([...pinned.value, ...recent.value, ...byKey.keys()])].map(key => byKey.get(key)).filter(Boolean);
    }
    return permitted.value.filter(item => {
        const label = item.label.toLocaleLowerCase().replace(/\s+/gu, '');
        const format = fileScope.value ? formatTerms[fileScope.value.fileType] || fileScope.value.fileType : item.formats;
        const terms = (item.terms + ' ' + (format || '')).toLocaleLowerCase();
        return words.every(word => label.includes(word) || terms.includes(word));
    });
});
const activeTool = computed(() => results.value[active.value]);
watch(storageKey, key => {
    const stored = key ? readSession(key) : null;
    recent.value = savedTools(stored).slice(0, recentLimit);
}, { immediate: true });
watch(pinKey, key => {
    try {
        pinned.value = key ? savedTools(JSON.parse(localStorage.getItem(key))) : [];
    } catch {
        pinned.value = [];
    }
}, { immediate: true });
watch(results, () => {
    active.value = 0;
    if (resultList.value) resultList.value.scrollTop = 0;
}, { flush: 'post' });

function show(file = null, disabled = []) {
    selection = undefined;
    picking.value = null;
    fileScope.value = file;
    disabledKeys.value = disabled;
    query.value = '';
    active.value = 0;
    visible.value = true;
}

function focusSearch() {
    searchField.value?.focus();
}

function select(item) {
    if (!visible.value || !item) return;
    if (!fileScope.value && item.formats) {
        picking.value = { tool: item, account: storageKey.value };
        return;
    }
    selection = { key: item.key, account: storageKey.value, fileId: fileScope.value?.id };
    visible.value = false;
}

/** 只在确认具体文件时记录最近使用。@author WangYunL */
function selectFile(fileId) {
    if (!visible.value || !picking.value || !candidates.value.some(file => file.id === fileId)) return;
    const { tool, account } = picking.value;
    selection = { key: tool.key, account, fileId };
    visible.value = false;
}

async function backToTools() {
    picking.value = null;
    await nextTick();
    focusSearch();
    scrollActive();
}

/** 关闭搜索弹窗并归还焦点后，由文件库打开对应工具。@author WangYunL */
function runSelection() {
    const chosen = selection;
    selection = undefined;
    picking.value = null;
    if (!chosen || chosen.account !== storageKey.value || !permitted.value.some(tool => tool.key === chosen.key)) return;
    if (chosen.account) {
        recent.value = [chosen.key, ...recent.value.filter(key => key !== chosen.key)].slice(0, recentLimit);
        writeSession(chosen.account, recent.value);
    }
    emit('command', chosen.key, chosen.fileId);
}

function clearRecent() {
    recent.value = [];
    if (storageKey.value) writeSession(storageKey.value, recent.value);
    void nextTick(focusSearch);
}

function savedTools(items) {
    return Array.isArray(items) ? [...new Set(items)].filter(key => knownKeys.has(key)) : [];
}

/** 固定偏好仅保存工具键，账号切换及受限工具仍按当前权限处理。@author WangYunL */
async function togglePin(key) {
    const account = pinKey.value;
    if (!account || !permitted.value.some(item => item.key === key)) return;
    pinned.value = pinned.value.includes(key) ? pinned.value.filter(item => item !== key) : [...pinned.value, key];
    try {
        localStorage.setItem(account, JSON.stringify(pinned.value));
    } catch {
        // 浏览器阻止写入时，保留本页面的固定状态。@author WangYunL
    }
    await nextTick();
    if (!visible.value || account !== pinKey.value) return;
    active.value = Math.max(0, results.value.findIndex(item => item.key === key));
    focusSearch();
    scrollActive();
}

function searchKey(event) {
    if (event.isComposing || !results.value.length) return;
    if (event.key === 'Enter') {
        event.preventDefault();
        select(results.value[active.value]);
        return;
    }
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
    event.preventDefault();
    const delta = event.key === 'ArrowDown' ? 1 : -1;
    active.value = Math.max(0, Math.min(results.value.length - 1, active.value + delta));
    void nextTick(scrollActive);
}

function scrollActive() {
    const item = activeTool.value;
    if (item && visible.value) document.getElementById(optionId(item.key))?.scrollIntoView({ block: 'nearest' });
}

defineExpose({ show });
</script>

<style scoped>
/* 保持工具列表独立滚动，窄屏可继续从输入框进行键盘操作。@author WangYunL */
.document-tools { display: grid; gap: 10px; }
.document-tools__filename { margin: 0; overflow-wrap: anywhere; color: var(--office-muted); }
.document-tools__search { padding: 8px 10px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
.document-tools__list { display: grid; gap: 2px; list-style: none; padding: 0; margin: 0; max-height: min(54dvh, 380px); overflow: auto; }
.document-tools__list li { display: flex; align-items: center; gap: 8px; padding: 8px; min-height: 38px; border-radius: 5px; cursor: pointer; }
.document-tools__list li:hover, .document-tools__list li[aria-selected='true'] { background: var(--el-color-primary-light-9); color: var(--el-color-primary); }
.document-tools__empty { margin: 0; color: var(--office-muted); }
.document-tools__actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 4px 12px; }
.document-tools__actions button { color: var(--office-accent); background: none; border: 0; cursor: pointer; padding: 4px; }
.document-tools__list small { margin-inline-start: auto; color: var(--office-muted); }
</style>
