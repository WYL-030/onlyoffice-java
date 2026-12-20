<template>
    <ElDialog v-model="visible" title="导入格式转换方案" class="document-dialog" width="min(650px, calc(100% - 28px))"
        append-to-body destroy-on-close @close="reset">
        <div class="document-dialog__stack conversion-plan">
            <label>方案 JSON <input type="file" accept=".json,application/json" aria-label="选择格式转换方案 JSON" :disabled="adding" @change="choose" /></label>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-else-if="reading" role="status">正在读取方案…</p>
            <template v-if="preview.length">
                <p class="form-help" role="status">
                    {{ adding ? '正在核对源版本…' : `可加入 ${ready} / ${preview.length} 项 · 按方案顺序追加` }}
                </p>
                <p v-if="hasRevisions" class="form-help">确认加入时会核对固定版本，跳过无法读取的版本并显示原因。</p>
                <ol class="conversion-plan__rows">
                    <li v-for="entry in preview" :key="conversionOutputKey(entry.id, entry.target, entry.sourceRevision)">
                        <strong>{{ entry.name }}</strong>
                        <span v-if="hasRevisions" :title="entry.sourceRevision?.digest">{{ conversionRevisionLabel(entry.sourceRevision) }}</span>
                        <span>{{ entry.target.toUpperCase() }}</span>
                        <span>{{ labels[entry.status] }}</span>
                    </li>
                </ol>
            </template>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton type="primary" :loading="adding" :disabled="adding || blocked || !ready" @click="apply">加入转换队列</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { conversionOutputKey, conversionPlanFileLimit, conversionRevisionLabel, readConversionPlan } from '@/utils/conversionQueuePlan.js';

/** 方案先在本地预览，确认时统一核对指定的源版本。@author WangYunL 2026-12-19 */
const props = defineProps({ inspect: { type: Function, required: true }, append: { type: Function, required: true }, blocked: Boolean });
const visible = ref(false);
const plan = shallowRef([]);
const reading = ref(false);
const adding = ref(false);
const error = ref('');
const preview = computed(() => props.inspect(plan.value));
const hasRevisions = computed(() => preview.value.some(entry => entry.sourceRevision));
const ready = computed(() => preview.value.filter(entry => entry.status === 'ready').length);
const labels = { ready: '可加入', existing: '此目标已在队列', 'legacy-source': '此来源已在队列（旧版方案）',
    unavailable: '文件不可用或正在保存', unsupported: '目标格式不可用', 'unsupported-revision': '来源不支持版本转换', full: '超过队列剩余容量' };
let generation = 0;
let submission;

/**
 * 使旧读取任务失效并中止尚未完成的入队确认。
 * @returns {void} 清空预览状态。
 * @author WangYunL 2026-12-19
 */
function reset() {
    generation++;
    submission?.abort();
    submission = undefined;
    adding.value = false;
    plan.value = [];
    reading.value = false;
    error.value = '';
}

/**
 * 打开空的方案预览窗口。
 * @returns {void} 无返回值。
 * @author WangYunL 2026-12-19
 */
function show() {
    reset();
    visible.value = true;
}

/**
 * 检查文件大小及方案结构，仅展示最近一次选择的文件。
 * @param {Event} event 文件输入框的选择事件。
 * @returns {Promise<void>} 生成当前方案预览或错误提示。
 * @author WangYunL 2026-12-19
 */
async function choose(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    reset();
    const current = generation;
    if (file.size > conversionPlanFileLimit) {
        error.value = '格式转换方案文件最多 64 KiB。';
        return;
    }
    reading.value = true;
    try {
        const parsed = readConversionPlan(await file.text());
        if (current === generation) plan.value = parsed;
    } catch (failure) {
        if (current === generation) error.value = failure.message || '无法读取方案文件。';
    } finally {
        if (current === generation) reading.value = false;
    }
}

/**
 * 确认导入并等待归档校验，关闭窗口时取消本轮追加。
 * @returns {Promise<void>} 成功追加后关闭窗口。
 * @author WangYunL 2026-12-19
 */
async function apply() {
    if (adding.value || props.blocked || !ready.value) return;
    const current = new AbortController();
    submission = current;
    error.value = '';
    adding.value = true;
    try {
        if (await props.append(plan.value, current.signal) && !current.signal.aborted) visible.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = failure.message || '无法核对方案中的源版本，请重试。';
    } finally {
        if (submission === current) adding.value = false;
    }
}

onBeforeUnmount(reset);
defineExpose({ show });
</script>

<style scoped>
.conversion-plan p { margin: 0; }
.conversion-plan [role="alert"] { overflow-wrap: anywhere; }
.conversion-plan input { width: 100%; min-width: 0; }
.conversion-plan label { display: grid; gap: 6px; }
.conversion-plan__rows { list-style: none; margin: 0; padding: 0; max-height: 45dvh; overflow: auto; }
.conversion-plan__rows li { display: flex; gap: 6px 12px; flex-wrap: wrap; padding: 6px 0; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.conversion-plan__rows strong { flex: 1 1 150px; min-width: 0; }
</style>
