import { onBeforeUnmount, ref, watch } from 'vue';
import { message } from '@/api/http.js';
import { createComparisonPositionWriter, readComparisonPosition } from './useComparisonPosition.js';

const endpoint = 'pdf-comparison/reading-position';
const key = scope => scope ? [scope.originalId, scope.originalProof, scope.revisedId, scope.revisedProof].join(':') : '';

/** 只在真实翻到自动页对后保存，初始打开不会覆盖已有续看位置。@author WangYunL */
export function usePdfComparisonPosition(context) {
    const saved = ref('');
    const error = ref('');
    let reader;
    const writer = createComparisonPositionWriter((failure, position) => {
        if (key(position) === key(context.value)) error.value = message(failure, '续看位置未能保存。');
    }, {
        path: endpoint,
        identify: key,
        onSave(position) {
            if (key(position) === key(context.value)) saved.value = position.changeId;
        }
    });

    watch(context, async scope => {
        reader?.abort();
        saved.value = '';
        error.value = '';
        if (!scope) return;
        const current = new AbortController();
        reader = current;
        try {
            const result = await readComparisonPosition(scope, current.signal, endpoint);
            if (!current.signal.aborted) saved.value = result?.changeId || '';
        } catch (failure) {
            if (!current.signal.aborted) error.value = message(failure, '暂时无法读取续看位置。');
        }
    });

    function remember(changeId) {
        const scope = context.value;
        if (!scope) return;
        reader?.abort();
        error.value = '';
        void writer(scope, changeId);
    }

    onBeforeUnmount(() => reader?.abort());
    return { saved, error, remember };
}
