<template>
    <section class="workspace-content document-workspace share-workspace" aria-labelledby="document-shares-title">
        <WorkspacePageHeader heading-id="document-shares-title" title="文档分享" icon="share">
            <ElButton class="document-command" :loading="loading" @click="load"><WorkspaceIcon name="refresh" />刷新</ElButton>
        </WorkspacePageHeader>
        <div class="share-columns">
            <section class="workspace-panel share-panel" aria-labelledby="share-create-title">
                <div class="workspace-list-heading"><h2 id="share-create-title">创建限时链接</h2></div>
                <form class="share-form" @submit.prevent="create">
                    <label for="share-source">源文件</label>
                    <ElSelect id="share-source" v-model="sourceId" aria-label="源文件" placeholder="选择 Word、Excel、PowerPoint 或 PDF"
                        filterable popper-class="share-source-options" :disabled="busy" :loading="loading">
                        <ElOption v-for="file in availableSources" :key="file.id" :value="file.id" :label="file.name">
                            <span class="share-source-name">{{ file.name }}</span>
                        </ElOption>
                    </ElSelect>
                    <small v-if="selectedSource?.fileType === 'pdf'">支持最多 300 页的普通 PDF。加密、签名、交互表单、批注或图层会影响副本生成。</small>
                    <label for="share-duration">有效期</label>
                    <select id="share-duration" ref="durationInput" v-model.number="hours" :disabled="busy">
                        <option v-for="[value, label] in durationOptions" :key="value" :value="value">{{ label }}</option>
                        <option value="custom">指定到期时间</option>
                    </select>
                    <template v-if="hours === 'custom'">
                        <label for="share-expiration-time">到期时间</label>
                        <input id="share-expiration-time" ref="deadlineInput" v-model="customDeadline"
                            type="datetime-local" :disabled="busy" required>
                        <small>使用浏览器时区 {{ timeZone }}，最晚可设到 7 天后。</small>
                        <p v-if="customDeadline && !validDeadline" class="document-dialog__error" role="alert">请选择未来 7 天内的有效时间。</p>
                    </template>
                    <label for="share-watermark">水印文字</label>
                    <ElInput id="share-watermark" v-model="watermark" maxlength="32" :disabled="busy" />
                    <label class="share-checkbox"><input v-model="downloadAllowed" type="checkbox" :disabled="busy">允许下载水印 PDF</label>
                    <label class="share-checkbox"><input v-model="requireAccessCode" type="checkbox" :disabled="busy">需要访问口令</label>
                    <small>持有链接的人可查看创建时生成的 PDF。你可以随时撤销。</small>
                    <p v-if="formNotice" class="share-empty" role="status">{{ formNotice }}</p>
                    <p v-if="formError" class="document-dialog__error" role="alert">{{ formError }}</p>
                    <ElButton native-type="submit" type="primary" class="workspace-action" :loading="busy" :disabled="!canCreate">
                        <WorkspaceIcon v-if="!busy" name="link" />生成链接
                    </ElButton>
                </form>
                <div v-if="newLink" class="share-result" role="status">
                    <label for="share-new-link">分享链接</label>
                    <p v-if="newShare?.expiresAt" class="form-help">到期时间 {{ formatDate(newShare.expiresAt) }}</p>
                    <div class="share-result__link">
                        <ElInput id="share-new-link" ref="linkInput" :model-value="newLink" readonly />
                        <ElButton class="workspace-action" @click="copyLink"><WorkspaceIcon name="copy" />复制链接</ElButton>
                    </div>
                    <small>{{ copied ? '链接已复制。' : '链接只在创建后显示，请复制备用。' }}</small>
                    <template v-if="newAccessCode">
                        <label for="share-access-code">访问口令</label>
                        <div class="share-result__link">
                            <ElInput id="share-access-code" ref="codeInput" :model-value="newAccessCode" readonly />
                            <ElButton class="workspace-action" @click="copyAccessCode">复制口令</ElButton>
                        </div>
                        <small>{{ codeCopied ? '口令已复制。' : '请单独交付口令。二维码只包含分享链接。' }}</small>
                    </template>
                    <DocumentShareQrCode :link="newLink" />
                </div>
            </section>

            <section class="workspace-panel share-panel" aria-labelledby="shares-list-title">
                <div class="workspace-list-heading">
                    <h2 id="shares-list-title">我创建的分享</h2>
                    <span v-if="records.length" class="workspace-list-count" role="status">{{ matchingRecords.length }} / {{ records.length }} 条</span>
                </div>
                <div v-if="records.length" class="share-filters">
                    <ElInput v-model="query" clearable aria-label="搜索分享文件名" placeholder="搜索文件名" />
                    <select v-model="statusFilter" aria-label="分享状态">
                        <option value="">全部状态</option>
                        <option v-for="(label, key) in statusLabels" :key="key" :value="key">{{ label }}</option>
                    </select>
                </div>
                <div v-if="matchingRecords.length && !listError" class="share-batch">
                    <ElButton :disabled="!pageRevocable.length || !canTogglePage || operationBusy" @click="togglePage">
                        {{ pageSelected ? '取消本页选择' : '选中本页可撤销项' }}
                    </ElButton>
                    <span role="status">已选 {{ selectedRecords.length }} / {{ batchLimit }}</span>
                    <ElButton v-if="selectedRecords.length" link :disabled="operationBusy" @click="selected.clear()">清除选择</ElButton>
                    <ElButton type="danger" plain :disabled="!selectedRecords.length || operationBusy" @click="openBatch">批量撤销</ElButton>
                    <ElButton :disabled="loading" @click="exportRecords">导出分享清单 CSV</ElButton>
                </div>
                <p v-if="batchNotice" class="form-help" role="status">{{ batchNotice }}</p>
                <p v-if="listError" class="document-dialog__error" role="alert">{{ listError }}</p>
                <p v-else-if="loading && !records.length" role="status">正在读取分享…</p>
                <p v-else-if="!records.length" class="share-empty">还没有创建分享。</p>
                <p v-else-if="!matchingRecords.length" class="share-empty" role="status">没有匹配的分享记录。</p>
                <ul v-else class="share-list">
                    <li v-for="item in visibleRecords" :key="item.id">
                        <div class="share-record__select">
                            <input v-if="inLifetime(item)" type="checkbox" :checked="selected.has(item.id)"
                                :disabled="operationBusy || (selected.size >= batchLimit && !selected.has(item.id))"
                                :aria-label="`选择分享 ${item.name}（${formatDate(item.createdAt)}）`"
                                @change="toggleRecord(item.id, $event.target.checked)">
                        </div>
                        <div class="share-record">
                            <strong>{{ item.name }}</strong>
                            <div class="share-record__meta workspace-actions">
                                <ElTag size="small" :type="!inLifetime(item) ? 'info' : item.sourceInTrash ? 'warning' : 'success'">{{ statusLabels[statusKey(item)] }}</ElTag>
                                <span>{{ item.downloadAllowed ? '可下载水印 PDF' : '在线查看' }}</span>
                                <span v-if="item.accessCodeRequired">需要口令</span>
                                <span class="workspace-action share-expiry"><WorkspaceIcon name="timer" />到期时间 {{ formatDate(item.expiresAt) }}</span>
                            </div>
                        </div>
                        <div class="workspace-actions share-record__actions">
                            <ElButton v-if="availableSourceIds.has(item.fileId)" link type="primary" class="workspace-action" :disabled="busy"
                                :aria-label="`按 ${item.name} 的设置新建`" @click="reuseSettings(item)">按此设置新建</ElButton>
                            <ElButton v-if="inLifetime(item)" link type="danger" class="workspace-action" :loading="revoking === item.id" :disabled="operationBusy"
                                :aria-label="`撤销 ${item.name}`" @click="revoke(item)"><WorkspaceIcon name="close" />撤销</ElButton>
                        </div>
                    </li>
                </ul>
                <ElPagination v-if="!listError && matchingRecords.length > pageSize" v-model:current-page="page"
                    :page-size="pageSize" :total="matchingRecords.length" layout="prev, pager, next" :pager-count="5" />
            </section>
        </div>
        <ElDialog v-model="batchVisible" title="确认批量撤销分享" class="document-dialog"
            width="min(530px, calc(100% - 24px))" append-to-body destroy-on-close
            :close-on-click-modal="!batchRevoking" :close-on-press-escape="!batchRevoking" :show-close="!batchRevoking">
            <p>撤销以下 {{ pendingBatch.length }} 条分享后，持有链接的人将无法继续取件。</p>
            <ul class="share-batch__review">
                <li v-for="item in pendingBatch" :key="item.id">
                    <strong>{{ item.name }}</strong>
                    <span>创建于 {{ formatDate(item.createdAt) }} · 到期于 {{ formatDate(item.expiresAt) }}</span>
                </li>
            </ul>
            <p v-if="batchError" class="document-dialog__error" role="alert">{{ batchError }}</p>
            <template #footer>
                <ElButton :disabled="batchRevoking" @click="batchVisible = false">取消</ElButton>
                <ElButton type="danger" :loading="batchRevoking" @click="revokeBatch">确认撤销所选链接</ElButton>
            </template>
        </ElDialog>
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ElButton, ElDialog, ElInput, ElMessageBox, ElOption, ElPagination, ElSelect, ElTag } from 'element-plus';
import { encode, message, post, request } from '@/api/http.js';
import { formatDate } from '@/utils/format.js';
import { encodeComparisonCsv, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import DocumentShareQrCode from '@/components/document/DocumentShareQrCode.vue';
import '@/assets/styles/documents.css';

/** 链接管理员只能操作本人创建的记录，凭证只保存到当前页面状态。@author WangYunL */
defineOptions({ name: 'WorkspaceDocumentShares' });
const props = defineProps({ pending: { type: Array, default: () => [] } });
const route = useRoute();
const sources = ref([]);
const records = ref([]);
const sourceId = ref('');
const hours = ref(24);
const customDeadline = ref('');
const watermark = ref('仅供阅览');
const downloadAllowed = ref(false);
const requireAccessCode = ref(false);
const loading = ref(false);
const busy = ref(false);
const revoking = ref('');
const batchRevoking = ref(false);
const batchVisible = ref(false);
const pendingBatch = ref([]);
const selected = ref(new Set());
const batchError = ref('');
const batchNotice = ref('');
const operationBusy = computed(() => Boolean(revoking.value || batchRevoking.value || batchVisible.value));
const listError = ref('');
const formError = ref('');
const formNotice = ref('');
const newLink = ref('');
const newAccessCode = ref('');
const newShare = ref(null);
const copied = ref(false);
const codeCopied = ref(false);
const linkInput = ref(null);
const codeInput = ref(null);
const durationInput = ref(null);
const deadlineInput = ref(null);
const clock = ref(Date.now());
const query = ref('');
const statusFilter = ref('');
const page = ref(1);
const pageSize = 10;
const batchLimit = 20;
const durationOptions = [[1, '1 小时'], [24, '24 小时'], [168, '7 天']];
const hourMillis = 3600000;
const maximumLifetime = 168 * hourMillis;
const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone;
const statusLabels = { active: '有效', paused: '回收站中，已暂停', expired: '已到期', revoked: '已撤销' };
let listRequest;
let interval;
let disposed = false;

const availableSources = computed(() => sources.value.filter(file => !props.pending.includes(file.id)));
const availableSourceIds = computed(() => new Set(availableSources.value.map(file => file.id)));
const selectedSource = computed(() => availableSources.value.find(file => file.id === sourceId.value));
const deadlineMillis = computed(() => {
    const date = new Date(customDeadline.value);
    const milliseconds = date.getTime();
    return Number.isFinite(milliseconds) && localDateTime(date) === customDeadline.value ? milliseconds : NaN;
});
const validDeadline = computed(() => deadlineInRange(clock.value));
const canCreate = computed(() => Boolean(watermark.value.trim() && availableSourceIds.value.has(sourceId.value)
    && (hours.value !== 'custom' || validDeadline.value)));
/** 筛选和标签使用同一状态判定，倒计时刷新后同步调整页数。@author WangYunL */
const matchingRecords = computed(() => {
    const word = query.value.trim().toLowerCase();
    return records.value.filter(item => item.name.toLowerCase().includes(word)
        && (!statusFilter.value || statusKey(item) === statusFilter.value));
});
const visibleRecords = computed(() => matchingRecords.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const revocableRecords = computed(() => matchingRecords.value.filter(inLifetime));
const selectedRecords = computed(() => revocableRecords.value.filter(item => selected.value.has(item.id)));
const pageRevocable = computed(() => visibleRecords.value.filter(inLifetime));
const pageMissing = computed(() => pageRevocable.value.filter(item => !selected.value.has(item.id)));
const pageSelected = computed(() => pageRevocable.value.length > 0 && !pageMissing.value.length);
const canTogglePage = computed(() => pageSelected.value || selected.value.size + pageMissing.value.length <= batchLimit);
watch(revocableRecords, items => {
    const allowed = new Set(items.map(item => item.id));
    const remaining = [...selected.value].filter(id => allowed.has(id));
    if (remaining.length !== selected.value.size) selected.value = new Set(remaining);
});
watch([query, statusFilter], () => { page.value = 1; });
watch(() => route.query.source, selectRouteSource);
watch(() => matchingRecords.value.length, total => {
    page.value = Math.min(page.value, Math.max(1, Math.ceil(total / pageSize)));
});

let lastRouteSource = '';

/** 接收文件库带入的源文件 ID，刷新清单时保留用户后续手动选择。@author WangYunL */
function selectRouteSource() {
    const id = route.query.source;
    if (typeof id !== 'string') {
        lastRouteSource = '';
    } else if (lastRouteSource !== id && availableSourceIds.value.has(id)) {
        sourceId.value = id;
        lastRouteSource = id;
    }
}

async function load() {
    listRequest?.abort();
    const controller = new AbortController();
    listRequest = controller;
    loading.value = true;
    listError.value = '';
    try {
        const [current, candidates] = await Promise.all([
            request('document-shares', { signal: controller.signal }),
            request('document-shares/sources', { signal: controller.signal })
        ]);
        if (controller.signal.aborted) return;
        records.value = current;
        if (newShare.value && current.some(item => item.id === newShare.value.id && item.revokedAt)) clearNewLink();
        sources.value = candidates;
        clock.value = Date.now();
        selectRouteSource();
    } catch (failure) {
        if (!controller.signal.aborted) listError.value = message(failure, '暂时无法读取分享，请刷新后重试。');
    } finally {
        if (!controller.signal.aborted) loading.value = false;
    }
}

function statusKey(item) {
    if (item.revokedAt) return 'revoked';
    if (!inLifetime(item)) return 'expired';
    return item.sourceInTrash ? 'paused' : 'active';
}

/** 仍在有效期的暂停链接允许主动撤销。@author WangYunL */
function inLifetime(item) {
    return !item.revokedAt && Date.parse(item.expiresAt) > clock.value;
}

/** 以本地日期组件回读表单，拒绝夏令时跳过导致的自动时间归一化。@author WangYunL */
function localDateTime(date) {
    const pad = value => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function deadlineInRange(now) {
    return deadlineMillis.value > now && deadlineMillis.value <= now + maximumLifetime;
}

/** 只带入新表单设置，确认生成后才创建独立链接。@author WangYunL */
async function reuseSettings(item) {
    if (busy.value || !availableSourceIds.value.has(item.fileId)) return;
    sourceId.value = item.fileId;
    watermark.value = item.watermark;
    downloadAllowed.value = item.downloadAllowed;
    requireAccessCode.value = Boolean(item.accessCodeRequired);
    const end = Date.parse(item.expiresAt);
    const duration = (end - Date.parse(item.createdAt)) / hourMillis;
    hours.value = durationOptions.some(([value]) => value === duration) ? duration : 'custom';
    customDeadline.value = hours.value === 'custom' && end > Date.now() ? localDateTime(new Date(end)) : '';
    formError.value = '';
    formNotice.value = '已带入分享设置，确认有效期和权限后可生成新链接。';
    await nextTick();
    (hours.value === 'custom' ? deadlineInput.value : durationInput.value)?.focus();
}

async function create() {
    if (busy.value || !canCreate.value) return;
    if (hours.value === 'custom' && !deadlineInRange(Date.now())) {
        clock.value = Date.now();
        return;
    }
    busy.value = true;
    formError.value = '';
    formNotice.value = '';
    try {
        const lifetime = hours.value === 'custom' ? { expiresAt: new Date(deadlineMillis.value).toISOString() } : { expiresInHours: hours.value };
        const source = selectedSource.value;
        const version = source?.fileType === 'pdf' ? { sourceUpdatedAt: source.updatedAt } : {};
        const result = await post('document-shares', { fileId: sourceId.value, ...lifetime,
            ...version, watermark: watermark.value, downloadAllowed: downloadAllowed.value,
            ...(requireAccessCode.value ? { requireAccessCode: true } : {}) });
        if (disposed) return;
        const address = new URL('./share.html', document.baseURI);
        address.hash = result.token;
        newLink.value = address.href;
        newAccessCode.value = result.accessCode || '';
        newShare.value = result.share || null;
        copied.value = false;
        codeCopied.value = false;
        void load();
    } catch (failure) {
        if (!disposed) formError.value = message(failure, '暂时无法生成分享，请重试。');
    } finally {
        busy.value = false;
    }
}

/** 与复制链接分开操作，链接和二维码不会自动携带口令。@author WangYunL */
async function copyAccessCode() {
    const code = newAccessCode.value;
    try {
        await navigator.clipboard.writeText(code);
        if (newAccessCode.value === code) codeCopied.value = true;
    } catch {
        codeInput.value?.select();
    }
}

async function copyLink() {
    const link = newLink.value;
    try {
        await navigator.clipboard.writeText(link);
        if (newLink.value === link) copied.value = true;
    } catch {
        linkInput.value?.select();
    }
}

/** 撤销或过期后，清除当前页的可交付链接以及对应二维码。@author WangYunL */
function clearNewLink() {
    newLink.value = '';
    newAccessCode.value = '';
    newShare.value = null;
    copied.value = false;
    codeCopied.value = false;
}

/** 撤销后服务端立即停止取件，列表刷新显示真实状态。@author WangYunL */
async function revoke(item) {
    if (operationBusy.value) return;
    const confirm = await ElMessageBox.confirm('撤销后，持有该链接的人将无法继续取件。', '撤销分享', {
        confirmButtonText: '撤销链接', cancelButtonText: '取消', type: 'warning'
    }).then(() => true, () => false);
    if (!confirm || disposed || operationBusy.value) return;
    revoking.value = item.id;
    try {
        await post(`document-shares/${encode(item.id)}/revoke`, {});
        if (newShare.value?.id === item.id) clearNewLink();
        if (!disposed) await load();
    } catch (failure) {
        if (!disposed) listError.value = message(failure, '撤销未完成，请重试。');
    } finally {
        revoking.value = '';
    }
}

function toggleRecord(id, enabled) {
    if (enabled && selected.value.size < batchLimit) selected.value.add(id);
    if (!enabled) selected.value.delete(id);
}

/** 选择在当前筛选结果内跨页保留，一键勾选只作用于本页。@author WangYunL */
function togglePage() {
    if (!canTogglePage.value) return;
    const enabled = !pageSelected.value;
    for (const item of pageRevocable.value) toggleRecord(item.id, enabled);
}

function openBatch() {
    pendingBatch.value = [...selectedRecords.value];
    batchError.value = '';
    batchVisible.value = true;
}

async function revokeBatch() {
    if (batchRevoking.value || revoking.value || !pendingBatch.value.length) return;
    const ids = pendingBatch.value.map(item => item.id);
    batchRevoking.value = true;
    batchError.value = '';
    batchNotice.value = '';
    try {
        await post('document-shares/revoke-batch', { ids });
        if (ids.includes(newShare.value?.id)) clearNewLink();
        for (const id of ids) selected.value.delete(id);
        batchVisible.value = false;
        batchNotice.value = `已撤销 ${ids.length} 条分享链接。`;
        if (!disposed) await load();
    } catch (failure) {
        if (!disposed) batchError.value = message(failure, '批量撤销未完成，请重试。');
    } finally {
        batchRevoking.value = false;
    }
}

/** CSV 仅导出当前筛选的管理字段，不读取页面上的链接和访问口令。@author WangYunL */
function exportRecords() {
    const heading = ['文件名', '分享状态', '下载权限', '访问口令要求', '创建时间（UTC）', '到期时间（UTC）', '撤销时间（UTC）'];
    const rows = matchingRecords.value.map(item => [item.name, statusLabels[statusKey(item)], item.downloadAllowed ? '允许' : '不允许',
        item.accessCodeRequired ? '需要' : '无需', item.createdAt, item.expiresAt, item.revokedAt]);
    const csv = encodeComparisonCsv([heading, ...rows]);
    downloadComparisonBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), '文档分享清单.csv');
}

onMounted(() => {
    void load();
    interval = window.setInterval(() => { clock.value = Date.now(); }, 30000);
});
watch(clock, () => {
    if (newShare.value?.expiresAt && !inLifetime(newShare.value)) clearNewLink();
});
onBeforeUnmount(() => {
    disposed = true;
    listRequest?.abort();
    window.clearInterval(interval);
});
</script>

<style scoped>
/* 内容区不足时表单和记录顺序排列，状态和到期时间可在行内换行。@author WangYunL */
.share-columns { display: grid; grid-template-columns: minmax(270px, 370px) minmax(0, 1fr); gap: 16px; align-items: start; }
.share-panel .workspace-list-heading { margin-bottom: 12px; }
.share-form { display: grid; gap: 8px; }
.share-form label, .share-result label { font-weight: 600; }
.share-form small, .share-result small, .share-record__meta, .share-empty { color: var(--office-muted); }
.share-form :is(select, input[type='datetime-local']), .share-filters select { box-sizing: border-box; width: 100%; min-height: 36px; padding: 5px 8px; border: 1px solid var(--office-line); border-radius: 6px; background: var(--office-surface); color: var(--office-ink); }
.share-checkbox { display: flex; align-items: center; gap: 8px; margin-top: 4px; }
.share-result { display: grid; gap: 6px; margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--office-line); }
.share-result__link { display: flex; flex-wrap: wrap; gap: 6px; }
.share-result :deep(.el-input) { flex: 1 1 180px; min-width: 0; }
.share-list { list-style: none; padding: 0; margin: 0; }
.share-filters { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.share-filters > :first-child { flex: 1 1 150px; }
.share-filters > :last-child { flex: 0 1 165px; }
.share-list li { display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 10px 0; }
.share-list li + li { border-top: 1px solid var(--office-line); }
.share-record { display: grid; flex: 1 1 auto; min-width: 0; gap: 5px; overflow-wrap: anywhere; }
.share-record__select { flex: 0 0 18px; align-self: flex-start; }
.share-batch { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.share-batch :deep(.el-button + .el-button) { margin-inline-start: 0; }
.share-batch__review { max-height: 38dvh; overflow-y: auto; padding-inline-start: 20px; }
.share-batch__review li { padding-block: 4px; overflow-wrap: anywhere; }
.share-batch__review span { display: block; color: var(--office-muted); }
.share-record__meta { font-size: 12px; }
.share-record__actions { flex-wrap: wrap; justify-content: flex-end; }
.share-record__actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
.share-expiry { display: inline-flex; align-items: center; gap: 4px; }
:global(.share-source-options .el-select-dropdown__item) { height: auto; white-space: normal; line-height: 1.45; padding-block: 6px; }
.share-source-name { display: block; overflow-wrap: anywhere; }
@container workspace-page (max-width: 720px) { .share-columns { grid-template-columns: minmax(0, 1fr); } }
</style>
