<template>
    <section id="editor-page" class="editor-page" :class="{'editor-page--inline': inline}">
        <header class="editor-toolbar">
            <button id="back-button" class="button button--quiet" type="button" :disabled="versionSaving" @click="requestClose()">{{ inline ? '关闭编辑区' : '返回列表' }}</button>
            <div class="editor-identity">
                <h1 ref="title" tabindex="-1" :title="launch.title">{{ launch.title }}</h1>
                <span id="editor-mode" class="editor-mode">{{ editing ? '在线编辑' : '只读查看' }}</span>
            </div>
            <p id="editor-status" class="editor-status" role="status" :data-tone="tone">{{ status }}</p>
            <button v-if="historyEnabled" class="button button--quiet" type="button" :disabled="!ready" @click="toggleHistory">{{ historyVisible ? '退出版本历史' : '版本历史' }}</button>
            <template v-if="historyVisible">
                <EditorHistoryVersionSelect :model-value="historyOriginal" :options="historyOptions" label="对比原稿" clearable
                    @update:model-value="historyManuallySelected = true; historyOriginal = $event" />
                <EditorHistoryVersionSelect :model-value="historyRevised" :options="historyOptions" label="对比新版"
                    @update:model-value="historyManuallySelected = true; historyRevised = $event" />
                <button class="button button--primary" type="button" :disabled="!historyPair" @click="compareHistory">
                    {{ historyRevised === historyOptions.at(-1)?.digest ? '与当前稿比较' : '比较所选版本' }}
                </button>
                <EditorHistoryPreview :original="historyOriginalOption" :revised="historyRevisedOption" :title="launch.title"
                    :file-type="historyFileType" />
                <EditorHistoryComparisonLink v-if="historyWord" :pair="historyPair" />
                <EditorHistoryDownload :original="historyOriginalOption" :revised="historyRevisedOption"
                    :versions="historyOptions" :title="launch.title" :file-type="historyFileType" :session-key="historyKey" @feedback="feedback" />
                <EditorHistoryRestore :original="historyOriginalOption" :revised="historyRevisedOption" :title="launch.title"
                    :refresh-documents="refreshDocuments" @feedback="feedback" @edit-copy="$emit('edit-copy', $event)" />
            </template>
            <button v-if="launch.previous" class="button button--quiet" type="button" @click="$emit('navigate', launch.previous)">上一份</button>
            <button v-if="launch.next" class="button button--quiet" type="button" @click="$emit('navigate', launch.next)">下一份</button>
            <button v-if="launch.canSign" class="button button--quiet" type="button" :disabled="!ready || !!pending" @click="requestClose('sign')">保存并继续签名</button>
            <button v-if="launch.canSubmit" class="button button--quiet" type="button" :disabled="!ready" @click="requestClose('submit')">提交复核</button>
            <button v-if="editing && canForceSave && !finished" id="save-button" class="button button--primary" type="button" :disabled="!ready || !!pending" @click="forceSave">保存到工作台</button>
            <button v-if="finished?.newFileId && launch.saveMode === 'newVersion' && !launch.reportId" class="button button--primary" type="button" @click="$emit('reopen', finished.newFileId)">打开新版本</button>
        </header>
        <div class="editor-frame" aria-label="文档编辑器">
            <div v-if="cover || versionSaving" class="editor-notice" role="status" :data-tone="tone">{{ cover || '正在生成新版本…' }}</div>
            <div ref="host" class="editor-host" :inert="versionSaving || !!(finished && editing)"></div>
        </div>
    </section>
</template>

<script>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { encode, message, post, request } from '@/api/http.js';
import { loadDocsApi } from '@/utils/docsApiLoader.js';
import { finalStates } from '@/utils/editorState.js';
import { createEditorVersionHistory } from '@/utils/editorVersionHistory.js';
import EditorHistoryDownload from './EditorHistoryDownload.vue';
import EditorHistoryComparisonLink from './EditorHistoryComparisonLink.vue';
import EditorHistoryPreview from './EditorHistoryPreview.vue';
import EditorHistoryRestore from './EditorHistoryRestore.vue';
import EditorHistoryVersionSelect from './EditorHistoryVersionSelect.vue';

/** Vue 编辑组件，负责 DocsAPI 生命周期与会话内强制保存。@author WangYunL */
export default {
    components: { EditorHistoryComparisonLink, EditorHistoryDownload, EditorHistoryPreview, EditorHistoryRestore, EditorHistoryVersionSelect },
    props: { launch: { type: Object, required: true }, inline: Boolean, refreshDocuments: Function },
    emits: ['closed', 'settled', 'reopen', 'navigate', 'opened', 'compare-history', 'edit-copy'],
    setup(props, { emit }) {
        const title = ref(null);
        const host = ref(null);
        const status = ref('正在加载文档…');
        const cover = ref(status.value);
        const tone = ref('');
        const ready = ref(false);
        const canForceSave = ref(true);
        const pending = ref(null);
        const finished = ref(null);
        const historyEnabled = ref(false);
        const historyKey = ref('');
        const historyFileType = ref('');
        const historyWord = computed(() => historyFileType.value === 'docx');
        const historyVisible = ref(false);
        const historyOptions = ref([]);
        const historyOriginal = ref('');
        const historyRevised = ref('');
        const historyManuallySelected = ref(false);
        const historyOriginalOption = computed(() => historyOptions.value.find(({ digest }) => digest === historyOriginal.value));
        const historyRevisedOption = computed(() => historyOptions.value.find(({ digest }) => digest === historyRevised.value));
        const historyPair = computed(() => {
            if (historyOriginal.value === historyRevised.value) return null;
            const original = historyOriginalOption.value;
            const revised = historyRevisedOption.value;
            return original && revised ? { original, revised } : null;
        });
        const editing = computed(() => props.launch.mode === 'edit');
        const versionSaving = computed(() => props.launch.saveMode === 'newVersion' && !!pending.value && !pending.value.queued);
        let editor;
        let history;
        let key;
        let interval = 2000;
        let pollTimer;
        let forceTimer;
        let dirty = false;
        let changeCount = 0;
        let savedCount = 0;
        let lastForce = '';
        let closeAction;
        let disposed = false;

        function feedback(text, type = '') {
            status.value = text;
            tone.value = type;
        }

        function error(event) {
            const detail = typeof event === 'string' ? event : event?.errorDescription || event?.message || '文档编辑器发生错误。';
            feedback(detail, 'error');
            if (!ready.value) cover.value = detail;
        }

        /** 比较页面独立挂载；普通编辑器沿用当前文档的配置和保存周期。@author WangYunL */
        async function open(recordOpening = true) {
            try {
                const { source, mode, saveMode } = props.launch;
                const config = await post('onlyoffice/config', { ...source, mode, saveMode });
                if (disposed) return;
                key = config.key;
                interval = Math.max(1000, Number(config.statusPollIntervalMillis) || 2000);
                canForceSave.value = config.forceSaveEnabled !== false;
                const api = await loadDocsApi(config.documentServerUrl);
                if (disposed) return;
                const target = document.createElement('div');
                target.id = 'onlyoffice-editor';
                host.value.replaceChildren(target);
                historyEnabled.value = config.versionHistoryEnabled === true && !props.launch.reportId;
                historyKey.value = historyEnabled.value ? key : '';
                historyFileType.value = config.config.document.fileType;
                history = historyEnabled.value ? createEditorVersionHistory({
                    key, fileId: source.fileId, editor: () => editor, feedback, reopen: reloadViewer,
                    visible: (value) => { historyVisible.value = value; },
                    compareOptions: (options) => {
                        historyOptions.value = options;
                        historyOriginal.value = '';
                        historyRevised.value = options.at(-1)?.digest || '';
                        historyManuallySelected.value = false;
                    },
                    compareSelection: (digest) => {
                        if (!historyManuallySelected.value) historyOriginal.value = digest || '';
                    }
                }) : undefined;
                editor = new api.DocEditor(target.id, {
                    ...config.config,
                    events: {
                        onAppReady: () => { cover.value = ''; },
                        onDocumentReady: () => {
                            if (disposed || ready.value) return;
                            cover.value = '';
                            ready.value = true;
                            feedback(editing.value ? '可以编辑' : '只读查看');
                            // 编辑器确认打开成功后再记录，失败会话不进入最近打开。@author WangYunL
                            if (recordOpening && !props.launch.openVersionHistory && source.fileId && !source.revisionId && !props.launch.reportId) emit('opened', source.fileId);
                            if (recordOpening && props.launch.openVersionHistory) void history?.show();
                            if (editing.value) schedulePoll();
                        },
                        onDocumentStateChange: (event) => changed(event.data === true),
                        onError: (event) => { if (!disposed) error(event.data); },
                        onRequestClose: close,
                        ...(history ? {
                            onRequestHistory: history.show,
                            onRequestHistoryData: history.select,
                            onRequestHistoryClose: history.close
                        } : {})
                    }
                });
            } catch (failure) {
                if (!disposed) error(message(failure, '无法打开文档，请检查文档服务后重试。'));
            }
        }

        /** 退出原生历史面板后重建只读画布，重新读取当前版本及其签名。@author WangYunL */
        function reloadViewer() {
            if (disposed || !ready.value) return;
            ready.value = false;
            feedback('正在加载文档…');
            cover.value = status.value;
            editor?.destroyEditor();
            editor = undefined;
            void open(false);
        }

        function toggleHistory() {
            if (!ready.value) return;
            if (historyVisible.value) history?.close();
            else void history?.show();
        }

        /** 以工具栏明确选中的两个不同摘要打开双栏。@author WangYunL */
        function compareHistory() {
            if (historyVisible.value && historyPair.value) emit('compare-history', {
                ...historyPair.value, fileType: historyFileType.value
            });
        }

        function changed(value) {
            if (disposed || finished.value || !editing.value) return;
            dirty = value;
            if (value) changeCount++;
            if (pending.value?.queued && !value) void sendForceSave();
            if (!pending.value && changeCount > savedCount) feedback(value ? '正在同步本次修改…' : '本次修改尚未保存到工作台');
        }

        function close() {
            if (disposed) return;
            emit('closed', { key, interval, follow: editing.value && ready.value && !finished.value, action: closeAction, status: finished.value });
        }

        function requestClose(action) {
            closeAction = action;
            // 只读会话没有待保存内容，可以直接返回列表。@author WangYunL
            if (editing.value && ready.value && !finished.value && editor?.requestClose) {
                try { editor.requestClose(); return; } catch { /* 已断开时仍允许返回。@author WangYunL */ }
            }
            close();
        }

        function forceSave() {
            if (!ready.value || !editing.value || !canForceSave.value || pending.value || finished.value) return;
            pending.value = { queued: dirty };
            feedback(dirty ? '等待修改同步后保存…' : '正在保存…');
            forceTimer = window.setTimeout(() => {
                confirmForce(pending.value?.queued ? '仍在同步修改，请等待同步后重试。' : '尚未收到保存结果，请稍后查询。', 'error');
            }, 60000);
            if (!dirty) void sendForceSave();
        }

        async function sendForceSave() {
            const transaction = pending.value;
            transaction.queued = false;
            transaction.changes = changeCount;
            feedback('正在保存…');
            try {
                const result = await post(`onlyoffice/force-save/${encode(key)}`);
                if (disposed || pending.value !== transaction || finished.value) return;
                transaction.id = result?.forcesaveRequestId;
                transaction.accepted = true;
                handleForce(result);
            } catch (failure) {
                if (!disposed && pending.value === transaction) confirmForce(message(failure, '发送保存请求失败，请重试。'), 'error');
            }
        }

        function confirmForce(text, type) {
            window.clearTimeout(forceTimer);
            pending.value = null;
            if (text) feedback(text, type);
        }

        function handleForce(result) {
            const phase = result?.forcesaveStatus;
            if (!phase || phase === 'PENDING') return;
            const transaction = pending.value;
            const matching = transaction?.accepted && (!transaction.id || transaction.id === result.forcesaveRequestId);
            const marker = `${result.forcesaveRequestId || result.updateTime || ''}:${phase}`;
            if (!matching && (transaction || marker === lastForce)) return;
            lastForce = marker;
            if (phase === 'SAVED') {
                if (matching) savedCount = Math.max(savedCount, transaction.changes);
                confirmForce(changeCount > savedCount && matching ? '已保存，之后的修改仍待保存' : '已保存到工作台', 'success');
            } else if (phase === 'NO_CHANGES') {
                confirmForce('没有需要保存的新修改', 'success');
            } else if (phase === 'FAILED') {
                confirmForce(result.errorMessage || '保存失败，请重试。', 'error');
            }
        }

        function schedulePoll() {
            if (!disposed && !finished.value) pollTimer = window.setTimeout(poll, interval);
        }

        async function poll() {
            try {
                const result = await request(`onlyoffice/status/${encode(key)}`, { signal: AbortSignal.timeout(10000) });
                if (disposed) return;
                if (finalStates.has(result.status)) {
                    finished.value = result;
                    const saved = result.status === 'SAVED' || result.persisted === true;
                    const unchanged = ['NO_CHANGES', 'UNCHANGED'].includes(result.status);
                    if (saved) savedCount = changeCount;
                    const text = saved ? (props.launch.saveMode === 'newVersion' ? '新版本已保存' : '最终版本已保存') :
                        unchanged ? '文档没有修改' : (result.errorMessage || '保存未完成');
                    confirmForce(text, saved || unchanged ? 'success' : 'error');
                    cover.value = text;
                    emit('settled', result);
                } else {
                    handleForce(result);
                }
            } catch {
                // 网络抖动期间继续编辑，下一轮重试状态接口。@author WangYunL
            }
            schedulePoll();
        }

        function protectChanges(event) {
            if (changeCount <= savedCount) return;
            event.preventDefault();
            event.returnValue = '';
        }

        onMounted(() => {
            title.value.focus();
            window.addEventListener('beforeunload', protectChanges);
            void open();
        });
        onBeforeUnmount(() => {
            disposed = true;
            history?.cancel();
            window.removeEventListener('beforeunload', protectChanges);
            window.clearTimeout(pollTimer);
            window.clearTimeout(forceTimer);
            try { editor?.destroyEditor(); } catch { /* Vue 继续卸载容器。@author WangYunL */ }
        });
        return { title, host, editing, status, cover, tone, ready, pending, canForceSave, finished, versionSaving,
            historyEnabled, historyKey, historyFileType, historyWord, historyVisible, historyOptions, historyOriginal, historyRevised, historyManuallySelected,
            historyOriginalOption, historyRevisedOption, historyPair, toggleHistory, compareHistory, feedback, requestClose, forceSave };
    }
};
</script>

