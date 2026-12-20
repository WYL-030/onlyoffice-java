<template>
    <ElDialog v-model="visible" title="批量重命名" class="document-dialog" width="min(840px, calc(100% - 24px))"
        append-to-body destroy-on-close :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving">
        <div v-if="!execution" class="batch-rename__settings">
            <label>命名方式
                <select v-model="rule.mode" aria-label="命名方式">
                    <option value="replace">查找替换</option>
                    <option value="affix">添加前后缀</option>
                    <option value="number">按顺序编号</option>
                </select>
            </label>
            <template v-if="rule.mode === 'replace'">
                <label>查找文字 <input v-model="rule.search" maxlength="200"></label>
                <label>替换为 <input v-model="rule.replacement" maxlength="200" placeholder="留空表示删除"></label>
            </template>
            <template v-else-if="rule.mode === 'affix'">
                <label>前缀 <input v-model="rule.prefix" maxlength="200"></label>
                <label>后缀 <input v-model="rule.suffix" maxlength="200"></label>
            </template>
            <label v-else>起始编号 <input v-model="rule.start" type="number" min="1" max="999999" step="1"
                :aria-invalid="invalidStart" :aria-describedby="invalidStart ? 'rename-start-error' : undefined"></label>
        </div>
        <p v-if="!execution && invalidStart" id="rename-start-error" class="document-dialog__error" role="alert">
            起始编号应为 1 至 999999 的整数。
        </p>
        <p v-if="!execution" class="form-help">
            保留原扩展名。{{ rule.mode === 'replace' ? '查找区分大小写。' : '' }}
            {{ rule.mode === 'number' ? '编号按「核对所选」中的顺序生成，取消某项时保留其余编号。' : '' }}
        </p>
        <p role="status">
            <template v-if="execution">{{ saving ? '正在保存' : '处理结果' }} · 已成功 {{ savedCount }} / {{ execution.length }} 项</template>
            <template v-else>将重命名 {{ checked.length }} / {{ files.length }} 项<span
                v-if="invalidCount"> · {{ invalidCount }} 个无效名称</span></template>
        </p>
        <div class="batch-rename__table" role="region" aria-label="文件名预览与结果" tabindex="0">
            <table>
                <thead><tr><th scope="col">原名称</th><th scope="col">新名称</th><th scope="col">状态</th></tr></thead>
                <tbody>
                    <tr v-for="row in displayRows" :key="row.id">
                        <td>{{ row.before }}</td><td>{{ row.name }}</td>
                        <td>
                            <label v-if="row.status === 'ready'">
                                <input type="checkbox" :checked="!excluded.has(row.id)"
                                    :aria-label="`重命名 ${row.before}`" @change="toggle(row.id, $event.target.checked)">
                                应用
                            </label>
                            <template v-else>{{ statuses[row.status] }}</template>
                            <small v-if="row.error">{{ row.error }}</small>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
        <template #footer>
            <ElButton :disabled="saving" @click="visible = false">关闭</ElButton>
            <ElButton v-if="!execution" type="primary" :disabled="!checked.length" @click="submit">重命名所选项</ElButton>
            <ElButton v-else-if="retryable.length" type="primary" :loading="saving" @click="run(retryable)">重试失败项</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, post } from '@/api/http.js';
import { previewDocumentRename, validDocumentRenameStart } from '@/utils/documentBatchRename.js';

/** 批量规则只产生预览，实际保存逐项调用现有文件改名接口。@author WangYunL */
const emit = defineEmits(['processed']);
const visible = ref(false);
const saving = ref(false);
const files = shallowRef([]);
const execution = ref(null);
const excluded = reactive(new Set());
const defaults = () => ({ mode: 'replace', search: '', replacement: '', prefix: '', suffix: '', start: 1 });
const rule = reactive(defaults());
const statuses = {
    unchanged: '无变化', invalid: '名称无效', waiting: '待保存', working: '保存中', saved: '已成功',
    blocked: '请刷新后核对', failed: '可重试'
};
const preview = computed(() => files.value.map((file, index) => previewDocumentRename(file, rule, index)));
const invalidStart = computed(() => rule.mode === 'number' && !validDocumentRenameStart(rule.start));
const checked = computed(() => preview.value.filter(row => row.status === 'ready' && !excluded.has(row.id)));
const invalidCount = computed(() => preview.value.filter(row => row.status === 'invalid').length);
const displayRows = computed(() => execution.value ?? preview.value);
const savedCount = computed(() => execution.value?.filter(row => row.status === 'saved').length ?? 0);
const retryable = computed(() => execution.value?.filter(row => row.status === 'failed') ?? []);

function show(selection) {
    if (saving.value) return;
    files.value = selection.map(({ id, name }) => ({ id, name }));
    execution.value = null;
    excluded.clear();
    Object.assign(rule, defaults());
    visible.value = true;
}

function toggle(id, enabled) {
    if (enabled) excluded.delete(id);
    else excluded.add(id);
}

function submit() {
    if (saving.value || execution.value || !checked.value.length) return;
    execution.value = checked.value.map(row => ({ ...row, status: 'waiting' }));
    void run(execution.value);
}

/** 固定本轮目标，失败项重试复用同一目标及原名称，已成功项无需重提。@author WangYunL */
async function run(queue) {
    if (saving.value || !queue.length) return;
    saving.value = true;
    try {
        for (const row of queue) {
            row.status = 'working';
            row.error = '';
            try {
                const saved = await post(`documents/${encode(row.id)}/rename`, { name: row.name, expectedName: row.before });
                row.name = saved.name;
                row.status = 'saved';
            } catch (failure) {
                const rejected = failure?.status >= 400 && failure.status < 500 && failure.status !== 429;
                row.status = rejected ? 'blocked' : 'failed';
                row.error = message(failure, '暂时无法确认改名结果。');
            }
        }
    } finally {
        saving.value = false;
        emit('processed');
    }
}

defineExpose({ show });
</script>

<style scoped>
.batch-rename__settings { display: flex; flex-wrap: wrap; gap: 8px 12px; }
.batch-rename__settings label { display: grid; gap: 4px; }
.batch-rename__settings :is(input, select) {
    width: min(180px, 60vw); padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--el-bg-color); color: var(--el-text-color-primary);
}
.batch-rename__table { max-height: 48dvh; overflow: auto; }
.batch-rename__table table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.batch-rename__table :is(th, td) { padding: 8px; overflow-wrap: anywhere; text-align: start; border-bottom: 1px solid var(--office-line); }
.batch-rename__table th { position: sticky; top: 0; background: var(--el-bg-color); }
.batch-rename__table th:last-child { width: 27%; }
.batch-rename__table small { display: block; color: var(--office-muted); }
</style>
