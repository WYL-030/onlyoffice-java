<template>
    <details class="rehearsal" @toggle="onToggle">
        <summary>演讲排练计时</summary>
        <p class="form-help">按当前清单顺序练习。可取消「只看有问题的页」扩大练习范围。</p>
        <div class="rehearsal__controls">
            <ElButton :disabled="position <= 0" @click="move(-1)">上一张</ElButton>
            <ElButton :disabled="position < 0 || position >= pages.length - 1" @click="move(1)">下一张</ElButton>
            <ElButton type="primary" :disabled="!currentPage" @click="running ? pause() : start()">
                {{ running ? '暂停计时' : records.size ? '继续计时' : '开始计时' }}
            </ElButton>
            <ElButton :disabled="running || !records.size" @click="download">下载排练 CSV</ElButton>
            <ElButton :disabled="running || !records.size" @click="reset">清零</ElButton>
        </div>
        <div class="rehearsal__time" aria-label="排练用时">
            <span v-if="currentPage">源页 {{ currentPage.number }} · 本页 {{ clock(pageTime) }}</span>
            <span>累计 {{ clock(totalTime) }}</span>
            <span role="status">{{ running ? '计时中' : records.size ? '已暂停' : '未开始' }}</span>
        </div>
    </details>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowReactive, watch } from 'vue';
import { ElButton } from 'element-plus';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 计时使用单调时钟，同一源页多次停留的时长会累加。@author WangYunL */
const props = defineProps({
    pages: { type: Array, required: true },
    currentPage: { type: Object, default: null },
    filename: { type: String, required: true }
});
const emit = defineEmits(['page']);
const records = shallowReactive(new Map());
const running = ref(false);
const liveTime = ref(0);
let active;
let startedAt;
let refresh;
const position = computed(() => props.pages.findIndex(page => page.number === props.currentPage?.number));
const pageTime = computed(() => (records.get(props.currentPage?.number)?.milliseconds ?? 0) + liveTime.value);
const totalTime = computed(() => [...records.values()].reduce((sum, row) => sum + row.milliseconds, liveTime.value));

function clock(milliseconds) {
    const seconds = Math.floor(milliseconds / 1000);
    return [Math.floor(seconds / 3600), Math.floor(seconds % 3600 / 60), seconds % 60]
        .map(part => String(part).padStart(2, '0')).join(':');
}

function move(offset) {
    const page = props.pages[position.value + offset];
    if (position.value >= 0 && page) emit('page', page.number);
}

function start() {
    if (running.value || !props.currentPage || document.hidden) return;
    active = props.currentPage;
    startedAt = performance.now();
    running.value = true;
    refresh = window.setInterval(() => {
        liveTime.value = performance.now() - startedAt;
    }, 250);
}

function settle(now) {
    const previous = records.get(active.number)?.milliseconds ?? 0;
    const milliseconds = previous + now - startedAt;
    records.set(active.number, { title: active.title ?? '', milliseconds });
    liveTime.value = 0;
}

function pause() {
    if (!running.value) return;
    settle(performance.now());
    window.clearInterval(refresh);
    running.value = false;
}

function reset() {
    if (!running.value) records.clear();
}

function onToggle(event) {
    if (!event.currentTarget.open) pause();
}

function onVisibility() {
    if (document.hidden) pause();
}

/** 预览切到链接目标或清单变空时暂停，防止时长记在错误的源页上。@author WangYunL */
watch(() => props.currentPage?.number, () => {
    if (!running.value) return;
    if (!props.currentPage) {
        pause();
        return;
    }
    const now = performance.now();
    settle(now);
    active = props.currentPage;
    startedAt = now;
});

function download() {
    if (running.value || !records.size) return;
    const rows = [...records].sort(([first], [second]) => first - second)
        .map(([number, row]) => [number, row.title, Math.round(row.milliseconds)]);
    const csv = encodeComparisonCsv([['源页', '标题', '排练时长（毫秒）'], ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(props.filename, '-演讲排练.csv'));
}

onMounted(() => document.addEventListener('visibilitychange', onVisibility));
onBeforeUnmount(() => {
    window.clearInterval(refresh);
    document.removeEventListener('visibilitychange', onVisibility);
});
</script>

<style scoped>
.rehearsal { padding: 8px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.rehearsal summary { cursor: pointer; width: fit-content; }
.rehearsal__controls, .rehearsal__time { display: flex; flex-wrap: wrap; gap: 8px 12px; margin-top: 8px; }
.rehearsal__controls :deep(.el-button + .el-button) { margin-left: 0; }
.rehearsal__time { font-variant-numeric: tabular-nums; }
</style>
