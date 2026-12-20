import { encode, message, request } from '@/api/http.js';

const historyDate = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'short' });

/** 将归档时间转换为查看者当地时间，兼容旧记录的原始日期。@author WangYunL */
function localDate(value) {
    const date = Date.parse(value);
    return Number.isFinite(date) ? historyDate.format(date) : value;
}

/** 选稿需要保存记录的可读描述，HTML 只以文本呈现这些字段。@author WangYunL */
function comparisonOption(row, fileId) {
    return {
        fileId: row.snapshotDigest ? fileId : row.fileId,
        digest: row.snapshotDigest || row.digest,
        version: row.snapshotDigest ? undefined : row.version,
        name: row.versionName,
        uploadName: row.uploadFileName,
        note: row.versionNote,
        author: row.operatorName || (row.snapshotDigest ? '' : row.user?.name),
        operator: row.operatorName,
        size: row.fileSize,
        saveMode: row.saveMode,
        date: localDate(row.created),
        created: row.created
    };
}

/** 每次切换只保留最后一次历史请求，关闭时作废旧会话的回包。@author WangYunL */
export function createEditorVersionHistory({ editor, key, fileId, feedback, reopen, visible, compareSelection, compareOptions }) {
    const path = `onlyoffice/editor-history/${encode(key)}`;
    let entries = [];
    let active;

    function cancel() {
        active?.abort();
        active = undefined;
    }

    async function run(label, action) {
        cancel();
        const controller = new AbortController();
        active = controller;
        try {
            await action(controller.signal);
        } catch (failure) {
            if (!controller.signal.aborted) feedback(message(failure, label), 'error');
        } finally {
            if (active === controller) active = undefined;
        }
    }

    function show() {
        return run('无法加载版本历史，请重试。', async (signal) => {
            const rows = await request(path, { signal });
            if (signal.aborted) return;
            const currentVersion = rows.at(-1)?.version;
            if (currentVersion <= 1 || !currentVersion) {
                feedback('暂无可查看的历史版本');
                return;
            }
            entries = rows;
            // 时间线的缓存切换不一定再次发出回调，选稿直接使用工作台的完整清单。@author WangYunL
            compareOptions(rows.map(row => comparisonOption(row, fileId)));
            editor().refreshHistory({
                currentVersion,
                history: rows.map(({ version, key, created, user }) => ({ version, key, created: localDate(created), user }))
            });
            visible(true);
            feedback('正在查看版本历史');
        });
    }

    function select(event) {
        const row = entries.find(({ version }) => String(version) === String(event.data));
        if (!row) return;
        // 版本请求未完成时清空比较对象，避免快速切换时使用旧选项。@author WangYunL
        compareSelection(null);
        return run('无法打开此历史版本，请重试。', async (signal) => {
            const query = new URLSearchParams({ version: row.version });
            if (row.digest) {
                query.set('fileId', row.fileId);
                query.set('digest', row.digest);
            }
            const data = await request(`${path}/data?${query}`, { signal });
            if (!signal.aborted) {
                editor().setHistoryData(data);
                if (row.digest) compareSelection(row.digest);
                feedback(row.digest ? '正在查看历史版本' : '正在查看当前版本');
            }
        });
    }

    return { show, select, cancel, close() {
        cancel();
        entries = [];
        compareOptions([]);
        visible(false);
        reopen();
    } };
}
