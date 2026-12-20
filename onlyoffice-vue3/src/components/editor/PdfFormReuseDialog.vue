<template>
    <ElDialog v-model="visible" title="从我的提交带入" class="document-dialog" width="min(740px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="reset">
        <section class="reuse-form">
            <label>同一表单的历史提交
                <select v-model="recordId" aria-label="历史提交记录" @change="load">
                    <option value="">请选择提交记录</option>
                    <option v-for="entry in records" :key="entry.id" :value="entry.id">
                        {{ formatDate(entry.submittedAt) }} · {{ entry.id.slice(-8) }}
                    </option>
                </select>
            </label>
            <p v-if="loading" role="status">正在读取所选提交的字段…</p>
            <p v-else-if="error" class="document-dialog__error" role="alert">
                {{ error }} <ElButton link @click="load">重试</ElButton>
            </p>
            <template v-else-if="historicalFields">
                <div class="reuse-form__tools">
                    <span role="status">选中 {{ chosen.length }} / {{ available.length }} 个可带入字段</span>
                    <ElButton link @click="chooseEmpty">只选未填写项</ElButton>
                    <ElButton link :disabled="!selected.size" @click="selected.clear()">清空勾选</ElButton>
                </div>
                <p class="form-help">已填写或手动改过的字段需要单独勾选。带入后仍可编辑，核对完成再提交。</p>
                <ul class="reuse-form__rows" aria-label="核对历史字段">
                    <li v-for="row in rows" :key="row.key">
                        <label>
                            <input v-model="selected" type="checkbox" :value="row.key" :disabled="Boolean(row.reason)"
                                :aria-label="'带入 ' + row.label">
                            <strong>{{ row.label }}</strong>
                            <small v-if="row.label !== row.key">{{ row.key }}</small>
                        </label>
                        <div class="reuse-form__values">
                            <div><small>当前值</small><p>{{ row.currentText }}</p></div>
                            <div><small>历史值</small><p>{{ row.previousText }}</p></div>
                        </div>
                        <p v-if="row.reason" class="form-help">{{ row.reason }}</p>
                    </li>
                </ul>
            </template>
        </section>
        <template #footer>
            <ElButton @click="visible = false">取消</ElButton>
            <ElButton type="primary" :disabled="loading || disabled || !chosen.length" @click="apply">
                带入所选字段（{{ chosen.length }}）
            </ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { pdfFormReuseRows } from '@/utils/pdfFormReuse.js';

/** 只读取本人指定的同源历史提交，确认时仅返回当前仍能使用的字段。@author WangYunL 2026-12-19 */
const props = defineProps({
    sourceId: { type: String, required: true },
    records: { type: Array, required: true },
    fields: { type: Array, required: true },
    values: { type: Object, required: true },
    disabled: Boolean
});
const emit = defineEmits(['apply']);
const visible = ref(false);
const recordId = ref('');
const selected = ref(new Set());
const historicalFields = shallowRef(null);
const loading = ref(false);
const error = ref('');
const rows = computed(() => historicalFields.value ? pdfFormReuseRows(props.fields, props.values, historicalFields.value) : []);
const available = computed(() => rows.value.filter(row => !row.reason));
const chosen = computed(() => available.value.filter(row => selected.value.has(row.key)));
let operation;

/**
 * 取消旧请求并释放弹窗内的历史字段。
 * @returns {void} 清空预览、勾选和读取状态。
 * @author WangYunL 2026-12-19
 */
function reset() {
    operation?.abort();
    operation = undefined;
    selected.value = new Set();
    historicalFields.value = null;
    error.value = '';
    loading.value = false;
}

/**
 * 进入历史记录选择，等待用户指定本次参考的提交。
 * @returns {void} 展示空白选择器。
 * @author WangYunL 2026-12-19
 */
function show() {
    reset();
    recordId.value = '';
    visible.value = true;
}

/**
 * 只预选历史值可用且当前尚未填写的字段。
 * @returns {void} 以当前核对结果替换勾选集合。
 * @author WangYunL 2026-12-19
 */
function chooseEmpty() {
    selected.value = new Set(available.value.filter(row => row.defaultSelected).map(row => row.key));
}

/**
 * 读取用户选中的本人提交，并核对来源文件和记录标识。
 * @returns {Promise<void>} 展示核对清单或当前请求的失败原因。
 * @author WangYunL 2026-12-19
 */
async function load() {
    reset();
    const id = recordId.value;
    if (!id || !props.records.some(entry => entry.id === id && entry.sourceId === props.sourceId)) return;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const data = await request('pdf-forms/' + encode(id), { signal: current.signal });
        if (current.signal.aborted) return;
        if (data?.id !== id || data.sourceId !== props.sourceId || !Array.isArray(data.fields)) {
            throw new Error('无法核对此条记录的来源或字段，请重新选择。');
        }
        historicalFields.value = data.fields;
        chooseEmpty();
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取历史字段。');
    } finally {
        if (current === operation) loading.value = false;
    }
}

/**
 * 仅将确认过的值交给当前填写会话。
 * @returns {void} 完成选定字段的带入并关闭窗口。
 * @author WangYunL 2026-12-19
 */
function apply() {
    if (loading.value || props.disabled || !chosen.value.length) return;
    emit('apply', chosen.value.map(({ key, value }) => ({ key, value })));
    visible.value = false;
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.reuse-form { min-width: 0; display: grid; gap: 10px; overflow-wrap: anywhere; }
.reuse-form p { margin: 0; }
.reuse-form > label { display: grid; gap: 5px; min-width: 0; }
.reuse-form select { width: 100%; min-width: 0; padding: 6px 8px; border-radius: 6px; color: var(--office-ink);
    background: var(--office-surface); border: 1px solid var(--office-line); }
.reuse-form__tools, .reuse-form__rows label { display: flex; flex-wrap: wrap; align-items: center; gap: 5px 9px; }
.reuse-form__rows { margin: 0; padding: 0; list-style: none; max-height: 44dvh; overflow: auto; }
.reuse-form__rows li { display: grid; gap: 6px; padding-block: 10px; border-top: 1px solid var(--office-line); }
.reuse-form__rows small { color: var(--office-muted); }
.reuse-form__values { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.reuse-form__values > div { padding: 6px 9px; min-width: 0; border-radius: 5px; background: var(--office-table-head); }
.reuse-form__values p { white-space: pre-wrap; }
</style>
