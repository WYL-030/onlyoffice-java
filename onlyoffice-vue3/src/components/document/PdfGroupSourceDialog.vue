<template>
    <ElDialog v-model="visible" title="更换 PDF 页面组来源" width="min(560px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="close">
        <form v-if="target" class="document-dialog__stack" @submit.prevent="confirm">
            <p class="pdf-group-source__name">第 {{ target.position }} 组 · {{ target.name }} · {{ target.pageCount }} 页</p>
            <ElSelect v-model="selectedId" aria-label="新来源 PDF" filterable clearable :loading="loading"
                placeholder="搜索文件库中的 PDF" popper-class="pdf-page-source-options" @change="checkSource">
                <ElOption v-for="file in candidates" :key="file.id" :label="file.name" :value="file.id"
                    :disabled="pending.includes(file.id)">
                    <span class="pdf-group-source__name">{{ file.name }}</span>
                    <small class="pdf-group-source__meta">{{ formatSize(file.size) }} · {{ formatDate(file.updatedAt) }}</small>
                </ElOption>
            </ElSelect>
            <p v-if="checking" role="status">正在核对新来源…</p>
            <p v-if="!loading && !candidates.length && !error" class="form-help">文件库暂无其他可选 PDF。</p>
            <p v-if="checked" class="pdf-group-source__name" role="status">
                {{ checked.file.name }} · {{ checked.meta.pageCount }} 页
            </p>
            <p v-if="checked && rangeError" class="form-help">
                将保留原页码范围 {{ target.range }}。{{ rangeError }} 更换后可调整。
            </p>
            <p v-else-if="checked" class="form-help">将保留原页码范围 {{ target.range }} 和旋转设置。</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="close">取消</ElButton>
                <ElButton type="primary" native-type="submit" :disabled="!canConfirm">更换此组</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElOption, ElSelect } from 'element-plus';
import { message, request } from '@/api/http.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { readPdfPageRanges } from '@/utils/pdfPageRanges.js';

/** 候选文件的版本与页数在确认前读取，关闭窗口不修改原页面组。@author WangYunL */
const props = defineProps({
    pending: { type: Array, default: () => [] },
    readSource: { type: Function, required: true },
    apply: { type: Function, required: true }
});
const visible = ref(false);
const target = shallowRef(null);
const candidates = shallowRef([]);
const checked = shallowRef(null);
const selectedId = ref('');
const loading = ref(false);
const checking = ref(false);
const error = ref('');
let listRequest;
let checkRequest;
const canConfirm = computed(() => !checking.value && checked.value?.file.id === selectedId.value
    && !props.pending.includes(selectedId.value));
const rangeError = computed(() => checked.value && target.value
    ? readPdfPageRanges(target.value.range, checked.value.meta.pageCount, true).error : '');

async function show(row, position) {
    close();
    target.value = { key: row.key, id: row.file.id, name: row.file.name, revision: row.revision,
        pageCount: row.pageCount, range: row.range, position };
    candidates.value = [];
    checked.value = null;
    selectedId.value = '';
    error.value = '';
    visible.value = true;
    const current = new AbortController();
    listRequest = current;
    loading.value = true;
    try {
        const files = await request('pdf-pages/sources', { signal: current.signal });
        if (!current.signal.aborted) candidates.value = files.filter(file => file.id !== row.file.id);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法读取可用来源，请关闭后重试。');
    } finally {
        if (listRequest === current) {
            listRequest = null;
            loading.value = false;
        }
    }
}

/** 选择 A 后又选 B，旧请求不得覆盖新的候选。@author WangYunL */
async function checkSource(id) {
    checkRequest?.abort();
    checkRequest = null;
    checked.value = null;
    error.value = '';
    checking.value = false;
    const file = candidates.value.find(candidate => candidate.id === id);
    if (!file) return;
    const current = new AbortController();
    checkRequest = current;
    checking.value = true;
    try {
        const meta = await props.readSource(file, current.signal);
        if (!current.signal.aborted) checked.value = { file, meta };
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法核对新来源，请重新选择。');
    } finally {
        if (checkRequest === current) {
            checkRequest = null;
            checking.value = false;
        }
    }
}

function confirm() {
    if (!canConfirm.value) return;
    if (props.apply(target.value, checked.value)) close();
    else error.value = '页面组或候选文件的状态已变化，请关闭后重试。';
}

function close() {
    listRequest?.abort();
    checkRequest?.abort();
    listRequest = null;
    checkRequest = null;
    loading.value = false;
    checking.value = false;
    visible.value = false;
}

onDeactivated(close);
onBeforeUnmount(close);
defineExpose({ show });
</script>

<style scoped>
/* 候选及当前文件的完整名称可以换行。@author WangYunL */
.pdf-group-source__name { display: block; white-space: normal; overflow-wrap: anywhere; }
.pdf-group-source__meta { display: block; color: var(--office-muted); }
</style>
