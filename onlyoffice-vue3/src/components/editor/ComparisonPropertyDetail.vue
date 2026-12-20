<template>
    <ElDialog v-model="visible" title="完整属性值" class="document-dialog" width="min(950px, calc(100% - 28px))"
        append-to-body destroy-on-close @close="cancel">
        <p v-if="loading" role="status">正在读取完整属性…</p>
        <div v-if="error" role="alert">
            <p>{{ error }}</p>
            <ElButton @click="load">重新读取</ElButton>
        </div>
        <div v-if="data" class="property-detail">
            <strong>{{ data.label }}</strong>
            <div class="property-detail__pair">
                <section v-for="side in sides" :key="side.label" :aria-label="side.label + '属性值'">
                    <h3>{{ side.label }} <small>{{ side.type }}</small></h3>
                    <p v-if="!side.text">{{ side.text == null ? '不存在' : '空值' }}</p>
                    <pre v-else :ref="el => panes[side.label] = el" class="property-detail__value"
                        tabindex="0" :aria-label="side.label + '完整值'"><span>{{ side.leading }}</span><mark v-if="side.changed"
                        >{{ side.changed }}</mark><span>{{ side.trailing }}</span></pre>
                </section>
            </div>
        </div>
        <template #footer>
            <ElButton v-if="hasChangedText" @click="focusChange">定位改动文字</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 只从当前有序比较的冻结快照展开一项属性。@author WangYunL */
const props = defineProps({ snapshotRequest: { type: Object, required: true } });
const visible = ref(false);
const data = shallowRef(null);
const loading = ref(false);
const error = ref('');
const panes = {};
let number;
let transfer;

/** 共有前缀和后缀仅用于突出改动所在区段，避免拆开补充平面字符。@author WangYunL */
function splitValues(original, revised) {
    const left = original ?? '';
    const right = revised ?? '';
    const length = Math.min(left.length, right.length);
    let prefix = 0;
    while (prefix < length && left.codePointAt(prefix) === right.codePointAt(prefix)) {
        prefix += left.codePointAt(prefix) > 0xffff ? 2 : 1;
    }
    let suffix = 0;
    while (suffix < length - prefix && left[left.length - suffix - 1] === right[right.length - suffix - 1]) {
        suffix++;
    }
    const boundary = left.charCodeAt(left.length - suffix);
    if (suffix && boundary >= 0xdc00 && boundary <= 0xdfff) suffix--;
    return [original, revised].map(text => {
        const end = (text?.length || 0) - suffix;
        return { text, leading: text?.slice(0, prefix), changed: text?.slice(prefix, end), trailing: text?.slice(end) };
    });
}

const sides = computed(() => {
    if (!data.value) return [];
    const { original, revised, originalType, revisedType } = data.value;
    const [left, right] = splitValues(original, revised);
    return [{ label: '原稿', type: originalType, ...left }, { label: '新版', type: revisedType, ...right }];
});
const hasChangedText = computed(() => sides.value.some(side => side.changed));

function cancel() {
    transfer?.abort();
}

function show(row) {
    number = row;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    const current = new AbortController();
    transfer = current;
    data.value = null;
    loading.value = true;
    error.value = '';
    try {
        const result = await request('onlyoffice/compare/properties/detail', {
            method: 'POST', json: { ...props.snapshotRequest, number }, signal: current.signal
        });
        if (current.signal.aborted) return;
        if (!result || result.number !== number) throw new Error('未取得完整属性，请重试。');
        data.value = result;
        await nextTick();
        if (!current.signal.aborted) focusChange();
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取完整属性。');
    } finally {
        if (transfer === current) loading.value = false;
    }
}

function focusChange() {
    for (const label of ['原稿', '新版']) {
        const pane = panes[label];
        const changed = pane?.querySelector('mark');
        if (changed) pane.scrollTop = Math.max(0, changed.offsetTop - 32);
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.property-detail { display: grid; gap: 10px; min-width: 0; overflow-wrap: anywhere; }
.property-detail__pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.property-detail__pair section { min-width: 0; }
.property-detail__pair h3 { margin: 0 0 5px; font: inherit; font-weight: 650; }
.property-detail__pair small { font-weight: normal; color: var(--office-muted); }
.property-detail__value {
    position: relative; max-height: 26dvh; overflow: auto; margin: 0; padding: 8px;
    border: 1px solid var(--office-line); border-radius: 6px; white-space: pre-wrap; overflow-wrap: anywhere;
}
.property-detail__value mark { background: var(--el-color-warning-light-8); color: var(--office-ink); }
@media (max-width: 560px) {
    .property-detail__pair { grid-template-columns: minmax(0, 1fr); }
}
</style>
