<template>
    <section class="pdf-draft" aria-label="个人草稿" :aria-busy="Boolean(action)">
        <div v-if="confirmation" class="pdf-draft__actions" role="group" aria-label="确认草稿操作">
            <span>{{ prompts[confirmation].question }}</span>
            <ElButton native-type="button" @click="confirmation = ''">取消</ElButton>
            <ElButton native-type="button" :type="confirmation === 'remove' ? 'danger' : 'primary'"
                :disabled="sending" @click="confirm">{{ prompts[confirmation].button }}</ElButton>
        </div>
        <div v-else class="pdf-draft__actions">
            <ElButton native-type="button" :loading="action === 'save'" :disabled="blocked || unavailable || incompatible"
                @click="save">保存草稿</ElButton>
            <ElButton v-if="draft && !incompatible && (!activeRevision || dirty)" native-type="button"
                :disabled="blocked || unavailable" @click="restore">恢复草稿</ElButton>
            <ElButton v-if="draft" native-type="button" link :disabled="blocked || unavailable"
                :loading="action === 'remove'" @click="confirmation = 'remove'">删除草稿</ElButton>
            <ElButton v-if="draft || error" native-type="button" link :disabled="blocked"
                @click="read()">重新读取草稿</ElButton>
            <span v-if="dirty" class="pdf-draft__dirty" role="status">有未保存的修改</span>
        </div>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-else-if="action === 'read'" role="status" class="form-help">正在读取个人草稿…</p>
        <p v-else-if="incompatible" role="status" class="form-help">这份草稿对应的模板已变更，可删除旧草稿后重新保存。</p>
        <p v-else-if="notice || draft" role="status" class="form-help">
            {{ dirty && activeRevision ? '' : notice }}<span v-if="draft">上次保存于 {{ formatDate(draft.updatedAt) }}。</span>
        </p>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';

/**
 * 通用 PDF 表单的个人草稿。服务器当前轮次与本地实际采用的轮次分别记录。
 * @author WangYunL
 * @date 2026-12-19
 */
const props = defineProps({
    formId: { type: String, required: true },
    fields: { type: Array, required: true },
    values: { type: Object, required: true },
    resumeDraft: Boolean,
    edited: Boolean,
    sending: Boolean
});
const emit = defineEmits(['restore', 'close']);
const prompts = {
    restore: { question: '使用草稿替换当前填写内容？', button: '确认恢复' },
    save: { question: '用当前填写内容覆盖已有的个人草稿？', button: '确认覆盖' },
    remove: { question: '删除已保存的个人草稿？当前填写内容会保留。', button: '确认删除' },
    close: { question: '当前修改尚未保存，返回后将丢失。可以取消并先保存草稿。', button: '放弃修改并返回' }
};
const draft = shallowRef(null);
const activeRevision = ref('');
const action = ref('');
const confirmation = ref('');
const error = ref('');
const notice = ref('');
const unavailable = ref(false);
const incompatible = computed(() => draft.value?.compatible === false);
const busy = computed(() => Boolean(action.value || confirmation.value));
const blocked = computed(() => busy.value || props.sending);
// 保存及删除时等待服务器回复，初次读取缓慢时仍可退出空白填写页。@author WangYunL 2026-12-19
const exitBlocked = computed(() => blocked.value && (action.value !== 'read' || dirty.value));
const original = signature(props.values);
const current = computed(() => signature(props.values));
const baseline = computed(() => activeRevision.value ? signature(draft.value.values) : original);
const dirty = computed(() => current.value !== baseline.value);
let operation;
const recheck = ref(false);
const submitBlocked = computed(() => busy.value || (unavailable.value && recheck.value));

/**
 * 按模板字段顺序比较快照，保留布尔值、空字符串及多选项的差异。
 * @param {object} values 当前输入或服务器已保存值。
 * @returns {string} 只用于本次填写的内容比较结果。
 * @author WangYunL
 * @date 2026-12-19
 */
function signature(values) {
    return JSON.stringify(props.fields.map(field => values[field.key]));
}

/**
 * 只复制本次会话中的可填写字段，多选值使用独立数组。
 * @param {object} values 待保存或恢复的完整字段映射。
 * @returns {object} 没有原型继承的字段副本。
 * @author WangYunL
 * @date 2026-12-19
 */
function copyValues(values) {
    const copy = Object.create(null);
    for (const field of props.fields) {
        const value = Object.hasOwn(values, field.key) ? values[field.key] : field.value;
        copy[field.key] = Array.isArray(value) ? [...value] : value;
    }
    return copy;
}

/**
 * 将草稿应用到填写页，并绑定本次采用的轮次。
 * @returns {void} 通知父组件替换输入和重置带入撤销记录。
 * @author WangYunL
 * @date 2026-12-19
 */
function applyDraft() {
    if (!draft.value || incompatible.value || unavailable.value || props.sending) return;
    activeRevision.value = draft.value.revision;
    recheck.value = false;
    emit('restore', copyValues(draft.value.values));
    notice.value = '已恢复草稿。';
    error.value = '';
}

/**
 * 发现并发修改时暂停旧轮次操作，保留用户当前输入。
 * @returns {void} 将草稿标记为需重新核对，解除旧的提交关联。
 * @author WangYunL
 * @date 2026-12-19
 */
function conflict() {
    unavailable.value = true;
    recheck.value = true;
    activeRevision.value = '';
    confirmation.value = '';
    error.value = '个人草稿已在其他页面变更，当前输入已保留。请重新读取草稿后核对。';
}

/**
 * 提交草稿请求并核对响应。会话退出时取消请求，保存期间的本地新输入继续保留。
 * @param {'read'|'save'|'remove'} kind 本次草稿操作。
 * @param {boolean} resume 是否来自草稿列表的首次继续填写。
 * @returns {Promise<void>} 更新草稿信息，冲突或请求失败时保留本地输入。
 * @author WangYunL
 * @date 2026-12-19
 */
async function transfer(kind, resume = false) {
    if (blocked.value || (kind !== 'read' && unavailable.value)) return;
    const currentRequest = new AbortController();
    operation = currentRequest;
    action.value = kind;
    error.value = '';
    notice.value = '';
    const endpoint = 'pdf-forms/' + encode(props.formId) + '/draft';
    const options = { signal: currentRequest.signal };
    if (kind !== 'read') {
        options.method = 'POST';
        options.json = { revision: draft.value?.revision || '' };
        if (kind === 'save') options.json.values = copyValues(props.values);
    }
    try {
        const data = await request(endpoint + (kind === 'remove' ? '/remove' : ''), options);
        if (currentRequest.signal.aborted) return;
        if (kind === 'remove' || (kind === 'read' && !data)) {
            activeRevision.value = '';
            draft.value = null;
            unavailable.value = false;
            recheck.value = false;
            if (kind === 'remove') notice.value = '已删除草稿，当前填写内容已保留。';
            else if (resume) notice.value = '这份草稿已不存在。';
            return;
        }
        if (!data?.revision || typeof data.compatible !== 'boolean'
            || (data.compatible && (!data.values || typeof data.values !== 'object' || Array.isArray(data.values)))) {
            throw new Error('无法核对个人草稿，请重新读取。');
        }
        unavailable.value = false;
        if (activeRevision.value !== data.revision || data.compatible === false) activeRevision.value = '';
        // 旧草稿可能省略使用默认值的字段，按模板补全后再比较是否存在新修改。@author WangYunL @date 2026-12-19
        draft.value = data.compatible ? { ...data, values: copyValues(data.values) } : data;
        if (incompatible.value) return;
        if (kind === 'save') {
            activeRevision.value = data.revision;
            recheck.value = false;
            notice.value = '草稿已保存。';
        } else if (resume && !props.edited && !dirty.value) {
            applyDraft();
        } else if (!activeRevision.value) {
            notice.value = '有一份可恢复的个人草稿。直接提交会保留这份草稿。';
        }
    } catch (failure) {
        if (currentRequest.signal.aborted) return;
        if (failure?.status === 409) conflict();
        else {
            if (kind === 'read') unavailable.value = true;
            error.value = message(failure, '暂时无法操作个人草稿，当前填写内容已保留。');
        }
    } finally {
        if (operation === currentRequest) {
            operation = undefined;
            action.value = '';
        }
    }
}

/**
 * 手工更新服务器草稿信息，保留当前输入供用户决定是否恢复。
 * @returns {Promise<void>} 读取本人当前模板对应的草稿。
 * @author WangYunL
 * @date 2026-12-19
 */
function read() {
    return transfer('read');
}

/**
 * 保存当前输入，覆盖尚未采用的草稿前先确认。
 * @returns {void} 启动保存或显示二次确认操作。
 * @author WangYunL
 * @date 2026-12-19
 */
function save() {
    if (blocked.value || unavailable.value || incompatible.value) return;
    if (draft.value && !activeRevision.value) confirmation.value = 'save';
    else void transfer('save');
}

/**
 * 用户主动选择恢复，已有编辑时须再次确认替换。
 * @returns {void} 还原草稿或显示确认操作。
 * @author WangYunL
 * @date 2026-12-19
 */
function restore() {
    if (blocked.value || unavailable.value || incompatible.value || !draft.value) return;
    if (dirty.value || props.edited || recheck.value) confirmation.value = 'restore';
    else applyDraft();
}

/**
 * 返回列表前检查相对于最近一次保存或恢复的修改，避免误丢未保存的输入。
 * @returns {void} 有改动时显示确认，否则通知填写页返回。
 * @author WangYunL
 * @date 2026-12-19
 */
function requestClose() {
    if (exitBlocked.value) return;
    if (dirty.value) confirmation.value = 'close';
    else emit('close');
}

/**
 * 在用户确认后执行本轮草稿操作。
 * @returns {void} 按确认类型恢复输入、覆盖或删除草稿。
 * @author WangYunL
 * @date 2026-12-19
 */
function confirm() {
    if (action.value || props.sending || !confirmation.value) return;
    const kind = confirmation.value;
    confirmation.value = '';
    if (kind === 'close') emit('close');
    else if (kind === 'restore') applyDraft();
    else void transfer(kind);
}

// 确认过程中继续编辑时，需要按新输入重新做出选择。@author WangYunL @date 2026-12-19
watch(current, () => { confirmation.value = ''; });
onMounted(() => transfer('read', props.resumeDraft));
onBeforeUnmount(() => operation?.abort());
defineExpose({ exitBlocked, submitBlocked, activeRevision, conflict, requestClose });
</script>

<style scoped>
.pdf-draft { display: grid; min-width: 0; gap: 6px; overflow-wrap: anywhere; }
.pdf-draft__actions { display: flex; flex-wrap: wrap; gap: 6px 10px; align-items: center; }
.pdf-draft__actions :deep(.el-button) { margin: 0; }
.pdf-draft__dirty { color: var(--office-muted); font-size: 13px; }
.pdf-draft p { margin: 0; }
</style>
