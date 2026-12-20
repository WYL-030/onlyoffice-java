<template>
    <aside class="pdf-pair-list" :aria-label="presentation ? '幻灯片对照清单' : 'PDF 对照页清单'">
        <header>
            <strong>{{ presentation ? '幻灯片' : '页对照' }}</strong><span>{{ changedCount }} 组有变化</span>
            <button type="button" :aria-pressed="thumbnails" @click="thumbnails = !thumbnails">缩略图</button>
            <button type="button" :aria-pressed="checking" @click="checking = !checking">勾选<span v-if="checkedIds.size">（{{ checkedIds.size }}）</span></button>
        </header>
        <div v-if="review" class="pdf-pair-list__actions pdf-pair-list__review">
            <span role="status">{{ review.loading ? '正在读取核对记录…' : `已核对 ${review.count} / ${review.total} 组` }}</span>
            <button type="button" :disabled="!review.enabled || review.loading" @click="emit('review')">
                {{ review.current ? '取消核对' : '标为已核对' }}
            </button>
            <button type="button" :disabled="!review.enabled || review.loading || review.current"
                @click="emit('review-next')">核对并下一处</button>
            <button type="button" :disabled="!review.noteEnabled" @click="emit('note')">核对备注</button>
        </div>
        <div v-if="review" class="pdf-pair-list__actions">
            <label>核对筛选
                <select :value="review.filter" :disabled="!review.ready || review.saving" @change="emit('review-filter', $event.target.value)">
                    <option value="all">全部核对状态</option>
                    <option value="pending">只看待核对</option>
                    <option value="reviewed">只看已核对</option>
                </select>
            </label>
            <span v-if="review.notice" role="status">{{ review.notice }}</span>
        </div>
        <div v-if="review" class="pdf-pair-list__actions" role="group" aria-label="批量核对筛选结果">
            <button type="button" :disabled="!review.ready || review.saving || !review.filteredPending"
                @click="emit('review-batch', true)">核对筛选结果（{{ review.filteredPending }}）</button>
            <button type="button" :disabled="!review.ready || review.saving || !review.filteredReviewed"
                @click="emit('review-batch', false)">取消核对筛选结果（{{ review.filteredReviewed }}）</button>
        </div>
        <div v-if="review?.error" class="pdf-pair-list__actions" role="alert">
            <span>{{ review.error }}</span><button type="button" @click="emit('reload-review')">重试读取</button>
        </div>
        <div v-if="checking" class="pdf-pair-list__actions">
            <button type="button" :disabled="!pairs.length || pairs.every(pair => checkedIds.has(pair.id))" @click="checkMatches">勾选筛选结果</button>
            <button type="button" :disabled="!checkedIds.size" @click="checkedIds = new Set()">清空勾选</button>
        </div>
        <div v-if="thumbnails && pairs.length > groupSize" class="pdf-pair-list__pages">
            <button type="button" :disabled="group === 0" aria-label="上一组缩略图" @click="group--">上一组</button>
            <span role="status">{{ first + 1 }}–{{ Math.min(first + groupSize, pairs.length) }} / {{ pairs.length }}</span>
            <button type="button" :disabled="first + groupSize >= pairs.length" aria-label="下一组缩略图" @click="group++">下一组</button>
        </div>
        <ol v-if="visiblePairs.length" :key="thumbnails ? group : -1" ref="list">
            <li v-for="pair in visiblePairs" :key="pair.id" :class="{ 'pdf-pair-list__item--checking': checking }">
                <input v-if="checking" type="checkbox" :checked="checkedIds.has(pair.id)"
                    :aria-label="`勾选 ${pageName(pair.left, pair.leftHidden, 'left')} ↔ ${pageName(pair.right, pair.rightHidden, 'right')}`"
                    @change="checkPair(pair.id, $event.target.checked)" />
                <button type="button" :aria-current="pair.id === selected ? 'true' : undefined" @click="emit('select', pair.id)">
                    <span v-if="thumbnails" class="pdf-pair-list__previews" aria-hidden="true">
                        <span v-for="side in sides" :key="side" class="pdf-pair-list__frame">
                            <img v-if="images[imageKey(side, pair[side])]" :src="images[imageKey(side, pair[side])]" alt="" draggable="false">
                            <small v-else>{{ thumbnailStatus(side, pair) }}</small>
                        </span>
                    </span>
                    <span>{{ pageName(pair.left, pair.leftHidden, 'left') }} ↔ {{ pageName(pair.right, pair.rightHidden, 'right') }}</span>
                    <small :data-state="pair.state">{{ pairLabel(pair) }}</small>
                    <small v-if="reviewedIds?.has(pair.id)" class="pdf-pair-list__reviewed">已核对</small>
                    <small v-if="notedIds?.has(pair.id)" class="pdf-pair-list__hit">有备注</small>
                    <small v-if="searchHits?.has(pair.id)" class="pdf-pair-list__hit">{{ searchHits.get(pair.id) }}</small>
                </button>
            </li>
        </ol>
    </aside>
</template>

<script setup>
import { computed, ref, watch } from 'vue';

/** 清单与画布共用同一批页对，缩略图按当前浏览分组依次渲染。@author WangYunL */
const props = defineProps({
    pairs: { type: Array, required: true },
    selected: String,
    changedCount: Number,
    presentation: Boolean,
    searchHits: Map,
    review: Object,
    reviewedIds: Set,
    notedIds: Set,
    pageName: { type: Function, required: true },
    pairLabel: { type: Function, required: true },
    readThumbnail: { type: Function, required: true }
});
const emit = defineEmits(['select', 'review', 'review-next', 'review-filter', 'review-batch', 'reload-review', 'note']);
const thumbnails = defineModel('thumbnails', { type: Boolean, default: false });
const checking = defineModel('checking', { type: Boolean, default: false });
const checkedIds = defineModel('checkedIds', { type: Set, required: true });
const list = ref(null);
const group = ref(0);
const groupSize = 12;
const maxCached = 72;
const sides = ['left', 'right'];
const first = computed(() => group.value * groupSize);
const visiblePairs = computed(() => thumbnails.value ? props.pairs.slice(first.value, first.value + groupSize) : props.pairs);
const images = ref({});
const cache = new Map();
const imageKey = (side, page) => `${side}:${page}`;

/** 勾选记录按页对标识保留，翻组或筛选不会改变已经勾选的其他组。@author WangYunL */
function checkPair(id, checked) {
    const next = new Set(checkedIds.value);
    if (checked) next.add(id);
    else next.delete(id);
    checkedIds.value = next;
}

function checkMatches() {
    checkedIds.value = new Set([...checkedIds.value, ...props.pairs.map(pair => pair.id)]);
}

function thumbnailStatus(side, pair) {
    if (!pair[side]) return props.presentation ? '无幻灯片' : '缺页';
    return images.value[imageKey(side, pair[side])] === null ? '图像不可用' : '加载中…';
}

watch([() => props.selected, () => props.pairs, thumbnails], () => {
    const index = props.pairs.findIndex(pair => pair.id === props.selected);
    group.value = Math.max(0, Math.floor(index / groupSize));
}, { immediate: true });

/** 只滚动导航清单，定位或回退时不带动旁边的对照画布。@author WangYunL */
watch([() => props.selected, visiblePairs, list], () => {
    const current = list.value?.querySelector('[aria-current="true"]');
    if (!current) return;
    const bounds = list.value.getBoundingClientRect();
    const active = current.getBoundingClientRect();
    if (active.top < bounds.top) list.value.scrollTop += active.top - bounds.top;
    else if (active.bottom > bounds.bottom) list.value.scrollTop += active.bottom - bounds.bottom;
}, { flush: 'post' });

watch([thumbnails, visiblePairs], async ([enabled, pairs], _, onCleanup) => {
    images.value = {};
    if (!enabled || !pairs.length) return;
    const controller = new AbortController();
    const { signal } = controller;
    onCleanup(() => controller.abort());
    const display = images.value;
    for (const pair of pairs) {
        for (const side of sides) {
            if (signal.aborted) return;
            const page = pair[side];
            if (!page) continue;
            const key = imageKey(side, page);
            if (cache.has(key)) {
                display[key] = cache.get(key);
                continue;
            }
            try {
                const source = await props.readThumbnail(side, page, signal);
                if (signal.aborted) return;
                if (cache.size >= maxCached) cache.delete(cache.keys().next().value);
                cache.set(key, source);
                display[key] = source;
            } catch {
                if (!signal.aborted) display[key] = null;
            }
        }
    }
}, { immediate: true });
</script>

<style scoped>
/* 文字模式和缩略图模式共用同一套导航按钮及选中状态。@author WangYunL */
.pdf-pair-list { display: flex; flex-direction: column; min-height: 0; min-width: 0; border-inline-end: 1px solid var(--office-line); }
.pdf-pair-list header, .pdf-pair-list__pages, .pdf-pair-list__actions { display: flex; align-items: center; justify-content: space-between; gap: 4px; padding: 7px 8px; font-size: 12px; }
.pdf-pair-list header { flex-wrap: wrap; }
.pdf-pair-list__actions { flex-wrap: wrap; justify-content: flex-start; padding-top: 0; }
.pdf-pair-list__review { justify-content: space-between; }
.pdf-pair-list__actions select { padding: 3px 4px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink); font: inherit; }
.pdf-pair-list__actions label { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; }
.pdf-pair-list header button, .pdf-pair-list__pages button, .pdf-pair-list__actions button {
    padding: 3px 5px; border: 1px solid var(--office-line); border-radius: 4px; background: var(--office-surface); color: var(--office-ink);
    font: inherit; cursor: pointer;
}
.pdf-pair-list header button[aria-pressed=true] { border-color: var(--office-accent); color: var(--office-accent); }
.pdf-pair-list button:disabled { opacity: .55; cursor: default; }
.pdf-pair-list header span, .pdf-pair-list small { color: var(--office-muted); }
.pdf-pair-list ol { flex: 1; list-style: none; overflow: auto; min-height: 0; padding: 0; margin: 0; }
.pdf-pair-list li button {
    display: grid; gap: 3px; padding: 7px 10px; width: 100%; border: 0; border-top: 1px solid var(--office-line);
    background: var(--office-surface); color: var(--office-ink); text-align: start; cursor: pointer;
}
.pdf-pair-list li button:focus-visible { outline-offset: -2px; }
.pdf-pair-list__item--checking { display: grid; grid-template-columns: 32px minmax(0, 1fr); align-items: start; }
.pdf-pair-list__item--checking > input { margin: 10px auto 0; accent-color: var(--office-accent); }
.pdf-pair-list li button[aria-current=true], .pdf-pair-list li button:hover { background: var(--office-accent-soft); }
.pdf-pair-list small[data-state=added] { color: var(--office-success); }
.pdf-pair-list small[data-state=removed] { color: var(--office-error); }
.pdf-pair-list small[data-state=moved] { color: var(--office-accent); }
.pdf-pair-list .pdf-pair-list__hit { color: var(--office-accent); }
.pdf-pair-list .pdf-pair-list__reviewed { color: var(--office-success); }
.pdf-pair-list__previews { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 5px; }
.pdf-pair-list__frame { display: grid; place-items: center; min-width: 0; height: 66px; background: var(--office-table-head); }
.pdf-pair-list__frame img { width: 100%; height: 66px; object-fit: contain; }
@media (max-width: 760px) {
    .pdf-pair-list { border-inline-end: 0; border-bottom: 1px solid var(--office-line); }
}
</style>
