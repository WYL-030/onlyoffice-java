<template>
    <ElDialog v-model="visible" title="按目录分组" class="document-dialog chapter-split-dialog" width="min(650px, calc(100% - 24px))"
        append-to-body destroy-on-close>
        <div v-if="source" class="chapter-split">
            <div class="chapter-split__source">
                <strong>{{ source.file.name }}</strong>
                <span>本组页码 {{ source.range }}</span>
            </div>
            <template v-if="pages.length">
                <label class="chapter-split__level">分组层级
                    <select v-model.number="depth">
                        <option v-for="level in levels" :key="level" :value="level">第 {{ level + 1 }} 级</option>
                    </select>
                </label>
                <p class="chapter-split__muted">所选层级及上级书签作为分界，保留本组既有页序。拆分包可使用下列章节名。</p>
                <div class="chapter-split__summary" role="status">{{ plan.length }} 组 · {{ pages.length }} 页</div>
                <ol class="chapter-split__plan" aria-label="目录分组预览">
                    <li v-for="(part, index) in plan" :key="index">
                        <strong>{{ part.title }}</strong>
                        <span>源页 {{ part.range }} · {{ part.count }} 页</span>
                    </li>
                </ol>
            </template>
            <p v-if="issue" class="document-dialog__error" role="alert">{{ issue }}</p>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">取消</ElButton>
                <ElButton type="primary" :disabled="!!issue" @click="apply">应用分组</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onDeactivated, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { expandPdfPageRanges, pdfPageRangeLimit, splitPdfPagesByChapters } from '@/utils/pdfPageRanges.js';

/** 应用前列出章节分界和范围，取消时完全保留页面组。@author WangYunL */
const emit = defineEmits(['apply']);
const visible = ref(false);
const source = shallowRef(null);
const levels = ref([]);
const depth = ref(0);
const pages = shallowRef([]);
const availableGroups = ref(0);
const plan = computed(() => splitPdfPagesByChapters(source.value?.chapters || [], pages.value, depth.value));
const issue = computed(() => {
    if (!pages.value.length) return '请先将本组页码调整到有效范围和剩余页数额度内。';
    if (plan.value.length < 2) return '当前范围只能形成一个分组，可调整层级或页码范围。';
    if (plan.value.length > availableGroups.value) return `本组最多可拆成 ${availableGroups.value} 组，请选更浅的层级或移除其他组。`;
    if (plan.value.some(part => part.range.length > pdfPageRangeLimit)) return '分组的页码清单过长，请先调整页码范围。';
    return '';
});

function show(row, check, availablePages, groups) {
    source.value = { key: row.key, range: row.range, revision: row.revision, file: row.file, chapters: row.chapters };
    levels.value = [...new Set(row.chapters.map(chapter => chapter.depth))].sort((left, right) => left - right);
    depth.value = levels.value[0] ?? 0;
    availableGroups.value = groups;
    pages.value = check.ordered && check.count <= availablePages ? expandPdfPageRanges(check.ordered) : [];
    visible.value = true;
}

function apply() {
    if (issue.value) return;
    emit('apply', { source: source.value, groups: plan.value });
    visible.value = false;
}

onDeactivated(() => { visible.value = false; });
defineExpose({ show });
</script>

<style scoped>
/* 文件名、范围和章节名可换行，长目录滚动查看。@author WangYunL */
.chapter-split__source { display: grid; gap: 3px; overflow-wrap: anywhere; }
.chapter-split__source span, .chapter-split__muted, .chapter-split__plan span { color: var(--office-muted); font-size: 13px; }
.chapter-split__level { display: inline-flex; align-items: center; gap: 7px; margin-top: 12px; }
.chapter-split__level select { padding: 4px 10px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.chapter-split__summary { font-size: 13px; font-weight: 600; }
.chapter-split__plan { max-height: 40vh; overflow: auto; margin: 8px 0 0; padding: 0 8px 0 26px; list-style: decimal; border: 1px solid var(--office-line); border-radius: 8px; }
.chapter-split__plan li { padding: 6px 2px; overflow-wrap: anywhere; }
.chapter-split__plan li + li { border-top: 1px solid var(--office-line); }
.chapter-split__plan span { display: block; }
@media (max-width: 600px) {
    :global(.chapter-split-dialog.el-dialog) { margin-block: 12px; }
    .chapter-split__plan { max-height: min(35vh, 220px); }
}
</style>
