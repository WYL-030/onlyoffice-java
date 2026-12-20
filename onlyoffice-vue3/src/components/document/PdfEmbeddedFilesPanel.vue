<template>
    <aside class="pdf-embedded-files" aria-label="PDF 附件清单">
        <div class="pdf-embedded-files__bar">
            <strong>PDF 附件</strong>
            <button v-if="canAdd" type="button" @click="emit('add')">添加附件并下载副本</button>
            <button v-if="progress !== null" type="button" @click="stop">停止读取</button>
            <button v-else-if="!report" type="button" @click="read">重新读取</button>
        </div>
        <p v-if="progress !== null" role="status">已检查 {{ progress }} / {{ documentPdf.numPages }} 页</p>
        <p v-else-if="notice" role="status">{{ notice }}</p>
        <template v-if="report">
            <p v-if="report.catalogFailed || report.skipped" role="status">
                {{ report.catalogFailed ? '文档附件目录读取失败。' : '' }}{{ report.skipped ? '有 ' + report.skipped + ' 页读取失败。' : '' }}
            </p>
            <p v-if="report.truncated" role="status">清单显示前 500 个附件位置。</p>
            <input v-if="report.items.length" v-model="query" type="search" maxlength="120" aria-label="搜索 PDF 附件" :disabled="packing"
                placeholder="搜索附件名或说明">
            <p v-if="!filtered.length" role="status">没有匹配的附件。</p>
            <template v-else>
                <p role="status">匹配 {{ filtered.length }} / {{ report.items.length }} 项</p>
                <div v-if="downloadable.length" class="pdf-embedded-files__bar">
                    <button type="button" :disabled="packing || downloading !== null" @click="downloadArchive">
                        {{ packing ? '正在打包…' : '打包匹配附件' }}
                    </button>
                    <button v-if="packing" type="button" @click="extraction?.abort()">取消打包</button>
                </div>
                <p v-if="archiveError" role="alert">{{ archiveError }}</p>
                <ul class="pdf-embedded-files__items">
                    <li v-for="item in visible" :key="item.index">
                        <strong>{{ item.name }}</strong>
                        <span>{{ item.page ? '第 ' + item.page + ' 页' : '文档附件目录' }}</span>
                        <small v-if="item.description">{{ item.description }}</small>
                        <div class="pdf-embedded-files__bar">
                            <button v-if="item.page" type="button" @click="emit('locate', item)">定位附件</button>
                            <button v-if="item.id" type="button" :disabled="packing || downloading !== null"
                                :aria-label="'下载附件 ' + item.name" @click="download(item)">
                                {{ downloading === item.index ? '正在读取…' : '下载附件' }}
                            </button>
                            <small v-else>附件内容不可下载</small>
                        </div>
                        <p v-if="failure?.index === item.index" role="alert">{{ failure.text }}</p>
                    </li>
                </ul>
                <div v-if="groupCount > 1" class="pdf-embedded-files__bar" role="group" aria-label="附件清单分页">
                    <button type="button" :disabled="group <= 1" @click="group--">上一组</button>
                    <span>{{ group }} / {{ groupCount }}</span>
                    <button type="button" :disabled="group >= groupCount" @click="group++">下一组</button>
                </div>
            </template>
        </template>
    </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { savePdfEmbeddedFile, savePdfEmbeddedFileArchive, scanPdfEmbeddedFiles } from '@/utils/pdfEmbeddedFiles.js';

/** 关闭清单或替换文件时取消更新，下载不能落在已经离开的预览。@author WangYunL */
const props = defineProps({ documentPdf: { type: Object, required: true }, canAdd: Boolean });
const emit = defineEmits(['locate', 'add']);
const report = shallowRef(null);
const progress = ref(null);
const notice = ref('');
const query = ref('');
const group = ref(1);
const downloading = ref(null);
const packing = ref(false);
const archiveError = ref('');
const failure = shallowRef(null);
const groupSize = 20;
let scan;
let extraction;

const filtered = computed(() => {
    const keyword = query.value.trim().toLocaleLowerCase();
    return (report.value?.items || []).filter(item => (item.name + '\n' + item.description).toLocaleLowerCase().includes(keyword));
});
const groupCount = computed(() => Math.ceil(filtered.value.length / groupSize));
const visible = computed(() => filtered.value.slice((group.value - 1) * groupSize, group.value * groupSize));
const downloadable = computed(() => filtered.value.filter(item => item.id));

function stop() {
    scan?.abort();
    notice.value = '已停止读取附件。';
    progress.value = null;
}

async function read() {
    scan?.abort();
    extraction?.abort();
    extraction = undefined;
    downloading.value = null;
    packing.value = false;
    archiveError.value = '';
    failure.value = null;
    report.value = null;
    notice.value = '';
    progress.value = 0;
    const current = new AbortController();
    scan = current;
    try {
        const result = await scanPdfEmbeddedFiles(props.documentPdf, current.signal, number => { progress.value = number; });
        if (!current.signal.aborted) report.value = result;
    } catch {
        if (!current.signal.aborted) notice.value = '无法读取 PDF 附件，请重试。';
    } finally {
        if (scan === current) progress.value = null;
    }
}

async function download(item) {
    if (packing.value || downloading.value !== null) return;
    const current = new AbortController();
    extraction = current;
    downloading.value = item.index;
    failure.value = null;
    try {
        await savePdfEmbeddedFile(props.documentPdf, item, current.signal);
    } catch (error) {
        if (!current.signal.aborted) failure.value = { index: item.index, text: error.message || '无法下载此附件。' };
    } finally {
        if (extraction === current) downloading.value = null;
    }
}

/** 打包覆盖当前筛选的所有分组，与单个附件下载共用预览生命周期。@author WangYunL */
async function downloadArchive() {
    if (packing.value || downloading.value !== null || !downloadable.value.length) return;
    const current = new AbortController();
    extraction = current;
    packing.value = true;
    archiveError.value = '';
    notice.value = '';
    try {
        const count = await savePdfEmbeddedFileArchive(props.documentPdf, downloadable.value, current.signal);
        if (!current.signal.aborted) notice.value = `已打包 ${count} 份附件。`;
    } catch (error) {
        if (!current.signal.aborted) archiveError.value = error.message || '无法打包 PDF 附件。';
    } finally {
        if (extraction === current) {
            extraction = undefined;
            packing.value = false;
            if (current.signal.aborted) notice.value = '已取消打包。';
        }
    }
}

watch(() => props.documentPdf, read, { immediate: true });
watch([query, report], () => {
    group.value = 1;
    archiveError.value = '';
});
onBeforeUnmount(() => {
    scan?.abort();
    extraction?.abort();
});
</script>

<style scoped>
/* 附件清单独立滚动，长文件名可在小屏换行。@author WangYunL */
.pdf-embedded-files { min-width: 0; max-height: min(56dvh, 780px); overflow: auto; padding: 9px; border-inline-end: 1px solid var(--office-line); }
.pdf-embedded-files input { box-sizing: border-box; width: 100%; }
.pdf-embedded-files p, .pdf-embedded-files span, .pdf-embedded-files small { color: var(--office-muted); font-size: 13px; }
.pdf-embedded-files__bar { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 6px; }
.pdf-embedded-files__bar > strong { margin-inline-end: auto; }
.pdf-embedded-files__items { display: grid; gap: 5px; list-style: none; margin: 0 0 8px; padding: 0; }
.pdf-embedded-files__items li { display: grid; gap: 4px; padding: 8px; border: 1px solid var(--office-line); border-radius: 6px; overflow-wrap: anywhere; }
@media (max-width: 640px) {
    .pdf-embedded-files { max-height: 35dvh; border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
