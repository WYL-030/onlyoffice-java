<template>
    <ElDialog v-model="visible" title="提取幻灯片" class="document-dialog" width="min(840px, calc(100% - 24px))"
        append-to-body destroy-on-close top="6vh" @close="cancel">
        <div v-if="file" class="slide-pick">
            <strong>{{ file.name }}</strong>
            <p v-if="loading" role="status">正在读取幻灯片…</p>
            <p v-if="error || invalid" role="alert" class="document-dialog__error">{{ error || invalid }}</p>
            <template v-if="pages.length">
                <div class="slide-pick__bar">
                    <ElInput v-model="range" :disabled="saving" :maxlength="pdfPageRangeLimit" aria-label="提取页序"
                        placeholder="按页码排列，例如 3,1,5-7" @keydown.enter.prevent="applyRange" />
                    <ElButton :disabled="!range || saving" @click="applyRange">按页码选择</ElButton>
                    <ElButton link :disabled="saving" @click="chooseVisible">选中可见页</ElButton>
                    <ElButton link :disabled="saving || !order.length" @click="replace([])">清空选择</ElButton>
                </div>
                <div class="slide-pick__columns">
                    <section>
                        <h3>原稿 · {{ pages.length }} 张</h3>
                        <ElInput v-model="query" clearable placeholder="搜索标题或页码" aria-label="搜索标题或页码" />
                        <ul aria-label="原稿页列表">
                            <li v-for="page in matched" :key="page.number">
                                <label>
                                    <input type="checkbox" :aria-label="'选择第 ' + page.number + ' 张'" :disabled="saving"
                                        :checked="order.includes(page.number)" @change="toggle(page.number)">
                                    <span>{{ page.number }} · {{ page.title || '无标题' }}</span>
                                    <small v-if="page.hidden">隐藏</small>
                                </label>
                            </li>
                            <li v-if="!matched.length">没有匹配页</li>
                        </ul>
                    </section>
                    <section>
                        <h3>副本顺序 · 已选 {{ order.length }} 张</h3>
                        <p class="form-help">按勾选先后排列，可上下移动。</p>
                        <ol aria-label="副本页序">
                            <li v-for="(number, index) in order" :key="number">
                                <span>原第 {{ number }} 张 · {{ pages[number - 1].title || '无标题' }}</span>
                                <button :disabled="saving || !index" :aria-label="'上移原第 ' + number + ' 张'" @click="move(index, -1)">↑</button>
                                <button :disabled="saving || index === order.length - 1" :aria-label="'下移原第 ' + number + ' 张'" @click="move(index, 1)">↓</button>
                                <button :disabled="saving" :aria-label="'移除原第 ' + number + ' 张'" @click="toggle(number)">×</button>
                            </li>
                            <li v-if="!order.length">请勾选原稿页，或输入页码。</li>
                        </ol>
                    </section>
                </div>
                <label><input v-model="keepNotes" type="checkbox" :disabled="saving" @change="notice = ''"> 保留所选页的演讲者备注</label>
                <p v-if="hidden" role="status">所选页中有 {{ hidden }} 张隐藏页，副本会保留其内容与隐藏状态。</p>
                <p class="form-help">副本保留可编辑对象，移除未选页和指向它们的跳转，重置原放映范围、节和自定义放映。共享母版、嵌入对象与外部链接仍可能包含其他信息。</p>
            </template>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">{{ saving ? '取消下载' : '关闭' }}</ElButton>
                <ElButton v-if="stale || (!loading && !pages.length)" @click="show(file)">重新读取</ElButton>
                <ElButton type="primary" :loading="saving" :disabled="!order.length || stale || !!range.trim()" @click="download">
                    下载选页副本 PPTX
                </ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { loadPresentationInspectionReport } from '@/utils/presentationInspection.js';
import { expandPdfPageRanges, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 按用户确认的源页号顺序生成独立副本。@author WangYunL 2026-12-20 */
const file = shallowRef(null);
const pages = shallowRef([]);
const order = ref([]);
const visible = ref(false);
const revision = ref('');
const range = ref('');
const query = ref('');
const keepNotes = ref(false);
const loading = ref(false);
const saving = ref(false);
const stale = ref(false);
const error = ref('');
const invalid = ref('');
const notice = ref('');
let task;
const matched = computed(() => {
    const text = query.value.trim().toLowerCase();
    return pages.value.filter(page => String(page.number) === text || (page.title || '').toLowerCase().includes(text));
});
const hidden = computed(() => order.value.filter(number => pages.value[number - 1]?.hidden).length);
watch(range, () => { invalid.value = notice.value = ''; });

/**
 * 放弃旧文件请求，防止迟到结果覆盖新选择。
 * @returns {void} 终止加载或下载。
 * @author WangYunL 2026-12-20
 */
function cancel() {
    task?.abort();
    loading.value = saving.value = false;
}

/**
 * 更新待交付顺序并清除未应用的页码输入。
 * @param {number[]} numbers 物理页号列表。
 * @returns {void} 更新清单。
 * @author WangYunL 2026-12-20
 */
function replace(numbers) {
    order.value = numbers;
    range.value = invalid.value = notice.value = '';
}

/**
 * 使用当前文件的全部非隐藏页，顺序遵循原稿。
 * @returns {void} 替换选择。
 * @author WangYunL 2026-12-20
 */
function chooseVisible() {
    replace(pages.value.filter(page => !page.hidden).map(page => page.number));
}

/**
 * 读取实际标题与版本，默认不选页、不带备注。
 * @param {object} source 文件库中的 PPTX。
 * @returns {Promise<void>} 展示可选择的原稿列表。
 * @author WangYunL 2026-12-20
 */
async function show(source) {
    cancel();
    file.value = source;
    pages.value = [];
    replace([]);
    stale.value = keepNotes.value = false;
    error.value = revision.value = query.value = '';
    visible.value = loading.value = true;
    const current = new AbortController();
    task = current;
    try {
        const data = await loadPresentationInspectionReport(source.id, current.signal);
        current.signal.throwIfAborted();
        revision.value = data.revision;
        pages.value = data.pages;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法读取幻灯片。');
    } finally {
        if (current === task) loading.value = false;
    }
}

/**
 * 按逗号、区间及倒序页段替换选择，重复页保持原清单并提示。
 * @returns {void} 校验页序并回填。
 * @author WangYunL 2026-12-20
 */
function applyRange() {
    if (saving.value) return;
    const result = readPdfPageRanges(range.value, pages.value.length);
    if (result.error) {
        invalid.value = result.error;
        return;
    }
    const numbers = expandPdfPageRanges(result.ordered);
    if (numbers.length !== new Set(numbers).size) {
        invalid.value = '每张幻灯片只能选择一次，请检查重叠页段。';
        return;
    }
    replace(numbers);
}

/**
 * 已选页从队列移除，其余追加到末尾。
 * @param {number} number 原始页号。
 * @returns {void} 更新选择。
 * @author WangYunL 2026-12-20
 */
function toggle(number) {
    replace(order.value.includes(number) ? order.value.filter(n => n !== number) : [...order.value, number]);
}

/**
 * 调整相邻两页的交付顺序。
 * @param {number} index 当前清单位置。
 * @param {number} step 移动方向。
 * @returns {void} 更新副本顺序。
 * @author WangYunL 2026-12-20
 */
function move(index, step) {
    const next = [...order.value];
    next.splice(index + step, 0, ...next.splice(index, 1));
    replace(next);
}

/**
 * 提交快照版本及物理页序，版本冲突后必须重新读取原稿。
 * @returns {Promise<void>} 下载独立的 PPTX。
 * @author WangYunL 2026-12-20
 */
async function download() {
    if (stale.value || saving.value || !order.value.length || range.value.trim()) return;
    const current = new AbortController();
    task = current;
    saving.value = true;
    error.value = notice.value = '';
    try {
        const json = { revision: revision.value, pages: [...order.value], keepNotes: keepNotes.value };
        await downloadAttachment('onlyoffice/conversion/' + encode(file.value.id) + '/presentation-extract',
            '选页副本.pptx', current.signal, { method: 'POST', json });
        if (!current.signal.aborted) notice.value = '已发起下载，原文件保持不变。';
    } catch (failure) {
        if (current.signal.aborted) return;
        stale.value = failure?.status === 409;
        error.value = message(failure, '无法提取幻灯片，请重试。');
    } finally {
        if (current === task) saving.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 页序与候选并排核对，窄屏按操作顺序上下排列。@author WangYunL 2026-12-20 */
.slide-pick { display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; overflow-wrap: anywhere; }
.slide-pick :is(h3, p) { margin: 0; }
.slide-pick h3 { font-size: 15px; }
.slide-pick__bar { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
.slide-pick__bar .el-input { flex: 1 1 200px; }
.slide-pick__bar :deep(.el-button) { margin: 0; }
.slide-pick__columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.slide-pick section { display: grid; grid-template-columns: minmax(0, 1fr); grid-template-rows: auto 36px 1fr; gap: 10px; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.slide-pick section p { align-self: center; }
.slide-pick :is(ol, ul) { list-style: none; padding: 0; margin: 0; overflow: auto; max-height: min(34dvh, 350px); }
.slide-pick li, .slide-pick li label { display: flex; gap: 6px; align-items: center; }
.slide-pick li { min-height: 42px; padding: 5px 0; }
.slide-pick li + li { border-top: 1px solid var(--office-line); }
.slide-pick li label { cursor: pointer; width: 100%; }
.slide-pick li span { flex: 1; }
.slide-pick small { color: var(--office-muted); }
.slide-pick li button { width: 28px; height: 28px; border: 1px solid var(--office-line); background: var(--office-surface); border-radius: 5px; color: inherit; }
.slide-pick li button:disabled { opacity: .4; }
@media (max-width: 700px) { .slide-pick__columns { grid-template-columns: minmax(0, 1fr); } }
</style>
