import { computed, shallowRef, watch } from 'vue';

const historyLimit = 20;

/** 只复制可编辑的组和空白纸张设置，来源元数据仍引用已读取的版本。@author WangYunL */
function snapshot(rows) {
    return rows.map(row => row.blank ? { ...row, blank: { ...row.blank } } : { ...row });
}

function sameGroups(first, second) {
    return first.length === second.length && first.every((row, index) => {
        const other = second[index];
        return row.key === other.key && row.range === other.range && row.rotation === other.rotation
            && row.revision === other.revision && row.pageCount === other.pageCount
            && row.snapshotStale === other.snapshotStale
            && row.file?.id === other.file?.id && row.file?.updatedAt === other.file?.updatedAt && row.file?.name === other.file?.name
            && row.title === other.title && row.blank?.count === other.blank?.count
            && row.blank?.paper === other.blank?.paper && row.blank?.landscape === other.blank?.landscape;
    });
}

/** 记录页面组清单，时间顺序中的一段连续输入合并为一步。@author WangYunL */
export function usePdfPageGroupHistory(rows, loading) {
    const past = shallowRef([]);
    const future = shallowRef([]);
    let current = snapshot(rows.value);
    let field = null;
    let lastEdited = null;

    function record() {
        const next = snapshot(rows.value);
        if (sameGroups(current, next)) return;
        if (!field || field !== lastEdited) past.value = [...past.value, current].slice(-historyLimit);
        future.value = [];
        current = next;
        lastEdited = field;
    }

    function setField(target) {
        if (target === field) return;
        record();
        field = target;
        lastEdited = null;
    }

    function restore(previous, opposite) {
        setField(null);
        record();
        if (!previous.value.length) return false;
        const saved = previous.value.at(-1);
        opposite.value = [...opposite.value, current].slice(-historyLimit);
        previous.value = previous.value.slice(0, -1);
        current = saved;
        rows.value = snapshot(saved);
        return true;
    }

    /** 应用整份方案时从新清单开始记录，避免把旧组恢复到新输出设置下。@author WangYunL */
    function reset() {
        current = snapshot(rows.value);
        past.value = [];
        future.value = [];
        field = null;
        lastEdited = null;
    }

    watch(rows, () => {
        if (!loading.value) record();
    }, { deep: true });

    return {
        canUndo: computed(() => past.value.length > 0),
        canRedo: computed(() => future.value.length > 0),
        undo: () => restore(past, future),
        redo: () => restore(future, past),
        record,
        reset,
        setField
    };
}
