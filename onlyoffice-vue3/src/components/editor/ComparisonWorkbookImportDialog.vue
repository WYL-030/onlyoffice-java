<template>
    <ElDialog v-model="visible" title="导入离线核对表" class="document-dialog" width="min(900px, calc(100% - 24px))"
        :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving" append-to-body>
        <div class="workbook-import">
            <p>先预览 Excel 中填写的结论和意见，确认后更新当前账号的核对状态并追加个人备注。</p>
            <label class="workbook-import__file">选择 XLSX 核对表
                <input type="file" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    :disabled="saving" @change="chooseFile" />
            </label>
            <p v-if="filename" class="workbook-import__filename">{{ filename }}</p>
            <p v-if="loading" role="status">正在校验行号和来源版本…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
            <template v-if="rows.length && !notice">
                <div class="workbook-import__bar">
                    <label><input type="checkbox" :checked="readyRows.length > 0 && selected.size === readyRows.length"
                        :indeterminate.prop="selected.size > 0 && selected.size < readyRows.length" :disabled="saving || !readyRows.length"
                        @change="selectAll($event.target.checked)" />选中全部可导入项</label>
                    <span aria-live="polite">已选 {{ selected.size }} / {{ readyRows.length }} 项，已一致 {{ sameCount }} 项，需检查 {{ invalidCount }} 项</span>
                </div>
                <ol class="workbook-import__rows" aria-label="导入预览明细">
                    <li v-for="item in visibleRows" :key="item.line">
                        <div class="workbook-import__bar">
                            <label>
                                <input type="checkbox" :checked="selected.has(item.id)" :disabled="saving || item.status !== 'ready'"
                                    :aria-label="`选中差异 #${item.ordinal || '未知'}`" @change="toggle(item.id, $event.target.checked)" />
                                <strong>{{ item.ordinal ? `差异 #${item.ordinal}` : `工作表第 ${item.line} 行` }}</strong>
                            </label>
                            <span>{{ item.status === 'ready' ? action(item) : item.status === 'same' ? '已一致' : '需检查' }}</span>
                        </div>
                        <p v-if="item.label" class="workbook-import__location">{{ item.label }}</p>
                        <p v-if="item.error" class="document-dialog__error">{{ item.error }}</p>
                        <p v-else-if="item.decision || item.opinion" class="workbook-import__opinion">{{ [item.decision, item.opinion].filter(Boolean).join('\n') }}</p>
                    </li>
                </ol>
                <nav v-if="pageCount > 1" class="workbook-import__bar" aria-label="导入预览分页">
                    <ElButton :disabled="page <= 1" @click="page--">上一页</ElButton>
                    <span>{{ page }} / {{ pageCount }}</span>
                    <ElButton :disabled="page >= pageCount" @click="page++">下一页</ElButton>
                </nav>
            </template>
            <div class="document-dialog__footer">
                <ElButton :disabled="saving" @click="visible = false">关闭</ElButton>
                <ElButton v-if="file && error" :disabled="loading || saving" @click="preview">重新预览</ElButton>
                <ElButton v-if="!notice" type="primary" :loading="saving" :disabled="loading || Boolean(error) || !selected.size"
                    @click="apply">确认导入（{{ selected.size }}）</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 上传只做预览，所选行在单独确认后才写入个人核对记录。@author WangYunL */
const props = defineProps({ snapshotRequest: Object });
const emit = defineEmits(['applied']);
const visible = ref(false);
const file = shallowRef(null);
const rows = shallowRef([]);
const selected = ref(new Set());
const page = ref(1);
const size = 20;
const loading = ref(false);
const saving = ref(false);
const error = ref('');
const notice = ref('');
let operation;

const filename = computed(() => file.value?.name || '');
const readyRows = computed(() => rows.value.filter(item => item.status === 'ready'));
const sameCount = computed(() => rows.value.filter(item => item.status === 'same').length);
const invalidCount = computed(() => rows.value.length - readyRows.value.length - sameCount.value);
const pageCount = computed(() => Math.ceil(rows.value.length / size));
const visibleRows = computed(() => rows.value.slice((page.value - 1) * size, page.value * size));

function reset() {
    operation?.abort();
    operation = null;
    file.value = null;
    rows.value = [];
    error.value = '';
    notice.value = '';
    selected.value = new Set();
    loading.value = false;
    saving.value = false;
}

function show() {
    reset();
    visible.value = true;
}

function chooseFile(event) {
    const input = event.target;
    const workbook = input.files?.[0];
    input.value = '';
    if (!workbook) return;
    file.value = workbook;
    void preview();
}

async function preview() {
    if (!file.value || !props.snapshotRequest) return;
    operation?.abort();
    const current = new AbortController();
    operation = current;
    rows.value = [];
    selected.value = new Set();
    page.value = 1;
    loading.value = true;
    error.value = '';
    notice.value = '';
    try {
        const form = new FormData();
        form.append('file', file.value);
        form.append('comparison', new Blob([JSON.stringify(props.snapshotRequest)], { type: 'application/json' }));
        const data = await request('onlyoffice/compare/import-xlsx/preview', { method: 'POST', body: form, signal: current.signal });
        if (current.signal.aborted) return;
        rows.value = data;
        selected.value = new Set(readyRows.value.map(item => item.id));
        if (!rows.value.length) notice.value = '核对表中没有填写离线结论或意见。';
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法预览核对表，请重试。');
    } finally {
        if (operation === current) {
            operation = null;
            loading.value = false;
        }
    }
}

function selectAll(checked) {
    selected.value = new Set(checked ? readyRows.value.map(item => item.id) : []);
}

function toggle(id, checked) {
    if (checked) selected.value.add(id);
    else selected.value.delete(id);
}

function action(item) {
    const state = item.reviewed === item.nextReviewed ? '保持现有核对状态' : (item.nextReviewed ? '标为已核对' : '转为未核对');
    return item.addNote ? `${state} · 追加备注` : state;
}

async function apply() {
    if (!selected.value.size || saving.value) return;
    const current = new AbortController();
    operation = current;
    const items = readyRows.value.filter(item => selected.value.has(item.id)).map(({ id, ordinal, guard, fingerprint, decision, opinion }) =>
        ({ id, ordinal, guard, fingerprint, decision, opinion }));
    saving.value = true;
    error.value = '';
    try {
        const result = await request('onlyoffice/compare/import-xlsx/apply', {
            method: 'POST', json: { ...props.snapshotRequest, items }, signal: current.signal
        });
        if (current.signal.aborted) return;
        notice.value = `已导入 ${result.applied} 项，${result.unchanged} 项此前已一致。`;
        file.value = null;
        emit('applied');
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法导入核对结果，请重新预览。');
    } finally {
        if (operation === current) {
            operation = null;
            saving.value = false;
        }
    }
}

watch(visible, opened => { if (!opened) reset(); });
onBeforeUnmount(() => operation?.abort());
defineExpose({ show });
</script>

<style scoped>
/* 使用逐行卡片展示预览，长意见换行且窄屏可阅读。@author WangYunL */
.workbook-import { display: grid; gap: 9px; }
.workbook-import p { margin: 0; }
.workbook-import__file { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.workbook-import__file input { max-width: 100%; }
.workbook-import__filename, .workbook-import__location { color: var(--office-muted); overflow-wrap: anywhere; }
.workbook-import__bar { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.workbook-import__bar label { display: inline-flex; align-items: center; gap: 5px; }
.workbook-import__rows { list-style: none; border-block: 1px solid var(--office-line); max-height: 47dvh; overflow: auto; padding: 0; margin: 0; }
.workbook-import__rows li { display: grid; gap: 5px; padding: 8px 6px; border-bottom: 1px solid var(--office-line); }
.workbook-import__opinion { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
