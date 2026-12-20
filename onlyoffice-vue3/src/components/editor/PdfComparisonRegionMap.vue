<template>
    <ElDialog v-model="visible" title="区域总览" width="min(780px, calc(100% - 28px))"
        class="document-dialog" append-to-body destroy-on-close :show-close="!working" :close-on-click-modal="!working"
        :close-on-press-escape="!working" @closed="finish">
        <div v-if="snapshot" class="region-map">
            <div class="region-map__pages" aria-hidden="true">
                <div v-for="side in snapshot.sides" :key="side.key">
                    <strong>{{ side.label }}</strong>
                    <div class="region-map__page" :style="{ aspectRatio: snapshot.width + ' / ' + snapshot.height }">
                        <img v-if="side.image" :src="side.image" :style="{ width: percent(side.width, snapshot.width) }" alt="" />
                        <template v-for="entry in side.regions" :key="entry.index">
                            <button v-if="entry.style" type="button" class="region-map__target" tabindex="-1"
                                :class="{ 'is-current': entry.index === snapshot.selected }" :style="entry.style"
                                :disabled="working" :title="'区域 ' + (entry.index + 1)" @click="pick(entry.index)"></button>
                        </template>
                    </div>
                </div>
            </div>
            <div class="region-map__index" role="group" aria-label="按区域编号定位">
                <button v-for="(region, index) in snapshot.regions" :key="index" type="button"
                    :aria-current="index === snapshot.selected ? 'location' : undefined" :disabled="working" @click="pick(index)">区域 {{ index + 1 }}</button>
            </div>
            <div v-if="snapshot.regions.length > 1" class="region-map__export" role="group" aria-label="区域打包范围">
                <label>起始区域
                    <input v-model.number="first" type="number" :disabled="working" min="1" :max="snapshot.regions.length">
                </label>
                <label>结束区域
                    <input v-model.number="last" type="number" :disabled="working" min="1" :max="snapshot.regions.length">
                </label>
            </div>
            <p v-if="!selectedRegions.length" class="document-dialog__error" role="alert">请填写有效的区域范围。</p>
            <p v-if="working" role="status">已编码 {{ completed }} / {{ selectedRegions.length }} 张区域图</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="notice" role="status">{{ notice }}</p>
        </div>
        <template #footer>
            <ElButton v-if="working" @click="transfer?.abort()">取消打包</ElButton>
            <ElButton v-else @click="visible = false">关闭</ElButton>
            <ElButton type="primary" :disabled="working || !selectedRegions.length" :loading="working"
                @click="downloadArchive">下载区域 ZIP</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { releaseCanvas } from '@/utils/pdfComparisonRenderer.js';
import { comparisonRegionStyles } from '@/utils/pdfComparisonRegions.js';
import { comparisonGroupLabel, generatePdfComparisonRegionArchive } from '@/utils/pdfComparisonReport.js';

/** 缩略图和区域坐标冻结在同一页对，关闭后释放两张缩略图。@author WangYunL */
const emit = defineEmits(['locate']);
const props = defineProps({ comparison: { type: Object, required: true }, renderPair: { type: Function, required: true } });
const visible = ref(false);
const snapshot = shallowRef(null);
let pending;
let transfer;
const first = ref(1);
const last = ref(1);
const completed = ref(0);
const working = ref(false);
const error = ref('');
const notice = ref('');

const selectedRegions = computed(() => {
    const all = snapshot.value?.regions || [];
    if (!Number.isInteger(first.value) || !Number.isInteger(last.value) || first.value < 1 || last.value < first.value
        || last.value > all.length) return [];
    return all.slice(first.value - 1, last.value).map((region, index) => ({ region, number: first.value + index }));
});

const percent = (value, extent) => value * 100 / extent + '%';

function thumbnail(source) {
    const scale = Math.min(1, 320 / Math.max(source.width, source.height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(source.width * scale));
    canvas.height = Math.max(1, Math.round(source.height * scale));
    try {
        const context = canvas.getContext('2d');
        if (!context) return '';
        context.drawImage(source, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/png');
    } catch {
        return '';
    } finally {
        releaseCanvas(canvas);
    }
}

function show(rendered, group, selected, highlight) {
    if (!rendered?.left || !rendered.right || !rendered.regions.length) return;
    const width = Math.max(rendered.left.width, rendered.right.width);
    const height = Math.max(rendered.left.height, rendered.right.height);
    const regions = rendered.regions;
    const sides = ['left', 'right'].map(key => ({
        key, label: key === 'left' ? '原稿' : '新版', width: rendered[key].width, image: thumbnail(rendered[key]),
        regions: regions.map((region, index) => ({ index, style: comparisonRegionStyles(region, rendered[key], width, height) }))
    }));
    pending = null;
    first.value = 1;
    last.value = regions.length;
    error.value = '';
    notice.value = '';
    snapshot.value = { group, width, height, selected, regions, sides, highlight };
    visible.value = true;
}

function pick(index) {
    pending = { pairId: snapshot.value.group.pair.id, index };
    visible.value = false;
}

function finish() {
    if (visible.value) return;
    const target = pending;
    pending = null;
    snapshot.value = null;
    if (target) emit('locate', target);
}

/** 打包范围和高亮在开始时冻结，失败或取消不会下载部分结果。@author WangYunL */
async function downloadArchive() {
    if (working.value || !selectedRegions.value.length) return;
    const { group, highlight } = snapshot.value;
    const regions = selectedRegions.value;
    const current = new AbortController();
    transfer = current;
    working.value = true;
    completed.value = 0;
    error.value = '';
    notice.value = '';
    try {
        const blob = await generatePdfComparisonRegionArchive({
            group, regions, highlight, comparison: props.comparison, renderPair: props.renderPair, signal: current.signal,
            progress: count => { completed.value = count; }
        });
        if (current.signal.aborted) return;
        downloadComparisonBlob(blob, comparisonExportName(props.comparison.revised.name, `-${comparisonGroupLabel(group)}-区域对照.zip`));
        notice.value = `已发起 ${regions.length} 张区域图的 ZIP 下载。`;
    } catch (failure) {
        if (transfer !== current) return;
        if (current.signal.aborted) notice.value = '已取消区域打包。';
        else error.value = message(failure, '区域打包失败，请重试。');
    } finally {
        if (transfer === current) {
            transfer = null;
            working.value = false;
        }
    }
}

onBeforeUnmount(() => {
    const current = transfer;
    transfer = null;
    current?.abort();
});
defineExpose({ show });
</script>

<style scoped>
/* 两幅图共用画布比例，编号列表提供等效的键盘入口。@author WangYunL */
.region-map { display: grid; gap: 12px; }
.region-map__pages { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 12px; max-width: 480px; width: 100%; margin-inline: auto; }
.region-map__pages > div { display: grid; gap: 4px; min-width: 0; }
.region-map__page { position: relative; box-sizing: border-box; min-width: 0; background: var(--office-table-head); outline: 1px solid var(--office-line); }
.region-map__page img { position: absolute; inset: 0 auto auto 0; display: block; }
.region-map__target { position: absolute; box-sizing: border-box; border: 1px solid var(--el-color-primary); padding: 0; min-width: 5px; min-height: 5px; background: var(--office-accent-soft); cursor: pointer; }
.region-map__target:hover, .region-map__target.is-current { outline: 2px solid var(--el-color-primary); }
.region-map__index { display: flex; flex-wrap: wrap; gap: 6px; max-height: 18dvh; overflow: auto; padding: 3px; }
.region-map__index button { padding: 4px 8px; border-radius: 5px; border: 1px solid var(--office-line); background: var(--office-surface); color: var(--office-ink); font: inherit; cursor: pointer; }
.region-map__index button[aria-current] { color: var(--office-accent); border-color: var(--el-color-primary); }
.region-map__export { display: flex; flex-wrap: wrap; gap: 8px; }
.region-map__export label { display: flex; align-items: center; gap: 5px; }
.region-map__export input { width: 4em; background: var(--office-surface); color: var(--office-ink); border: 1px solid var(--office-line); }
.region-map p { margin: 0; }
</style>
