import { computed, ref } from 'vue';
import { finalStates } from '@/utils/editorState.js';
import { encode, message, post, request } from '@/api/http.js';
import { readSession, writeSession } from '@/utils/sessionStorage.js';

const pendingKey = 'onlyoffice:pending';
const pendingMaxAge = 10 * 60 * 1000;
const statusRequestTimeout = 10000;
const defaultPollInterval = 2000;
const terminalErrors = [401, 403, 404];

/** 在编辑区关闭后继续确认保存，并在刷新页面后恢复仍有效的确认任务。@author WangYunL */
export function useSaveMonitoring({ onNotice, onSaved, onReportChanged, onReportAction }) {
    const pending = ref([]);
    const completed = new Map();
    let stopped = false;
    const pendingDocuments = computed(() => pending.value.map((entry) => entry.launch.source.fileId).filter(Boolean));

    function updatePending(entries) {
        pending.value = entries;
        writeSession(pendingKey, entries);
    }

    async function commitSave(launch, status) {
        const unchanged = ['NO_CHANGES', 'UNCHANGED'].includes(status.status);
        if (status.status !== 'SAVED' && !unchanged) {
            onNotice(status.errorMessage || `「${launch.title}」保存未完成。`, 'error');
            return false;
        }

        let reportCommitted = true;
        if (launch.reportId) {
            try {
                await post(`reports/${encode(launch.reportId)}/complete-writing`, { documentKey: status.key });
            } catch (error) {
                reportCommitted = false;
                onNotice(message(error, '文档已保存，报告版本暂未确认。'), 'error');
            }
            onReportChanged();
        }

        const persisted = !unchanged || status.persisted;
        if (reportCommitted) {
            const outcome = persisted ? (launch.saveMode === 'newVersion' ? '已生成新版本' : '已保存') : '没有修改';
            onNotice(`「${launch.title}」${outcome}。`, 'success');
        }
        if (persisted) {
            onSaved({
                sessionId: launch.sessionId,
                key: status.key,
                sourceFileId: status.sourceFileId || launch.source.fileId,
                newFileId: status.newFileId,
                newUrl: status.newUrl,
                status: status.status,
                revisionNo: status.revisionNo,
                reportId: launch.reportId,
                saveMode: launch.saveMode
            });
        }
        return reportCommitted;
    }

    function settle(launch, status) {
        if (!completed.has(launch.sessionId)) completed.set(launch.sessionId, commitSave(launch, status));
        return completed.get(launch.sessionId);
    }

    function removePending(key) {
        updatePending(pending.value.filter((item) => item.key !== key));
    }

    async function poll(entry) {
        const requestedInterval = Number(entry.interval);
        const interval = Number.isFinite(requestedInterval) && requestedInterval > 0 ? requestedInterval : defaultPollInterval;
        while (!stopped && Date.now() - entry.startedAt < pendingMaxAge) {
            try {
                const result = await request(`onlyoffice/status/${encode(entry.key)}`, { signal: AbortSignal.timeout(statusRequestTimeout) });
                if (stopped) return;
                if (finalStates.has(result.status)) {
                    const ready = await settle(entry.launch, result);
                    removePending(entry.key);
                    if (ready) onReportAction(entry.launch, entry.action);
                    return;
                }
            } catch (error) {
                if (terminalErrors.includes(error.status)) break;
            }
            if (!stopped) await new Promise((resolve) => window.setTimeout(resolve, interval));
        }
        if (stopped) return;
        removePending(entry.key);
        onNotice(`暂未确认「${entry.launch.title}」的最终保存结果，请在版本记录中检查。`, 'error');
    }

    function follow(launch, close) {
        const resume = { ...launch, source: { fileId: launch.source.fileId } };
        delete resume.queue;
        delete resume.previous;
        delete resume.next;
        const entry = { ...close, launch: resume, startedAt: Date.now() };
        updatePending([...pending.value, entry]);
        onNotice(`正在确认「${launch.title}」的最终保存结果。`);
        return poll(entry);
    }

    function restore() {
        const stored = readSession(pendingKey);
        const validEntries = Array.isArray(stored)
            ? stored.filter((item) => item?.key && item.launch?.source && Date.now() - item.startedAt < pendingMaxAge)
            : [];
        updatePending(validEntries);
        for (const item of validEntries) void poll(item);
    }

    function stop() {
        stopped = true;
    }

    return { pendingDocuments, settle, follow, restore, stop };
}
