import { formatDate } from './format.js';

const versionDateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'medium' });

export function versionHeading(version) {
    if (version.saveMode === 'checkpoint') return '覆盖前快照';
    if (version.saveMode === 'uploadedVersion') return '本地上传版本';
    if (version.saveMode === 'uploadBaseline') return '上传时的原稿';
    return version.revisionNo ? `版本 ${version.revisionNo}` : '保存记录';
}

/** 版本选择始终保留归档内容的实际文件标识和摘要。@author WangYunL */
export function versionChoice(version) {
    const { fileId, digest } = version.content;
    const time = new Date(version.updateTime);
    const date = Number.isFinite(time.getTime()) ? versionDateFormat.format(time) : formatDate(version.updateTime);
    const heading = (version.checkpoint?.title || versionHeading(version)) + (version.currentContent ? '（与现稿相同）' : '');
    return { key: `${fileId}/${digest}`, fileId, digest, currentContent: version.currentContent,
        label: `${heading} · ${date} · ${digest.slice(0, 6)}` };
}

export function archivedDocumentVersionChoices(versions) {
    const choices = new Map();
    for (const version of versions) {
        if (!version.content?.fileId || !version.content?.digest) continue;
        const choice = versionChoice(version);
        if (!choices.has(choice.key)) choices.set(choice.key, choice);
    }
    return [...choices.values()];
}
