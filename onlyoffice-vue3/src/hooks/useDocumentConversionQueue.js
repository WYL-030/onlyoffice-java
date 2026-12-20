import { computed, onBeforeUnmount, ref } from 'vue';
import { encode, message, post, request } from '@/api/http.js';
import { readSession, writeSession } from '@/utils/sessionStorage.js';
import { newOperation } from '@/utils/operationId.js';
import { conversionSourceKey, conversionOutputKey, conversionQueueLimit as limit,
    conversionRevisionReference, supportsConversionRevision } from '@/utils/conversionQueuePlan.js';

const endpoint = 'onlyoffice/conversion/batch';

/**
 * 请服务端核对版本归属和读取权限并保留对应字节。
 * @param {string} id 队列源文件标识。
 * @param {object} revision 用户选定的固定版本。
 * @param {AbortSignal} signal 用户取消或离开页面时的终止信号。
 * @returns {Promise<null>} 核验成功时服务端返回空响应。
 * @author WangYunL
 * @date 2026-12-19
 */
export function pinConversionRevision(id, revision, signal) {
    return request(`${endpoint}/${encode(id)}/source-revision`, {
        method: 'POST', json: conversionRevisionReference(revision), signal
    });
}

/**
 * 恢复旧队列的稳定行号及重试标识，先核对归档坐标，避免损坏的引用变成现稿。
 * @param {object} row 当前账号在标签页保存的转换项。
 * @returns {object|null} 可继续使用的队列项，源版本无效时返回 null。
 * @author WangYunL
 * @date 2026-12-19
 */
function restoreRow(row) {
    if (!row?.file?.id || !Array.isArray(row.file.targets) || !row.operationId) return null;
    const restored = { ...row, rowId: row.rowId || row.operationId };
    if (row.sourceRevision != null) {
        if (!supportsConversionRevision(row.file)) return null;
        try {
            restored.sourceRevision = conversionRevisionReference(row.sourceRevision);
        } catch {
            return null;
        }
        if (typeof row.sourceRevision.label === 'string') restored.sourceRevision.label = row.sourceRevision.label;
    }
    if (restored.state === 'running') {
        restored.state = 'failed';
        restored.error = '页面已离开，可重试以取回同一次操作结果。';
    }
    return restored;
}

/**
 * 管理当前标签页按账号隔离的转换队列和源版本。
 * @param {Function} pending 返回正在确认保存的文件标识列表。
 * @param {Function} onPublished 每份成品发布后通知文件库刷新。
 * @returns {object} 队列状态、版本选择、方案导入和执行操作。
 * @author WangYunL
 * @date 2026-12-19
 */
export function useDocumentConversionQueue(pending, onPublished) {
    const sources = ref([]);
    const rows = ref([]);
    const loading = ref(false);
    const running = ref(false);
    const stopping = ref(false);
    const canStop = ref(false);
    const error = ref('');
    const note = ref('');
    let queueKey;
    let disposed = false;
    let lookup;
    const counts = computed(() => rows.value.reduce((total, row) => {
        total[row.state]++;
        return total;
    }, { pending: 0, running: 0, completed: 0, failed: 0 }));
    const queuedOutputs = computed(() => new Set(rows.value.map(row => conversionOutputKey(row.file.id, row.target, row.sourceRevision))));
    const sourcesById = computed(() => new Map(sources.value.map(file => [file.id, file])));
    const availableSources = computed(() => sources.value.filter(file => !pending().includes(file.id)
        && (supportsConversionRevision(file) || freeTargets(file).length)));
    const results = computed(() => rows.value.filter(row => row.state === 'completed').map(row => row.result));
    /** 汇总可改格式的行及可追加输出的来源，追加顺序取源文件在队列中首次出现的位置。@author WangYunL */
    const targetCandidates = computed(() => rows.value.filter(row => row.state === 'pending' || row.state === 'failed'));
    const batchTargets = computed(() => {
        const options = new Map();
        /**
         * 按格式归集支持项和可追加的源版本。
         * @param {string} format 目标格式。
         * @returns {object} 该格式的批量操作统计。
         * @author WangYunL
         * @date 2026-12-19
         */
        function option(format) {
            if (!options.has(format)) options.set(format, { format, supported: 0, additions: [] });
            return options.get(format);
        }
        for (const row of targetCandidates.value) {
            for (const format of row.file.targets) option(format).supported++;
        }
        const seen = new Set();
        const saving = new Set(pending());
        for (const row of rows.value) {
            const id = row.file.id;
            const key = conversionSourceKey(id, row.sourceRevision);
            const file = sourcesById.value.get(id);
            if (seen.has(key) || !file || saving.has(id)) continue;
            seen.add(key);
            for (const format of freeTargets(file, row.sourceRevision)) {
                option(format).additions.push({ file, sourceRevision: row.sourceRevision });
            }
        }
        return [...options.values()].sort((left, right) => left.format.localeCompare(right.format));
    });

    /**
     * 在当前标签页按登录账号保存队列。
     * @returns {void} 会话不可写时继续使用内存状态。
     * @author WangYunL 2026-12-19
     */
    function remember() {
        if (queueKey && !disposed) writeSession(queueKey, rows.value);
    }

    /**
     * 检查同一源版本是否已有对应输出。
     * @param {string} id 源文件标识。
     * @param {string} target 目标格式。
     * @param {object|null} revision 归档引用或现稿标志。
     * @returns {boolean} 队列中已有该输出时返回 true。
     * @author WangYunL
     * @date 2026-12-19
     */
    function hasOutput(id, target, revision) {
        return queuedOutputs.value.has(conversionOutputKey(id, target, revision));
    }

    /**
     * 取得该源版本仍可安排的目标格式。
     * @param {object} file 转换目录中的原稿。
     * @param {object|null} revision 归档引用或现稿标志。
     * @returns {string[]} 按目录顺序排列的空闲目标。
     * @author WangYunL
     * @date 2026-12-19
     */
    function freeTargets(file, revision) {
        return file.targets.filter(target => !hasOutput(file.id, target, revision));
    }

    /**
     * 按文件库勾选顺序加入新来源，每份先选取默认目标。
     * @param {string[]} ids 从文件库带入的来源标识。
     * @returns {void} 更新队列及跳过项提示。
     * @author WangYunL 2026-12-19
     */
    function addFiles(ids) {
        note.value = '';
        let skipped = 0;
        for (const id of ids) {
            if (rows.value.some(row => row.file.id === id)) continue;
            const file = availableSources.value.find(candidate => candidate.id === id);
            if (!file || rows.value.length >= limit) {
                skipped++;
            } else {
                enqueue(file, file.targets[0]);
            }
        }
        if (skipped) note.value = `有 ${skipped} 项未加入，可能正在保存、格式不支持或达到队列上限。`;
        remember();
    }

    /**
     * 用新的行号和操作标识在队尾建立转换项。
     * @param {object} file 已核对的文件。
     * @param {string} target 选定的目标格式。
     * @param {object|null} sourceRevision 归档引用，缺省使用执行时的当前稿。
     * @returns {void} 直接更新当前队列。
     * @author WangYunL
     * @date 2026-12-19
     */
    function enqueue(file, target, sourceRevision = null) {
        const rowId = newOperation();
        rows.value.push({ rowId, file, target, sourceRevision, operationId: rowId, state: 'pending', result: null, error: '' });
    }

    /**
     * 为选定源版本一次加入多种输出，在写入前核对可用目标及容量。
     * @param {string} id 源文件标识。
     * @param {string[]} targets 所选目标格式。
     * @param {object|null} sourceRevision 归档引用或现稿标志。
     * @returns {boolean} 成功加入全部目标时返回 true。
     * @author WangYunL
     * @date 2026-12-19
     */
    function addTargets(id, targets, sourceRevision) {
        if (running.value || loading.value || error.value) return false;
        const file = availableSources.value.find(candidate => candidate.id === id);
        if (!file || !targets.length) return false;
        if (sourceRevision && !supportsConversionRevision(file)) return false;
        const selected = freeTargets(file, sourceRevision).filter(target => targets.includes(target));
        if (selected.length !== targets.length || rows.value.length + selected.length > limit) return false;
        for (const target of selected) enqueue(file, target, sourceRevision);
        note.value = `已加入 ${selected.length} 个转换项。`;
        remember();
        return true;
    }

    /**
     * 依次核对方案的版本、格式和队列容量，供预览与提交复用。
     * @param {Array<object>} files 已解析的方案项。
     * @returns {Array<object>} 包含候选文件和本地可用状态的清单。
     * @author WangYunL
     * @date 2026-12-19
     */
    function inspectPlan(files) {
        const existingSources = new Set(rows.value.map(row => row.file.id));
        const saving = new Set(pending());
        let capacity = Math.max(0, limit - rows.value.length);
        return files.map(item => {
            const file = sourcesById.value.get(item.id);
            let status = 'ready';
            if (hasOutput(item.id, item.target, item.sourceRevision)) status = 'existing';
            else if (item.legacy && existingSources.has(item.id)) status = 'legacy-source';
            else if (!file || saving.has(item.id)) status = 'unavailable';
            else if (item.sourceRevision && !supportsConversionRevision(file)) status = 'unsupported-revision';
            else if (!file.targets.includes(item.target)) status = 'unsupported';
            else if (!capacity) status = 'full';
            else capacity--;
            return { ...item, file, name: file?.name || item.sourceName, status };
        });
    }

    /**
     * 逐个核验已确认的源版本，取消或切换目录时放弃本次提交。
     * @param {Array<object>} files 用户在预览中确认的方案。
     * @param {AbortSignal} signal 导入弹窗的终止信号。
     * @returns {Promise<number>} 实际加入队列的输出项数。
     * @author WangYunL
     * @date 2026-12-19
     */
    async function appendPlan(files, signal) {
        if (running.value || loading.value || error.value) return 0;
        const catalog = lookup;
        const ready = inspectPlan(files).filter(item => item.status === 'ready');
        const checked = new Set();
        const failed = new Map();
        for (const item of ready) {
            signal?.throwIfAborted();
            if (disposed || catalog !== lookup) return 0;
            const key = conversionSourceKey(item.id, item.sourceRevision);
            if (!item.sourceRevision || checked.has(key)) continue;
            checked.add(key);
            try {
                await pinConversionRevision(item.id, item.sourceRevision, signal);
            } catch (failure) {
                if (![400, 403, 404, 409, 415].includes(failure?.status)) throw failure;
                failed.set(key, `${item.name} · ${item.sourceRevision.digest.slice(0, 12)}：${message(failure, '源版本不可用')}`);
            }
        }
        signal?.throwIfAborted();
        if (disposed || catalog !== lookup || running.value || loading.value || error.value) return 0;
        const confirmed = ready.filter(item => !failed.has(conversionSourceKey(item.id, item.sourceRevision)));
        const available = inspectPlan(confirmed).filter(item => item.status === 'ready');
        for (const item of available) enqueue(item.file, item.target, item.sourceRevision);
        const skipped = files.length - available.length;
        note.value = `方案已加入 ${available.length} 项${skipped ? `，跳过 ${skipped} 项` : ''}。`;
        if (failed.size) note.value += [...failed.values()].join('、');
        remember();
        if (failed.size && !available.length) throw new Error(note.value);
        return available.length;
    }

    /**
     * 按最新目录与登录账号恢复会话，补充文件库预选项。
     * @param {string[]} preselected 从文件库带入的源文件标识。
     * @returns {Promise<void>} 读取结束后更新队列和提示。
     * @author WangYunL
     * @date 2026-12-19
     */
    async function load(preselected = []) {
        if (running.value) return;
        lookup?.abort();
        lookup = new AbortController();
        const { signal } = lookup;
        loading.value = true;
        error.value = '';
        try {
            const [files, session] = await Promise.all([request(`${endpoint}/sources`, { signal }), request('session', { signal })]);
            if (signal.aborted) return;
            sources.value = files;
            const nextKey = session?.username ? `onlyoffice:conversion-queue:${session.username}` : null;
            if (queueKey !== nextKey) rows.value = [];
            queueKey = nextKey;
            const stored = queueKey && readSession(queueKey);
            const skipped = [];
            if (Array.isArray(stored)) {
                const restored = [];
                for (const item of stored.slice(0, limit)) {
                    const row = restoreRow(item);
                    if (row) restored.push(row);
                    else skipped.push(item?.file?.id);
                }
                rows.value = restored;
            }
            addFiles(preselected.filter(id => !skipped.includes(id)));
            if (skipped.length) note.value += `已跳过 ${skipped.length} 个无效的会话转换项，请重新选择文件及版本。`;
        } catch (failure) {
            if (!signal.aborted) error.value = message(failure, '无法获取可转换的文件，请重试。');
        } finally {
            if (!signal.aborted) loading.value = false;
        }
    }

    /**
     * 只允许单项切换到同一源版本尚未占用的格式。
     * @param {object} row 待转换或失败的队列项。
     * @param {string} target 新目标格式。
     * @returns {void} 通过核对后保存更改。
     * @author WangYunL
     * @date 2026-12-19
     */
    function selectTarget(row, target) {
        if (running.value || !targetCandidates.value.includes(row) || !freeTargets(row.file, row.sourceRevision).includes(target)) return;
        resetTarget(row, target);
        remember();
    }

    /**
     * 来源版本或目标变化时开始一次新的转换操作。
     * @param {object} row 要重置的未完成项。
     * @param {string} target 目标格式。
     * @returns {void} 保留队列位置并清除旧错误。
     * @author WangYunL 2026-12-19
     */
    function resetTarget(row, target) {
        row.target = target;
        row.operationId = newOperation();
        row.state = 'pending';
        row.error = '';
    }

    /**
     * 列出与当前行同一源文件且同一版本的未完成项。
     * @param {object} row 用于确定版本分组的队列项。
     * @returns {Array<object>} 按队列顺序排列的受影响项。
     * @author WangYunL
     * @date 2026-12-19
     */
    function revisionGroup(row) {
        const key = conversionSourceKey(row.file.id, row.sourceRevision);
        return targetCandidates.value.filter(item => conversionSourceKey(item.file.id, item.sourceRevision) === key);
    }

    /**
     * 为同组未完成项整体切换源版本，发现目标冲突时保留原设置。
     * @param {object} row 当前选版行。
     * @param {object|null} revision 已核验的归档引用或现稿标志。
     * @returns {void} 变更成功后保存新操作标识。
     * @throws {Error} 选版期间队列变化或新版本已有该目标格式。
     * @author WangYunL
     * @date 2026-12-19
     */
    function changeRevision(row, revision) {
        const group = revisionGroup(row);
        if (running.value || loading.value || !group.includes(row) || !supportsConversionRevision(row.file)) {
            throw new Error('转换项已变化，请重新选择。');
        }
        if (conversionSourceKey(row.file.id, row.sourceRevision) === conversionSourceKey(row.file.id, revision)) return;
        const conflict = group.find(item => hasOutput(item.file.id, item.target, revision));
        if (conflict) throw new Error(`该版本的 ${conflict.target.toUpperCase()} 已在队列，请先核对已有项。`);
        for (const item of group) {
            item.sourceRevision = revision;
            resetTarget(item, item.target);
        }
        note.value = `已为 ${group.length} 个未完成项设置源版本。`;
        remember();
    }

    /**
     * 按版本分组批量修改未完成项，跳过组内重复目标。
     * @param {string} target 要应用的目标格式。
     * @returns {void} 更新队列和各类处理数量提示。
     * @author WangYunL
     * @date 2026-12-19
     */
    function applyBatchTarget(target) {
        if (running.value) return;
        const candidates = targetCandidates.value;
        const matching = candidates.filter(row => row.file.targets.includes(target));
        if (!matching.length) return;
        const already = matching.filter(row => row.target === target).length;
        let changed = 0;
        for (const row of matching) {
            if (hasOutput(row.file.id, target, row.sourceRevision)) continue;
            resetTarget(row, target);
            changed++;
        }
        const conflicts = matching.length - already - changed;
        note.value = `已更改 ${changed} 项 · 已使用该格式 ${already} 项 · 不支持 ${candidates.length - matching.length} 项`;
        if (conflicts) note.value += ` · 同一源版本已有该目标，跳过 ${conflicts} 项`;
        remember();
    }

    /**
     * 按源版本首次出现的顺序，在剩余名额内追加所选格式。
     * @param {string} target 需要追加的目标格式。
     * @returns {void} 保存新项并报告追加和跳过的数量。
     * @author WangYunL
     * @date 2026-12-19
     */
    function appendBatchTarget(target) {
        if (running.value || loading.value || error.value) return;
        const files = batchTargets.value.find(option => option.format === target)?.additions ?? [];
        const added = files.slice(0, limit - rows.value.length);
        if (!added.length) return;
        for (const { file, sourceRevision } of added) enqueue(file, target, sourceRevision);
        note.value = `已追加 ${added.length} 个 ${target.toUpperCase()} 转换项。`;
        if (added.length < files.length) note.value += `队列已满，剩余 ${files.length - added.length} 份未追加。`;
        remember();
    }

    /**
     * 移出指定的单个输出。
     * @param {object} row 所选队列项。
     * @returns {void} 更新当前队列。
     * @author WangYunL 2026-12-19
     */
    function remove(row) {
        if (running.value) return;
        rows.value = rows.value.filter(item => item !== row);
        remember();
    }

    /**
     * 空闲时清空队列及当前提示。
     * @returns {void} 保存清空后的会话状态。
     * @author WangYunL 2026-12-19
     */
    function clear() {
        if (running.value) return;
        rows.value = [];
        note.value = '';
        remember();
    }

    /**
     * 查找指定方向最近的同状态项。
     * @param {object} row 调序起点。
     * @param {number} direction 上移为 -1，下移为 1。
     * @returns {number} 相邻项下标，缺失时为 -1。
     * @author WangYunL 2026-12-19
     */
    function neighborIndex(row, direction) {
        const all = rows.value;
        for (let index = all.indexOf(row) + direction; index >= 0 && index < all.length; index += direction) {
            if (all[index].state === row.state) return index;
        }
        return -1;
    }

    /**
     * 判断未完成项是否可以调序。
     * @param {object} row 待移动项。
     * @param {number} direction 调序方向。
     * @returns {boolean} 当前可移动时返回 true。
     * @author WangYunL 2026-12-19
     */
    function canMove(row, direction) {
        return !running.value && targetCandidates.value.includes(row) && neighborIndex(row, direction) >= 0;
    }

    /**
     * 与相邻同状态项交换位置，保留各自的版本及操作标识。
     * @param {object} row 待移动项。
     * @param {number} direction 调序方向。
     * @returns {void} 保存调整后的顺序。
     * @author WangYunL 2026-12-19
     */
    function move(row, direction) {
        if (running.value || !targetCandidates.value.includes(row)) return;
        const next = neighborIndex(row, direction);
        if (next < 0) return;
        const current = rows.value.indexOf(row);
        rows.value[current] = rows.value[next];
        rows.value[next] = row;
        remember();
    }

    /**
     * 按当前队列顺序执行指定状态的转换项。
     * @param {'pending'|'failed'} state 本次要执行的状态。
     * @returns {Promise<void>} 等待本批运行结束。
     * @author WangYunL 2026-12-19
     */
    function run(state) {
        return runRows(rows.value.filter(row => row.state === state));
    }

    /**
     * 只执行或重试指定行，沿用原目标格式和操作标识。
     * @param {object} row 用户选定的队列项。
     * @returns {Promise<void>} 等待单项执行结束。
     * @author WangYunL 2026-12-19
     */
    function runOne(row) {
        return runRows(targetCandidates.value.includes(row) ? [row] : []);
    }

    /**
     * 串行转换所选项，固定版本显式传入归档坐标，停止后续时等待当前请求结束。
     * @param {Array<object>} selected 本次执行或重试的队列项。
     * @returns {Promise<void>} 逐项更新状态、成品或失败说明。
     * @author WangYunL
     * @date 2026-12-19
     */
    async function runRows(selected) {
        if (loading.value || running.value || !selected.length) return;
        running.value = true;
        stopping.value = false;
        canStop.value = selected.length > 1;
        note.value = '';
        try {
            for (const row of selected) {
                if (stopping.value || disposed) break;
                if (pending().includes(row.file.id)) {
                    row.state = 'failed';
                    row.error = '源文件正在确认保存，请稍后重试。';
                    remember();
                    continue;
                }
                row.state = 'running';
                row.error = '';
                remember();
                try {
                    const body = { target: row.target, operationId: row.operationId };
                    if (row.sourceRevision) body.sourceRevision = conversionRevisionReference(row.sourceRevision);
                    const converted = await post(`${endpoint}/${encode(row.file.id)}`, body);
                    if (disposed) return;
                    row.result = converted;
                    row.state = 'completed';
                    onPublished();
                } catch (failure) {
                    if (disposed) return;
                    row.state = 'failed';
                    row.error = message(failure, '转换未确认，可重试此项。');
                }
                remember();
            }
            if (stopping.value && !disposed) note.value = '已停止后续转换。';
        } finally {
            running.value = false;
            stopping.value = false;
            canStop.value = false;
        }
    }

    /**
     * 请求在当前项执行结束后停止后续转换。
     * @returns {void} 更新停止请求状态。
     * @author WangYunL 2026-12-19
     */
    function stop() {
        if (canStop.value) stopping.value = true;
    }

    onBeforeUnmount(() => {
        disposed = true;
        lookup?.abort();
    });
    return { rows, availableSources, results, loading, running, stopping, canStop, counts, limit, error, note,
        load, addTargets, hasOutput, freeTargets, inspectPlan, appendPlan, selectTarget, revisionGroup, changeRevision,
        batchTargets, applyBatchTarget, appendBatchTarget,
        remove, clear, canMove, move, run, runOne, stop };
}
