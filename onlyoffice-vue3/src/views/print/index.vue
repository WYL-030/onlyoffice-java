<template>
<section class="workspace-content report-page" aria-labelledby="print-page-title">
    <WorkspacePageHeader heading-id="print-page-title" title="报告打印" icon="printer" description="打印复核通过的报告，完成后登记结果。">
        <el-button type="primary" :disabled="!selected.length" @click="startSelected">
            <WorkspaceIcon name="printer" />批量打印 ({{ selected.length }})
        </el-button>
    </WorkspacePageHeader>

    <section class="art-card-sm report-card" aria-labelledby="print-list-title" :aria-busy="loading">
        <header class="report-card__toolbar workspace-list-bar">
            <div class="workspace-list-heading">
                <h2 id="print-list-title">可打印报告</h2>
                <span v-if="!loading && !error" class="workspace-list-count">{{ filtered.length }} 份</span>
            </div>
            <div class="report-toolbar__actions workspace-actions">
                <label class="report-filter">打印状态
                    <select v-model="filter"><option value="">全部</option><option value="unprinted">未打印</option><option value="printed">已打印</option></select>
                </label>
                <el-button class="workspace-action" :loading="loading" @click="load"><WorkspaceIcon v-if="!loading" name="refresh" />刷新</el-button>
            </div>
        </header>
        <div v-if="error" class="report-card__notice"><el-alert :title="error" type="error" :closable="false" show-icon /></div>
        <div v-if="!filtered.length && !error" class="report-card__empty" role="status">
            <WorkspaceIcon name="printer" />
            <span>{{ loading ? '正在读取报告…' : '没有符合条件的报告。' }}</span>
        </div>
        <div v-if="filtered.length" class="report-table-scroll" role="region" aria-label="可打印报告" tabindex="0">
            <table class="report-table report-table--print">
                <thead>
                    <tr><th scope="col" class="report-select-cell">选择</th><th scope="col">报告</th><th scope="col" class="report-desktop-column">打印状态</th><th scope="col" class="report-desktop-column">最近登记</th><th scope="col" class="report-action-cell">操作</th></tr>
                </thead>
                <tbody>
                    <tr v-for="row in filtered" :key="row.id">
                        <td class="report-select-cell"><input v-model="selected" type="checkbox" :value="row.id" :aria-label="'选择 ' + row.title" :disabled="selected.length >= maximumSelection && !selected.includes(row.id)"></td>
                        <td class="report-name-cell">
                            <span class="report-record-name">{{ row.title }}</span>
                            <div class="report-mobile-meta">
                                <el-tag :type="row.printStatus === 'printed' ? 'success' : 'info'" effect="light" size="small">{{ row.printStatus === 'printed' ? '已打印' : '未打印' }}</el-tag>
                                <span v-if="row.printTime">{{ formatDate(row.printTime) }}</span>
                                <span v-if="row.printOperator">{{ row.printOperator }}</span>
                            </div>
                        </td>
                        <td class="report-desktop-column"><el-tag :type="row.printStatus === 'printed' ? 'success' : 'info'" effect="light" size="small">{{ row.printStatus === 'printed' ? '已打印' : '未打印' }}</el-tag></td>
                        <td class="report-desktop-column report-record-date">{{ formatDate(row.printTime) }}<span v-if="row.printOperator" class="report-record-detail">{{ row.printOperator }}</span></td>
                        <td class="report-action-cell">
                            <div class="report-row-actions">
                                <el-button link type="primary" class="workspace-action" @click="preview(row)"><WorkspaceIcon name="eye" />查看</el-button>
                                <el-button link type="primary" class="workspace-action" @click="start([row])"><WorkspaceIcon name="printer" />打印</el-button>
                            </div>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
    </section>
    <dialog ref="dialog" class="workspace-dialog report-dialog" aria-labelledby="print-dialog-title" @cancel="busy && $event.preventDefault()">
        <section class="dialog-content">
            <header class="dialog-header"><h2 id="print-dialog-title">打印报告</h2><el-button :disabled="busy" @click="exit">关闭</el-button></header>
            <template v-if="current">
                <div class="report-print-current">
                    <div class="report-print-current__title">
                        <h3>{{ current.title }}</h3>
                        <el-tag type="info" effect="plain" size="small">第 {{ index + 1 }} 份 / 共 {{ queue.length }} 份</el-tag>
                    </div>
                    <p class="form-help">在 PDF 页面使用浏览器的打印命令。核实纸张已输出后，再确认登记。</p>
                    <div class="report-toolbar__actions">
                        <el-button :disabled="busy" @click="openPdf"><WorkspaceIcon name="pdf" />打开打印 PDF</el-button>
                        <a v-if="current.pdfUrl && !current.opened" class="report-inline-link" :href="current.pdfUrl" rel="noopener" target="_blank" @click="current.opened = true">在新页打开 PDF</a>
                        <el-button type="primary" :disabled="busy || !current.opened" @click="confirmPrint">确认已打印</el-button>
                        <el-button :disabled="busy" @click="advance('已跳过')">跳过本份</el-button>
                    </div>
                    <el-alert v-if="current.error" :title="current.error" type="error" :closable="false" show-icon />
                </div>
            </template>
            <h3 v-else>本次处理完成</h3>
            <ul class="revision-list report-print-queue">
                <li v-for="row in queue" :key="row.id">
                    <strong>{{ row.title }}</strong>
                    <el-tag :type="row.result === '已登记打印' ? 'success' : 'info'" effect="light" size="small">{{ row.result }}</el-tag>
                </li>
            </ul>
        </section>
    </dialog>
</section>
</template>

<script>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { encode, message, post, request } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import { formatDate } from '@/utils/format.js';
import '@/assets/styles/reports.css';

const maximumSelection = 20;

/** 正式打印逐份绑定复核版本，由操作人核实打印完成后才登记。@author WangYunL */
export default {
    name: "ReportPrintView",
    components: { WorkspaceIcon, WorkspacePageHeader },
    emits: ['notice'],
    setup(_, { emit }) {
        const records = ref([]);
        const loading = ref(false);
        const error = ref('');
        const selected = ref([]);
        const filter = ref('');
        const dialog = ref(null);
        const queue = ref([]);
        const index = ref(0);
        const busy = ref(false);
        const current = computed(() => queue.value[index.value]);
        const filtered = computed(() => records.value.filter((row) => !filter.value || (row.printStatus || 'unprinted') === filter.value));

        async function load() {
            loading.value = true;
            error.value = '';
            try {
                records.value = await request('reports/print');
                selected.value = selected.value.filter((id) => records.value.some((row) => row.id === id));
            } catch (failure) {
                error.value = message(failure, '暂时无法读取可打印报告。');
            } finally {
                loading.value = false;
            }
        }

        function start(rows) {
            releaseFiles();
            index.value = 0;
            queue.value = rows.slice(0, maximumSelection).map((row) => ({ id: row.id, title: row.title, result: '等待打印', requestId: requestId() }));
            dialog.value.showModal();
        }

        function requestId() {
            if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
            return Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, '0')).join('');
        }

        function startSelected() {
            start(records.value.filter((row) => selected.value.includes(row.id)));
        }

        /** 直接查看也绑定正式报告的快照，仍由用户明确确认后登记。@author WangYunL */
        function preview(row) {
            start([row]);
            return openPdf();
        }

        async function openPdf() {
            const row = current.value;
            row.error = '';
            const child = window.open('', '_blank');
            busy.value = true;
            try {
                if (!row.context) row.context = await request(`reports/${encode(row.id)}/print/context`);
                const { fileId, version } = row.context;
                const params = new URLSearchParams({ fileId, version });
                if (!row.pdfUrl) {
                    const file = await request(`reports/${encode(row.id)}/print/file?${params}`, { binary: true });
                    row.pdfUrl = URL.createObjectURL(file);
                }
                if (child && !child.closed) {
                    child.opener = null;
                    child.location.replace(row.pdfUrl);
                    row.opened = true;
                }
            } catch (failure) {
                child?.close();
                row.error = message(failure, '无法打开该报告的打印 PDF，请重试。');
            } finally {
                busy.value = false;
            }
        }

        async function confirmPrint() {
            const row = current.value;
            if (!row.context || !row.opened) return;
            const { fileId, version } = row.context;
            row.error = '';
            busy.value = true;
            try {
                await post(`reports/${encode(row.id)}/print/confirm`, { fileId, version, requestId: row.requestId });
                advance('已登记打印');
            } catch (failure) {
                row.error = message(failure, '登记结果待确认，请重试。');
                if (failure.status === 409) {
                    row.context = null;
                    if (row.pdfUrl) URL.revokeObjectURL(row.pdfUrl);
                    row.pdfUrl = '';
                    row.opened = false;
                    row.requestId = requestId();
                }
            } finally {
                busy.value = false;
            }
        }

        function advance(result) {
            current.value.result = result;
            index.value++;
            if (!current.value) {
                selected.value = [];
                void load();
            }
        }

        function exit() {
            dialog.value.close();
            if (queue.value.some((row) => row.result === '已登记打印')) emit('notice', '已更新打印记录。', 'success');
            void load();
        }

        function releaseFiles() {
            for (const row of queue.value) {
                if (row.pdfUrl) URL.revokeObjectURL(row.pdfUrl);
            }
        }

        onMounted(load);
        onBeforeUnmount(releaseFiles);
        return { selected, maximumSelection, filter, filtered, dialog, index, queue, current, loading, error, busy, formatDate,
            load, start, startSelected, preview, openPdf, confirmPrint, advance, exit };
    }
};
</script>
