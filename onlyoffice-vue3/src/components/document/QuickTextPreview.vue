<template>
    <section class="quick-text" aria-label="文本预览" @keydown="handlePreviewShortcut">
        <form class="quick-text__tools" role="search" aria-label="查找预览文本" @submit.prevent="move(1)">
            <input ref="searchField" v-model="query" type="search" maxlength="160" aria-label="查找文本"
                aria-keyshortcuts="Control+F Meta+F" placeholder="查找文本" @keydown.enter="findKey">
            <label><input v-model="matchCase" type="checkbox"> 区分大小写</label>
            <button type="button" :disabled="matches.hits.length < 2" @click="move(-1)">上一个</button>
            <button type="submit" :disabled="matches.hits.length < 2">下一个</button>
        </form>
        <form class="quick-text__tools" aria-label="原文行号定位" @submit.prevent="jump">
            <label>跳到行
                <input ref="lineField" v-model.number="requestedLine" type="number" min="1" :max="lineStarts.length" step="1"
                    aria-label="跳到行" aria-keyshortcuts="Control+G Meta+G" required>
            </label>
            <button type="submit" :disabled="!validLine">定位</button>
            <button v-if="currentLine" type="button" @click="emit('copy-line', currentLine)">复制此行链接</button>
            <small>共 {{ lineStarts.length }} 行</small>
            <button type="button" :aria-expanded="showCounts" @mousedown.prevent @click="showCounts = !showCounts">
                {{ showCounts ? '收起统计' : '字数统计' }}
            </button>
        </form>
        <TextPreviewCounts v-if="showCounts && viewport" :content="content" :viewport="viewport" />
        <p v-if="unavailableLine" class="quick-text__status" role="status">链接指定行超出当前原文范围，共 {{ lineStarts.length }} 行。</p>
        <p v-if="locatedLine" class="quick-text__status" role="status">已定位到第 {{ locatedLine }} 行。</p>
        <p v-else-if="query" class="quick-text__status" role="status">
            <template v-if="selection">
                第 {{ active + 1 }} / {{ matches.hits.length }}{{ matches.truncated ? '+' : '' }} 处 · 第 {{ selection.line }} 行
                <span v-if="matches.truncated">（仅定位前 {{ matchLimit }} 处）</span>
            </template>
            <template v-else>没有匹配的文本。</template>
        </p>
        <pre ref="viewport" class="quick-text__content" tabindex="0" aria-label="原文"><template v-if="selection">{{ selection.before }}<mark ref="mark" :class="{ 'quick-text__empty-line': !selection.text }">{{ selection.text }}</mark>{{ selection.after }}</template><template v-else>{{ content }}</template></pre>
    </section>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue';
import TextPreviewCounts from './TextPreviewCounts.vue';

/** 在已加载原文上做字面查找，只高亮当前位置，避免大量匹配产生过多节点。@author WangYunL */
const props = defineProps({ content: { type: String, required: true }, initialLine: Number, initialCounts: Boolean });
const emit = defineEmits(['copy-line', 'location']);
const query = ref('');
const matchCase = ref(false);
const active = ref(0);
const viewport = ref(null);
// 统计只在用户展开后计算，沿用原文当前编码及查找标记。@author WangYunL 2026-12-20
const showCounts = ref(props.initialCounts);
const mark = ref(null);
const searchField = ref(null);
const lineField = ref(null);
const requestedLine = ref(1);
const locatedLine = ref(0);
const unavailableLine = ref(false);
const matchLimit = 10000;

/** 只保存原文行首偏移，保留 CRLF、单独的 CR 和末尾空行。@author WangYunL */
const lineStarts = computed(() => {
    const offsets = [0];
    for (const match of props.content.matchAll(/\r\n?|\n/gu)) offsets.push(match.index + match[0].length);
    return offsets;
});
const validLine = computed(() => Number.isInteger(requestedLine.value) && requestedLine.value > 0
    && requestedLine.value <= lineStarts.value.length);

const matches = computed(() => {
    const hits = [];
    if (!query.value) return { hits, truncated: false };
    const escaped = query.value.replace(/[.*+?^\x24{}()|[\]\\]/gu, '\\$&');
    const pattern = new RegExp(escaped, matchCase.value ? 'gu' : 'giu');
    for (const match of props.content.matchAll(pattern)) {
        if (hits.length === matchLimit) return { hits, truncated: true };
        hits.push({ start: match.index, end: match.index + match[0].length });
    }
    return { hits, truncated: false };
});
const selection = computed(() => {
    if (locatedLine.value) {
        const start = lineStarts.value[locatedLine.value - 1];
        const next = lineStarts.value[locatedLine.value];
        const text = props.content.slice(start, next).replace(/\r\n?$|\n$/u, '');
        return { before: props.content.slice(0, start), text, after: props.content.slice(start + text.length) };
    }
    const hit = matches.value.hits[active.value];
    if (!hit) return null;
    const before = props.content.slice(0, hit.start);
    return { before, text: props.content.slice(hit.start, hit.end), after: props.content.slice(hit.end),
        line: before.split(/\r\n?|\n/u).length };
});
const currentLine = computed(() => locatedLine.value || selection.value?.line || 0);
watch(currentLine, () => emit('location'));

watch([query, matchCase], () => {
    active.value = 0;
    locatedLine.value = 0;
}, { flush: 'sync' });
watch(() => props.content, () => {
    requestedLine.value = 1;
    locatedLine.value = 0;
    active.value = 0;
}, { flush: 'sync' });

/** 仅滚动原文窗格，保留工具栏与外层弹窗的当前位置。@author WangYunL */
function scrollToMark() {
    const container = viewport.value;
    const target = mark.value;
    if (!container || !target) return;
    const view = container.getBoundingClientRect();
    const hit = target.getBoundingClientRect();
    container.scrollTop += hit.top - view.top - container.clientHeight / 2;
}

watch(selection, scrollToMark, { flush: 'post' });

function jump() {
    if (!validLine.value) return;
    unavailableLine.value = false;
    if (requestedLine.value === locatedLine.value) scrollToMark();
    else locatedLine.value = requestedLine.value;
}

onMounted(() => {
    if (!props.initialLine) return;
    if (props.initialLine > lineStarts.value.length) {
        unavailableLine.value = true;
        return;
    }
    requestedLine.value = props.initialLine;
    jump();
});

function move(direction) {
    locatedLine.value = 0;
    const count = matches.value.hits.length;
    if (count > 1) active.value = (active.value + direction + count) % count;
}

function findKey(event) {
    if (event.isComposing) return;
    event.preventDefault();
    move(event.shiftKey ? -1 : 1);
}

function handlePreviewShortcut(event) {
    if (event.isComposing || !(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey) return;
    const key = event.key.toLowerCase();
    const field = key === 'f' ? searchField.value : key === 'g' ? lineField.value : null;
    if (!field) return;
    event.preventDefault();
    field.focus();
    field.select();
}
</script>

<style scoped>
/* 查找控件固定在可独立滚动的原文区域上方。@author WangYunL */
.quick-text__tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 8px; }
.quick-text__tools input[type='search'] { flex: 1 1 180px; width: 100%; min-width: 0; }
.quick-text__tools :is(button, input[type='search'], input[type='number']) { padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); }
.quick-text__tools input[type='number'] { width: 6em; }
.quick-text__tools button:disabled { opacity: .55; }
.quick-text__status { margin: 0 0 8px; color: var(--office-muted); }
.quick-text__content { max-height: 58dvh; margin: 0; padding: 14px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.6; background: var(--office-table-head); }
.quick-text__content mark { background: #ffe479; color: #26210c; }
.quick-text__empty-line::before { content: ' '; display: inline-block; width: 1ch; }
</style>
