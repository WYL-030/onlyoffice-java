<template>
    <ElDialog v-model="visible" :title="markdownMode ? 'Markdown 创建 Word' : '新建文档'"
        :width="markdownMode ? 'min(680px, calc(100% - 28px))' : 'min(470px, calc(100% - 28px))'" class="document-dialog" append-to-body
        :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving">
        <form class="document-dialog__stack" @submit.prevent="create">
            <p v-if="folderTarget" class="form-help blank-document-target">目标文件夹 · {{ folderTarget.path }}</p>
            <p v-else class="form-help blank-document-target">目标位置 · 文件库未归档</p>
            <label v-if="!markdownMode" for="blank-document-type">文件类型
                <select id="blank-document-type" v-model="type" :disabled="saving" @change="resetOperation">
                    <option value="docx">Word 文档 (.docx)</option>
                    <option value="xlsx">Excel 工作簿 (.xlsx)</option>
                    <option value="pptx">PowerPoint 演示文稿 (.pptx)</option>
                </select>
            </label>
            <label for="blank-document-name">文件名
                <ElInput id="blank-document-name" v-model="name" maxlength="195" :disabled="saving" placeholder="请输入文件名" @input="resetOperation">
                    <template #append>.{{ type }}</template>
                </ElInput>
            </label>
            <template v-if="markdownMode">
                <label for="markdown-word-file">从文件读取 Markdown
                    <input id="markdown-word-file" type="file" accept=".md,.markdown,.txt,text/markdown,text/plain"
                        :disabled="saving" @change="readMarkdownFile">
                </label>
                <label for="markdown-word-source">Markdown 正文
                    <ElInput id="markdown-word-source" v-model="markdown" type="textarea" :rows="10" :maxlength="markdownLimit"
                        :disabled="saving" placeholder="粘贴 Markdown，或从上方选择 UTF-8 文本文件" @input="onMarkdownInput" />
                </label>
                <p class="form-help">支持标题、列表、表格、引用和代码。图片以替代文字导入。</p>
            </template>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="saving" @click="visible = false">取消</ElButton>
                <ElButton native-type="submit" value="save" :disabled="!canCreate || saving">仅创建</ElButton>
                <ElButton type="primary" native-type="submit" :loading="saving" :disabled="!canCreate">创建并编辑</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { encode, message, post } from '@/api/http.js';
import { newOperation } from '@/utils/operationId.js';

/** 新文件按普通文档处理，可创建后继续留在列表或直接在线编辑。@author WangYunL */
const emit = defineEmits(['created']);
const visible = ref(false);
const saving = ref(false);
const type = ref('docx');
const name = ref('');
const error = ref('');
const folderTarget = ref(null);
const markdownMode = ref(false);
const markdown = ref('');
const markdownLimit = 65536;
const sourceLoading = ref(false);
const canCreate = computed(() => Boolean(name.value.trim()) && (!markdownMode.value || Boolean(markdown.value.trim()))
    && !sourceLoading.value);
let sourceRead = 0;
let operationId;

function show(target, fromMarkdown = false) {
    type.value = 'docx';
    markdownMode.value = fromMarkdown;
    markdown.value = '';
    sourceLoading.value = false;
    sourceRead++;
    name.value = '';
    error.value = '';
    folderTarget.value = target || null;
    resetOperation();
    visible.value = true;
}

/** 文件读取受当前输入约束，关闭弹窗或手工编辑后忽略迟到的读取结果。@author WangYunL */
async function readMarkdownFile(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    const current = ++sourceRead;
    sourceLoading.value = true;
    error.value = '';
    try {
        if (file.size > markdownLimit * 4) throw new Error('Markdown 文本最多 65536 个字符。');
        const bytes = await file.arrayBuffer();
        if (current !== sourceRead || !visible.value) return;
        let text;
        try {
            text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
        } catch {
            throw new Error('请选择 UTF-8 编码的 Markdown 文件。');
        }
        if (text.length > markdownLimit) throw new Error('Markdown 文本最多 65536 个字符。');
        markdown.value = text;
        if (!name.value.trim()) name.value = file.name.replace(/\.(?:md|markdown|txt)$/i, '').slice(0, 195);
        resetOperation();
    } catch (failure) {
        if (current === sourceRead) error.value = message(failure, '无法读取 Markdown 文件。');
    } finally {
        if (current === sourceRead) sourceLoading.value = false;
    }
}

function onMarkdownInput() {
    sourceRead++;
    sourceLoading.value = false;
    resetOperation();
}

/** 只有用户改变新建参数时才换标识，同一请求可重试。@author WangYunL */
function resetOperation() {
    operationId = undefined;
}

async function create(event) {
    if (saving.value || !canCreate.value) return;
    const edit = event.submitter?.value !== 'save';
    saving.value = true;
    error.value = '';
    try {
        const target = folderTarget.value;
        const body = { name: name.value.trim(), fileType: type.value };
        if (target || markdownMode.value) body.operationId = operationId ||= newOperation();
        const blankPath = target ? `document-folders/${encode(target.id)}/blank` : 'documents/blank';
        if (markdownMode.value) Object.assign(body, { text: markdown.value, folderId: target?.id });
        const file = await post(markdownMode.value ? 'documents/markdown' : blankPath, body);
        visible.value = false;
        emit('created', file, edit, target);
    } catch (failure) {
        error.value = message(failure, '新建失败，请重试。');
    } finally {
        saving.value = false;
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 使用工作台现有颜色，输入与类型在窄屏同样保留足够宽度。@author WangYunL */
select { width: 100%; min-height: 36px; padding: 6px 10px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.blank-document-target { margin: 0; overflow-wrap: anywhere; }
</style>
