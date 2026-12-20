export const libraryTagLimit = 20;

/** 新视图恢复标签数组，旧视图的单个标签按全部匹配解释。@author WangYunL */
export function savedViewTagFilter(settings) {
    return {
        mode: settings.tagMode || 'all',
        ids: Array.isArray(settings.tags) ? [...settings.tags] : settings.tag ? [settings.tag] : []
    };
}

/** 对当前账号的标签建立匹配关系，未打标签仅涵盖个人标签适用文件。@author WangYunL */
export function matchingLibraryTagFiles(filter, tags, eligible, tagsByFile) {
    if (filter.mode === 'untagged') {
        return new Set([...eligible].filter(id => !tagsByFile.has(id)));
    }
    if (!filter.ids.length) return null;
    const byId = new Map(tags.map(tag => [tag.id, tag.fileIds]));
    if (filter.ids.some(id => !byId.has(id))) return new Set();
    const counts = new Map();
    for (const id of filter.ids) {
        for (const file of byId.get(id)) counts.set(file, (counts.get(file) ?? 0) + 1);
    }
    if (filter.mode === 'any') return new Set(counts.keys());
    return new Set([...counts].filter(([, count]) => count === filter.ids.length).map(([file]) => file));
}

export function describeLibraryTagFilter(filter, tags) {
    if (filter.mode === 'untagged') return '未打标签';
    if (!filter.ids.length) return '';
    const names = new Map(tags.map(tag => [tag.id, tag.name]));
    const labels = filter.ids.map(id => names.get(id) || '已失效标签');
    if (labels.length === 1) return labels[0];
    return (filter.mode === 'any' ? '任一匹配' : '全部匹配') + ' · ' + labels.join('、');
}
