import { post, request } from '@/api/http.js';

const endpoint = 'onlyoffice/compare/recent/position';

/** 只在打开续看入口时向服务端核验当前位置。@author WangYunL */
export function readComparisonPosition(snapshot, signal, path = endpoint) {
    return request(path, { method: 'POST', json: snapshot, signal });
}

/** 连续跳转时串行保存并合并等待中的旧位置，已确认的最后一处优先。@author WangYunL */
export function createComparisonPositionWriter(onError, { path = endpoint, identify = () => '', onSave = () => {} } = {}) {
    const latest = new Map();
    let active = false;
    return async function remember(snapshot, changeId) {
        latest.set(identify(snapshot), { ...snapshot, changeId });
        if (active) return;
        active = true;
        try {
            while (latest.size) {
                const [key, position] = latest.entries().next().value;
                latest.delete(key);
                try {
                    await post(path + '/save', position);
                    if (!latest.has(key)) onSave(position);
                } catch (failure) {
                    if (!latest.has(key)) onError(failure, position);
                }
            }
        } finally { active = false; }
    };
}
