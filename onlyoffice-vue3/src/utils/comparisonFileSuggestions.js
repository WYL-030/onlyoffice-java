import { normalizeComparisonSearchWidth } from './comparisonChangeSearch.js';

const limit = 6;
const versionEnding = /(?:[\s._\-–—]+(?:v\d+(?:\.\d+)*|版本\s*\d+|原稿|新版|修订稿|终稿|副本|copy)|\((?:副本|copy|v\d+(?:\.\d+)*)\))+$/u;

function normalizedStem(file) {
    return normalizeComparisonSearchWidth(file.name).normalize('NFKC')
        .replace(/\.[^.]+$/u, '').trim().toLowerCase();
}

/** 只根据文件名与目录排序，用户仍需确认实际稿件。@author WangYunL */
export function suggestComparisonFiles(files, peer, directoryOf, allowed) {
    if (!peer) return [];
    const stem = normalizedStem(peer);
    const versionStem = stem.replace(versionEnding, '').trim();
    const directory = directoryOf(peer);
    const matches = files.flatMap(file => {
        if (file.id === peer.id || !allowed(file)) return [];
        const name = normalizedStem(file);
        const equal = name === stem;
        const sameStem = versionStem && name.replace(versionEnding, '').trim() === versionStem;
        if (!equal && !sameStem) return [];
        return [{ file, sameDirectory: directoryOf(file) === directory, equal }];
    });
    matches.sort((a, b) => Number(b.sameDirectory) - Number(a.sameDirectory)
        || Number(b.equal) - Number(a.equal)
        || String(b.file.updatedAt || '').localeCompare(String(a.file.updatedAt || '')));
    return matches.slice(0, limit).map(({ file, equal }) => ({ id: file.id, label: equal ? '同名' : '文件名相近' }));
}
