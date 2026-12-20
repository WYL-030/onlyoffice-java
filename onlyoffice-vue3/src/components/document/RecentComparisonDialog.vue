<template>
    <ElDialog v-model="visible" title="最近比较" class="document-dialog" width="min(780px, calc(100% - 28px))"
        append-to-body align-center @close="cancelLoad">
        <div class="recent-comparison">
            <div v-if="fileScope" class="recent-comparison__scope">
                <span>仅查看涉及「{{ fileScope.name }}」的比较</span>
                <ElButton native-type="button" link @click="fileScope = null">取消文件限定</ElButton>
            </div>
            <div v-if="rows.length" class="recent-comparison__filters">
                <label>搜索最近比较 <input v-model.trim="query" type="search" placeholder="原稿或新版文件名" maxlength="180" /></label>
                <label><input v-model="resumeOnly" type="checkbox" />仅可续看</label>
                <label v-if="pinSupported"><input v-model="pinnedOnly" type="checkbox" />仅置顶</label>
                <span class="recent-comparison__state" role="status">显示 {{ matched.length }} / {{ rows.length }} 组</span>
            </div>
            <p v-if="loading" class="recent-comparison__state" role="status">正在读取最近的 Word 比较…</p>
            <div v-if="error" class="recent-comparison__error">
                <p class="document-dialog__error" role="alert">{{ error }}</p>
                <ElButton native-type="button" :disabled="busy" @click="load">重新读取</ElButton>
            </div>
            <p v-if="!loading && !error && !rows.length" class="recent-comparison__state" role="status">打开一次 Word 比较后，这里会显示记录。</p>
            <p v-else-if="!loading && !error && !matched.length" class="recent-comparison__state" role="status">没有符合当前筛选的比较记录。</p>
            <ul v-if="matched.length" class="recent-comparison__list" aria-label="最近的 Word 比较">
                <li v-for="row in matched" :key="row.key" class="recent-comparison__item">
                    <div class="recent-comparison__pair">
                        <div v-for="side in sides" :key="side.key" class="recent-comparison__file">
                            <div class="recent-comparison__version">
                                <span>{{ side.label }}</span>
                                <span :title="row[side.key + 'RevisionId']">{{ versionLabel(row[side.key + 'RevisionId']) }}</span>
                            </div>
                            <strong>{{ row[side.key + 'Name'] }}</strong>
                        </div>
                    </div>
                    <div class="recent-comparison__actions">
                        <time :datetime="new Date(row.openedAt).toISOString()">{{ formatDate(row.openedAt) }}</time>
                        <ElButton v-if="typeof row.pinned === 'boolean'" native-type="button" :disabled="busy" @click="changePin(row)">
                            {{ pinning === row.key ? '保存中…' : (row.pinned ? '取消置顶' : '置顶') }}
                        </ElButton>
                        <ElButton native-type="button" :disabled="busy" @click="remove(row)">
                            {{ removing === row.key ? '移除中…' : '移除记录' }}
                        </ElButton>
                        <ElButton native-type="button" type="primary" plain :disabled="busy" @click="open(row, false)">
                            打开比较
                        </ElButton>
                        <ElButton v-if="row.hasPosition" native-type="button" type="primary" :disabled="busy" @click="open(row, true)">
                            继续上次
                        </ElButton>
                    </div>
                </li>
            </ul>
        </div>
        <template #footer>
            <ElButton native-type="button" @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, post } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { loadRecentWordComparisons, recentWordComparisonsPath as path } from '@/utils/recentWordComparisons.js';

/** 从个人记录恢复有序文件与归档选择，实际 Word 快照仍由比较入口生成。@author WangYunL */
const emit = defineEmits(['open']);
const sides = [{ key: 'original', label: '原稿' }, { key: 'revised', label: '新版' }];
const visible = ref(false);
const rows = ref([]);
const query = ref('');
const resumeOnly = ref(false);
const pinnedOnly = ref(false);
const fileScope = shallowRef(null);
/** 名称检索可跨两侧匹配，文件行入口按 ID 限定，避免把同名文档的历史混入。@author WangYunL */
const matched = computed(() => {
    const words = query.value.toLocaleLowerCase().split(/\s+/u).filter(Boolean);
    const id = fileScope.value?.id;
    return rows.value.filter(row => {
        if (id && row.originalFileId !== id && row.revisedFileId !== id) return false;
        if (resumeOnly.value && !row.hasPosition) return false;
        if (pinnedOnly.value && !row.pinned) return false;
        const names = (row.originalName + ' ' + row.revisedName).toLocaleLowerCase();
        return words.every(word => names.includes(word));
    });
});
const error = ref('');
const loading = ref(false);
const removing = ref('');
const pinning = ref('');
const busy = computed(() => loading.value || Boolean(removing.value || pinning.value));
const pinSupported = computed(() => rows.value.some(row => typeof row.pinned === 'boolean'));
let pendingLoad;

function versionLabel(digest) {
    return digest ? '归档版 ' + digest.slice(0, 8) : '当前稿';
}

function cancelLoad() {
    pendingLoad?.abort();
}

/** 弹窗重开时重新获取名称和权限结果。@author WangYunL */
async function load() {
    cancelLoad();
    const operation = new AbortController();
    pendingLoad = operation;
    loading.value = true;
    error.value = '';
    try {
        const result = await loadRecentWordComparisons(operation.signal);
        if (!operation.signal.aborted) rows.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) {
            rows.value = [];
            error.value = message(failure, '无法读取最近比较，请重试。');
        }
    } finally {
        if (pendingLoad === operation) {
            pendingLoad = undefined;
            loading.value = false;
        }
    }
}

/** 移除只影响个人入口，核对状态与源文件沿用独立的存储。@author WangYunL */
async function remove(row) {
    if (busy.value) return;
    removing.value = row.key;
    error.value = '';
    try {
        await post(path + '/remove', { key: row.key });
        rows.value = rows.value.filter(item => item.key !== row.key);
        if (pendingLoad) void load();
    } catch (failure) {
        error.value = message(failure, '无法移除记录，请重试。');
    } finally {
        removing.value = '';
    }
}

/** 保存成功后读取服务端排序，取消置顶时也能正确反映最近记录的保留范围。@author WangYunL */
async function changePin(row) {
    if (busy.value || typeof row.pinned !== 'boolean') return;
    pinning.value = row.key;
    error.value = '';
    try {
        await post(path + '/pin', { key: row.key, pinned: !row.pinned });
        if (visible.value) await load();
    } catch (failure) {
        error.value = message(failure, '无法更新置顶，请重试。');
    } finally {
        pinning.value = '';
    }
}

function open(row, resumePosition) {
    const { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId } = row;
    visible.value = false;
    emit('open', {
        title: row.originalName + ' → ' + row.revisedName,
        source: { fileId: originalFileId },
        comparison: {
            originalFileId, originalRevisionId, revisedFileId, revisedRevisionId,
            originalName: originalRevisionId ? versionLabel(originalRevisionId) + ' · ' + row.originalName : row.originalName,
            revisedName: revisedRevisionId ? versionLabel(revisedRevisionId) + ' · ' + row.revisedName : row.revisedName,
            outputName: row.revisedName, resumePosition
        },
        mode: 'view', layout: 'full'
    });
}

function show(file) {
    fileScope.value = file?.id ? { id: file.id, name: file.name } : null;
    query.value = '';
    resumeOnly.value = false;
    pinnedOnly.value = false;
    rows.value = [];
    visible.value = true;
    void load();
}

onBeforeUnmount(cancelLoad);
defineExpose({ show });
</script>

<style scoped>
/* 长文件名按可用宽度换行，移动端顺排两侧并保留操作区。@author WangYunL */
.recent-comparison { max-height: 60dvh; overflow-y: auto; overscroll-behavior: contain; }
.recent-comparison__filters, .recent-comparison__scope { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; margin: 0 2px 10px; }
.recent-comparison__filters label { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
.recent-comparison__filters input[type=search] {
    width: min(180px, 100%); padding: 5px 7px; border: 1px solid var(--office-line); border-radius: 5px;
    background: var(--office-surface); color: inherit; font: inherit;
}
.recent-comparison__scope span { min-width: 0; overflow-wrap: anywhere; }
.recent-comparison__scope :deep(.el-button) { margin: 0; }
.recent-comparison__list { display: grid; gap: 10px; list-style: none; margin: 0; padding: 2px; }
.recent-comparison__item { padding: 12px; border: 1px solid var(--office-line); border-radius: var(--office-card-radius); }
.recent-comparison__pair { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px 16px; }
.recent-comparison__file { display: grid; gap: 4px; align-content: start; min-width: 0; overflow-wrap: anywhere; }
.recent-comparison__version, .recent-comparison__actions time, .recent-comparison__state { color: var(--office-muted); font-size: 12px; }
.recent-comparison__version { display: flex; flex-wrap: wrap; gap: 4px 8px; }
.recent-comparison__version span:first-child { color: var(--office-ink); }
.recent-comparison__actions, .recent-comparison__error { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.recent-comparison__actions { justify-content: flex-end; margin-top: 10px; }
.recent-comparison__actions time { margin-inline-end: auto; }
.recent-comparison__actions :deep(.el-button) { margin: 0; }
.recent-comparison__error { margin-bottom: 10px; }
.recent-comparison__error p { margin: 0; }
@media (max-width: 560px) {
    .recent-comparison__pair { grid-template-columns: minmax(0,1fr); }
}
</style>
