import { markComparisonTokens } from './comparisonTextRuns.js';

/** 只在幻灯片身份确定之后比较演讲者备注，空占位符和缺失备注等价。@author WangYunL */
export const speakerNoteLabels = { same: '备注无变化', added: '新增备注', removed: '删除备注', changed: '备注变化' };

export function speakerNoteState(before, after) {
    const left = before?.fingerprint || '';
    const right = after?.fingerprint || '';
    if (left === right) return 'same';
    if (!left) return 'added';
    return right ? 'changed' : 'removed';
}

/** 保留共同上下文并标出变动行，行数特别多时使用共同前后段控制开销。@author WangYunL */
export function markSpeakerNoteLines(before, after) {
    const left = before ? before.split('\n') : [];
    const right = after ? after.split('\n') : [];
    const runs = markComparisonTokens(left, right, '\n');
    return { left: runs.left, right: runs.right };
}
