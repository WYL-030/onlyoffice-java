<template>
    <ElDialog v-model="visible" title="演示文稿放映设置" class="document-dialog"
        width="min(560px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="playback-source">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取已保存的放映设置…</p>
        <template v-if="summary">
            <fieldset class="playback-options" :disabled="downloading || stale || summary.signed">
                <legend>放映选项</legend>
                <label v-for="option in options" :key="option.key">
                    <input v-model="draft[option.key]" type="checkbox" @change="clearMessages">
                    {{ option.label }}
                </label>
            </fieldset>
            <fieldset v-if="summary.slideCount" class="playback-options playback-scope" :disabled="downloading || stale || summary.signed">
                <legend>放映范围</legend>
                <label>范围方式
                    <select v-model="scopeKind" @change="clearMessages">
                        <option v-if="summary.scope.kind === 'unknown'" value="unknown">保留原有范围</option>
                        <option value="all">全部幻灯片</option>
                        <option value="range">指定连续页段</option>
                        <option v-if="summary.customShows.length" value="custom">已有自定义放映</option>
                        <option value="new">新建自定义放映</option>
                    </select>
                </label>
                <div v-if="scopeKind === 'range'" class="playback-range">
                    <label>开始页 <input v-model.number="scopeStart" type="number" min="1" :max="summary.slideCount"
                        step="1" @input="clearMessages"></label>
                    <label>结束页 <input v-model.number="scopeEnd" type="number" min="1" :max="summary.slideCount"
                        step="1" @input="clearMessages"></label>
                    <span class="form-help">共 {{ summary.slideCount }} 张</span>
                </div>
                <label v-if="scopeKind === 'custom'">自定义放映
                    <select v-model="scopeId" @change="clearMessages">
                        <option v-for="item in summary.customShows" :key="item.id" :value="item.id">
                            {{ item.name || '未命名放映' }} · {{ item.positions }} 个放映位置
                        </option>
                    </select>
                </label>
                <template v-if="scopeKind === 'new'">
                    <label>放映名称 <input v-model.trim="showName" maxlength="80" @input="clearMessages"></label>
                    <label>放映页序 <input v-model.trim="showOrder" maxlength="960" placeholder="例如 3,1,3" @input="clearMessages"></label>
                    <p class="form-help">填写 1–{{ summary.slideCount }} 范围内的源页码，用逗号分隔，允许重复页。</p>
                </template>
            </fieldset>
            <p v-if="summary.signed" class="form-help">该演示文稿有数字签名，当前可查看放映设置。</p>
            <p v-else class="form-help">修改写入下载的 PPTX 副本。计时开关使用各页已保存的换片时间。</p>
        </template>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error" :disabled="loading || downloading" @click="load">重新读取</ElButton>
            <ElButton type="primary" :loading="downloading" :disabled="!canDownload" @click="download">下载放映设置副本</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 草稿只提交相对已保存快照有变化的放映选项。@author WangYunL */
const options = [
    { key: 'loop', label: '循环放映' },
    { key: 'useTimings', label: '使用已保存的换片计时' },
    { key: 'showNarration', label: '播放旁白' },
    { key: 'showAnimation', label: '播放动画' }
];
const visible = ref(false);
const file = shallowRef(null);
const summary = shallowRef(null);
const draft = ref({});
const scopeKind = ref('all');
const scopeStart = ref(1);
const scopeEnd = ref(1);
const scopeId = ref('');
const showName = ref('');
const showOrder = ref('');
const loading = ref(false);
const downloading = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const changes = computed(() => Object.fromEntries(options
    .filter(({ key }) => summary.value && draft.value[key] !== summary.value.settings[key])
    .map(({ key }) => [key, draft.value[key]])));
/** 放映范围单独比较，只修改范围也能生成副本。@author WangYunL */
const validScope = computed(() => {
    if (scopeKind.value === 'new') return Boolean(newShow.value);
    if (!summary.value || scopeKind.value !== 'range') return true;
    return Number.isInteger(scopeStart.value) && Number.isInteger(scopeEnd.value) && scopeStart.value >= 1
        && scopeEnd.value >= scopeStart.value && scopeEnd.value <= summary.value.slideCount;
});
/** 允许重复，但保持原输入的物理页码顺序。@author WangYunL */
const newShow = computed(() => {
    if (!summary.value || scopeKind.value !== 'new' || !showName.value) return null;
    const parts = showOrder.value.split(/[,，]/u).map(item => item.trim());
    if (parts.length > 160 || parts.some(item => !/^[1-9]\d*$/u.test(item) || Number(item) > summary.value.slideCount)) return null;
    return { name: showName.value, pages: parts.map(Number) };
});
const scopeChange = computed(() => {
    const original = summary.value?.scope;
    const kind = scopeKind.value;
    if (!original || kind === 'unknown' || kind === 'new') return null;
    if (kind === 'range') {
        return original.kind === kind && original.start === scopeStart.value && original.end === scopeEnd.value
            ? null : { kind, start: scopeStart.value, end: scopeEnd.value };
    }
    if (kind === 'custom') {
        return original.kind === kind && original.id === scopeId.value ? null : { kind, id: scopeId.value };
    }
    return original.kind === kind ? null : { kind };
});
const canDownload = computed(() => summary.value && !summary.value.signed
    && !loading.value && !downloading.value && !stale.value && validScope.value
    && (Object.keys(changes.value).length > 0 || Boolean(scopeChange.value || newShow.value)));

function endpoint() {
    return 'onlyoffice/conversion/' + encode(file.value.id) + '/presentation-playback-copy';
}

function clearMessages() {
    error.value = '';
    notice.value = '';
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    clearMessages();
    summary.value = null;
    stale.value = false;
    loading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const result = await request(endpoint(), { signal: current.signal });
        current.signal.throwIfAborted();
        draft.value = { ...result.settings };
        scopeKind.value = result.scope.kind;
        scopeStart.value = result.scope.start || 1;
        scopeEnd.value = result.scope.end || result.slideCount;
        scopeId.value = result.scope.id || result.customShows[0]?.id || '';
        showName.value = '';
        showOrder.value = '';
        summary.value = result;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取放映设置。');
    } finally {
        if (operation === current) loading.value = false;
    }
}

async function download() {
    if (!canDownload.value) return;
    clearMessages();
    downloading.value = true;
    const current = new AbortController();
    operation = current;
    try {
        const body = { revision: summary.value.revision, changes: changes.value };
        if (scopeChange.value) body.scope = scopeChange.value;
        if (newShow.value) body.newShow = newShow.value;
        await downloadAttachment(endpoint(), 'PPTX-放映设置副本.pptx', current.signal,
            { method: 'POST', json: body });
        if (!current.signal.aborted) notice.value = '放映设置副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409 || failure?.status === 423;
            error.value = message(failure, '暂时无法下载放映设置副本。');
        }
    } finally {
        if (operation === current) downloading.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.playback-source { overflow-wrap: anywhere; }
.playback-options { display: grid; gap: 8px; margin: 0; padding: 8px 12px 12px; border: 1px solid var(--office-line); }
.playback-options label { display: flex; align-items: center; gap: 8px; }
.playback-scope { margin-top: 12px; }
.playback-range { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; }
.playback-scope :is(select, input) { min-width: 0; max-width: 100%; padding: 4px 6px; border-radius: 6px;
    color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); }
.playback-range input { width: 68px; }
</style>
