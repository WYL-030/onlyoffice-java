<template>
    <section class="compare-find" aria-label="两栏全文查找" @keydown.esc="onEscape">
        <form class="compare-find__controls" @submit.prevent="search">
            <label :for="queryId">全文关键词</label>
            <input :id="queryId" ref="input" v-model="query" type="search" maxlength="200" />
            <label class="compare-find__case"><input v-model="matchCase" type="checkbox" />区分大小写</label>
            <button type="submit" :disabled="!ready || busy || !query.trim()">查找</button>
            <button type="button" @click="emit('close')">收起查找</button>
        </form>
        <div v-if="submitted" class="compare-find__results">
            <div v-for="side in sides" :key="side.key" class="compare-find__side" :aria-label="side.label + '查找结果'">
                <strong>{{ side.label }}</strong>
                <span role="status">{{ summary(side.key) }}</span>
                <button type="button" :aria-label="side.label + '上一个命中'" :disabled="!canStep(side.key)" @click="move(side.key, false)">上一处</button>
                <button type="button" :aria-label="side.label + '下一个命中'" :disabled="!canStep(side.key)" @click="move(side.key, true)">下一处</button>
            </div>
        </div>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef, useId, watch } from 'vue';

/** 配对查找共用关键词，各侧原生命中按自己的顺序阅读。@author WangYunL */
const props = defineProps({ ready: Boolean, find: { type: Function, required: true }, clear: { type: Function, required: true } });
const emit = defineEmits(['close']);
const queryId = 'comparison-find-' + useId();
const sides = [{ key: 'original', label: '原稿' }, { key: 'revised', label: '新版' }];
const query = ref('');
const matchCase = ref(false);
const submitted = shallowRef(null);
const input = ref(null);
const results = reactive({ original: null, revised: null });
const pending = reactive({ original: false, revised: false });
const busy = computed(() => sides.some(side => pending[side.key]));

function summary(side) {
    if (pending[side]) return '正在查找…';
    const result = results[side];
    if (!result) return '查找未完成，可重新查找。';
    if (!result.count) return '未找到';
    return result.index ? `第 ${result.index} / ${result.count} 处` : `共 ${result.count} 处`;
}

function canStep(side) {
    return props.ready && !pending[side] && Boolean(results[side]?.count);
}

async function search() {
    if (!props.ready || busy.value || !query.value.trim()) return;
    const request = { query: query.value.trim(), matchCase: matchCase.value };
    submitted.value = request;
    await Promise.all(sides.map(side => read(side.key, request, true)));
}

function move(side, forward) {
    if (submitted.value && canStep(side)) void read(side, submitted.value, forward);
}

async function read(side, request, forward) {
    pending[side] = true;
    try {
        const result = await props.find(side, request.query, request.matchCase, forward);
        if (submitted.value === request) results[side] = result || null;
    } catch {
        if (submitted.value === request) results[side] = null;
    } finally {
        if (submitted.value === request) pending[side] = false;
    }
}

/** 新词替换或关闭时只清理工作台的查找会话。@author WangYunL */
function clearDraft() {
    if (!submitted.value) return;
    submitted.value = null;
    for (const { key } of sides) {
        results[key] = null;
        pending[key] = false;
        props.clear(key);
    }
}

function resetSide(side) {
    results[side] = null;
}

function onEscape(event) {
    if (event.isComposing) return;
    event.stopPropagation();
    event.preventDefault();
    emit('close');
}

watch([query, matchCase], clearDraft);
onMounted(() => input.value?.focus());
onBeforeUnmount(clearDraft);
defineExpose({ resetSide });
</script>

<style scoped>
/* 查找栏在比较工具条内展开，两侧的跳转按钮保持各自可达。@author WangYunL */
.compare-find { display: grid; flex: 0 0 100%; min-width: 0; gap: 7px; padding: 6px 0 2px; border-top: 1px solid var(--office-line); }
.compare-find__controls, .compare-find__results, .compare-find__side, .compare-find__case {
    display: flex; align-items: center; flex-wrap: wrap; gap: 6px 9px; min-width: 0;
}
.compare-find__controls > input[type="search"] { flex: 0 1 210px; min-width: 110px; max-width: 100%; }
.compare-find__results { gap: 6px 18px; }
.compare-find__side span { color: var(--office-muted); min-width: 6em; font-variant-numeric: tabular-nums; }
.compare-find button, .compare-find__controls > input[type="search"] {
    border: 1px solid var(--office-line); border-radius: 4px; padding: 4px 8px; background: var(--office-surface); color: var(--office-ink); font: inherit;
}
.compare-find button { cursor: pointer; }
.compare-find button:disabled { opacity: .5; cursor: default; }
.compare-find input:focus-visible, .compare-find button:focus-visible { outline: 2px solid var(--office-accent); }
</style>
