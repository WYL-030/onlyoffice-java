<template>
    <ElDialog v-model="visible" :title="title" class="document-dialog" width="min(1120px, calc(100% - 24px))"
        top="5vh" append-to-body destroy-on-close @closed="releaseIfClosed">
        <nav class="report-preview-navigation" aria-label="报告差异导航">
            <ElButton size="small" :disabled="!loaded || position < 1" @click="step(-1)">上一处</ElButton>
            <ElButton size="small" :disabled="!loaded || position >= entries.length - 1" @click="step(1)">下一处</ElButton>
            <ElButton size="small" :disabled="!loaded" @click="showIndex">报告索引</ElButton>
            <span role="status">{{ progress }}</span>
        </nav>
        <iframe v-if="source" :key="source" ref="frame" :src="source" sandbox="allow-same-origin allow-modals"
            title="差异核对报告" class="report-preview-frame" @load="connectFrame"></iframe>
        <p class="report-preview-hint" role="status">{{ locateHint }}</p>
        <p v-if="printError" class="document-dialog__error" role="alert">{{ printError }}</p>
        <template #footer>
            <div class="report-preview-actions">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton :disabled="!report" @click="download">下载 HTML</ElButton>
                <ElButton :disabled="!loaded" @click="printReport">打印报告</ElButton>
                <ElButton type="primary" :disabled="!selectedChange || !locateReady" @click="locate">{{ locateLabel }}</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

const props = defineProps({
    locateReady: Boolean,
    title: { type: String, default: '差异核对报告预览' },
    targetLabel: { type: String, default: 'Word' },
    locateLabel: { type: String, default: '在 Word 中定位' }
});
const emit = defineEmits(['locate']);

/** 原样预览已准备好的离线报告，禁止 iframe 脚本，仅允许浏览器打印。@author WangYunL */
const visible = ref(false);
const report = shallowRef(null);
const source = ref('');
const frame = ref(null);
const loaded = ref(false);
const printError = ref('');
const selected = ref(null);
const entries = shallowRef([]);
const destinations = shallowRef(new Map());
const position = computed(() => entries.value.indexOf(selected.value));
const progress = computed(() => {
    if (!loaded.value) return '';
    const count = entries.value.length;
    return position.value < 0 ? `报告共 ${count} 处` : `报告第 ${position.value + 1} / ${count} 处`;
});
const selectedChange = computed(() => destinations.value.get(selected.value));
const locateHint = computed(() => {
    if (selected.value === null) return '点击报告内的差异序号，可回到' + props.targetLabel + '定位。';
    if (!selectedChange.value) return `差异 #${selected.value} 没有可用的定位。`;
    if (!props.locateReady) return `已选差异 #${selected.value}，等待定位就绪。`;
    return `已选差异 #${selected.value}`;
});
let reportWindow;

function ordinal(fragment) {
    const match = /^#change-([1-9]\d*)$/.exec(fragment);
    return match ? Number(match[1]) : null;
}

/** 读取离线报告的片段编号，由父页面核对本次报告的定位范围。@author WangYunL */
function readSelection() {
    try {
        selected.value = ordinal(reportWindow.location.hash);
    } catch {
        selected.value = null;
    }
}

function disconnectFrame() {
    reportWindow?.removeEventListener('hashchange', readSelection);
    reportWindow = undefined;
}

function connectFrame() {
    disconnectFrame();
    reportWindow = frame.value?.contentWindow;
    if (!reportWindow) return;
    // 以报告实际显示顺序翻阅，保留筛选后可能不连续的原序号。@author WangYunL
    entries.value = Array.from(reportWindow.document.querySelectorAll('[id^="change-"]'),
        item => ordinal(`#${item.id}`)).filter(number => number !== null);
    reportWindow.addEventListener('hashchange', readSelection);
    loaded.value = true;
    readSelection();
}

/** 连续翻阅替换当前报告片段，避免每次翻阅都增加工作台历史。@author WangYunL */
function step(offset) {
    const number = entries.value[position.value + offset];
    if (!loaded.value || number === undefined) return;
    reportWindow.location.replace(`${source.value}#change-${number}`);
    readSelection();
}

function showIndex() {
    if (!loaded.value) return;
    if (reportWindow.location.hash) reportWindow.location.replace(`${source.value}#`);
    reportWindow.scrollTo(0, 0);
    readSelection();
}

function locate() {
    const change = selectedChange.value;
    if (!props.locateReady || !change) return;
    visible.value = false;
    emit('locate', change);
}

function release() {
    disconnectFrame();
    if (source.value) URL.revokeObjectURL(source.value);
    source.value = '';
    report.value = null;
    loaded.value = false;
    printError.value = '';
    selected.value = null;
    entries.value = [];
    destinations.value = new Map();
}

function releaseIfClosed() {
    if (!visible.value) release();
}

function show(artifact, targets) {
    release();
    report.value = artifact;
    destinations.value = targets;
    source.value = URL.createObjectURL(new Blob([artifact.html], { type: 'text/html;charset=utf-8' }));
    visible.value = true;
}

function printReport() {
    const target = frame.value?.contentWindow;
    if (!loaded.value || !target) return;
    printError.value = '';
    try {
        target.focus();
        target.print();
    } catch {
        printError.value = '当前浏览器无法打开打印，可先下载 HTML 报告。';
    }
}

function download() {
    const artifact = report.value;
    if (artifact) downloadComparisonBlob(new Blob([artifact.html], { type: 'text/html;charset=utf-8' }), artifact.name);
}

onBeforeUnmount(release);
defineExpose({ show });
</script>

<style scoped>
/* 窄屏按钮折行时，为提示和操作区保留视口空间。@author WangYunL */
.report-preview-frame { display: block; width: 100%; height: max(180px, min(66dvh, 740px, calc(95dvh - 260px))); border: 1px solid var(--office-line); border-radius: 6px; }
.report-preview-navigation { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.report-preview-navigation :deep(.el-button + .el-button) { margin-left: 0; }
.report-preview-navigation span[role="status"] { margin-inline-start: 4px; color: var(--el-text-color-secondary); }
.report-preview-hint { margin: 8px 0 0; color: var(--el-text-color-secondary); }
.report-preview-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.report-preview-actions :deep(.el-button + .el-button) { margin-left: 0; }
</style>
