<template>
    <details class="coverage-panel">
        <summary>检查验证覆盖</summary>
        <p v-if="!sheet" class="form-help">先在上方选择工作表。</p>
        <form v-else class="coverage-panel__form" @submit.prevent="check">
            <label>录入范围 <input v-model.trim="range" placeholder="例如 B2:D200" maxlength="24"
                :disabled="stale" @input="reset"></label>
            <ElButton native-type="submit" :disabled="!range || stale" :loading="loading">检查覆盖</ElButton>
        </form>
        <p class="form-help">核对选区是否配置了限制录入值的规则，空白格也参与检查。</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <template v-if="result && !stale">
            <p role="status">{{ result.sheet }} / {{ result.range }} · 检查 {{ result.cells }} 格 ·
                未覆盖 {{ result.uncovered }} 格</p>
            <p v-if="result.uncovered" class="coverage-panel__gaps" aria-label="未覆盖位置">
                {{ result.gaps.join('、') }}
            </p>
            <p v-if="result.gapRanges > result.gaps.length" class="form-help">
                共 {{ result.gapRanges }} 段，已列出前 {{ result.gaps.length }} 段。可缩小录入范围继续核对。
            </p>
        </template>
    </details>
</template>

<script setup>
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 覆盖结果绑定当前规则版本、工作表及录入范围，切换时取消旧请求。@author WangYunL */
const props = defineProps({
    path: { type: String, required: true },
    revision: { type: String, required: true },
    sheet: { type: String, required: true },
    stale: Boolean
});
const emit = defineEmits(['stale']);
const range = ref('');
const loading = ref(false);
const error = ref('');
const result = shallowRef(null);
let operation;

function reset() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    error.value = '';
    result.value = null;
}

async function check() {
    if (!props.sheet || !range.value || props.stale || loading.value) return;
    reset();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    const query = new URLSearchParams({ revision: props.revision, sheet: props.sheet, range: range.value });
    try {
        const data = await request(props.path + '/coverage?' + query, { signal: current.signal });
        if (!current.signal.aborted) result.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            error.value = message(failure, '暂时无法检查验证覆盖。');
            if (failure?.status === 409) emit('stale');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

watch(() => [props.path, props.revision, props.sheet], reset);
onBeforeUnmount(reset);
</script>

<style scoped>
.coverage-panel { margin: 8px 0; padding: 8px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.coverage-panel summary { cursor: pointer; width: fit-content; }
.coverage-panel__form { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 8px; }
.coverage-panel__form input { width: min(13ch, 40vw); min-height: 28px; padding: 2px 4px;
    border: 1px solid var(--office-line); border-radius: 4px; background: var(--el-bg-color); color: var(--office-ink); }
.coverage-panel__gaps { overflow-wrap: anywhere; max-height: 9em; overflow: auto; }
</style>
