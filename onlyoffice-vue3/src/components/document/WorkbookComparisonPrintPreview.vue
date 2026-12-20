<template>
    <ElButton native-type="button" :disabled="!plan" @click="show">核对打印页</ElButton>
    <ElDialog v-model="visible" title="核对 Excel 打印页" width="min(1000px, calc(100% - 24px))" top="4vh" append-to-body>
        <p v-if="currentPlan" class="workbook-compare-print__summary">
            {{ currentPlan.file.name }} · {{ currentPlan.settings.sheets.join('、') }}
        </p>
        <p v-if="loading" role="status">正在生成当前设置的打印 PDF…</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <PortablePdfPreview v-if="visible && url" :key="url" :url="url" />
        <template #footer>
            <ElButton v-if="error" native-type="button" @click="load(currentPlan)">重试</ElButton>
            <ElButton native-type="button" @click="visible = false">返回选稿</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { ElButton, ElDialog } from 'element-plus';
import { defineAsyncComponent, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message } from '@/api/http.js';
import { fetchWorkbookComparisonPrintPdf } from '@/utils/workbookComparisonPrintPdf.js';

/** 临时打印预览绑定当前选稿，关闭时销毁浏览器对象地址。@author WangYunL */
const props = defineProps({ plan: Object, cachedPdf: Blob });
const emit = defineEmits(['prepared']);
const PortablePdfPreview = defineAsyncComponent(() => import('./PortablePdfPreview.vue'));
const visible = ref(false);
const currentPlan = shallowRef(null);
const url = ref('');
const loading = ref(false);
const error = ref('');
let operation;

function clear() {
    operation?.abort();
    operation = undefined;
    if (url.value) URL.revokeObjectURL(url.value);
    url.value = '';
    loading.value = false;
}

function show() {
    const plan = props.plan;
    if (!plan) return;
    currentPlan.value = plan;
    visible.value = true;
    void load(plan);
}

async function load(plan) {
    if (!visible.value || !plan) return;
    clear();
    error.value = '';
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const pdf = props.cachedPdf || await fetchWorkbookComparisonPrintPdf(plan.file, plan.settings, current.signal);
        if (current.signal.aborted) return;
        url.value = URL.createObjectURL(pdf);
        emit('prepared', plan, pdf);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法生成打印预览，请重试。');
    } finally {
        if (operation === current) {
            operation = undefined;
            loading.value = false;
        }
    }
}

watch(visible, open => { if (!open) clear(); }, { flush: 'sync' });
watch(() => props.plan, plan => { if (visible.value && plan !== currentPlan.value) visible.value = false; });
onBeforeUnmount(clear);
</script>

<style scoped>
.workbook-compare-print__summary { margin: 0 0 10px; overflow-wrap: anywhere; }
</style>
