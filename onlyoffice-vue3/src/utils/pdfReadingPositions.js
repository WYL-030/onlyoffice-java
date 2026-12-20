const storagePrefix = 'onlyoffice:pdf-reading-position:';
const maximumEntries = 100;

function positions(username) {
    try {
        const parsed = JSON.parse(localStorage.getItem(storagePrefix + username));
        return Array.isArray(parsed) ? parsed.filter(entry => entry && typeof entry.id === 'string'
            && typeof entry.revision === 'string' && Number.isInteger(entry.page) && entry.page > 0) : [];
    } catch {
        return [];
    }
}

/** 浏览器按账号及已保存文件版本记录物理页，链接和文件内容不写入存储。@author WangYunL */
export function rememberedPdfPage(username, file, fallback = 1) {
    if (!username || file?.fileType !== 'pdf' || !file.id || !file.updatedAt) return fallback;
    const entry = positions(username).find(item => item.id === file.id && item.revision === file.updatedAt);
    return entry?.page ?? fallback;
}

export function rememberPdfPage(username, file, page) {
    if (!username || file?.fileType !== 'pdf' || !file.id || !file.updatedAt || !Number.isInteger(page) || page < 1) return;
    const previous = positions(username);
    if (previous[0]?.id === file.id && previous[0].revision === file.updatedAt && previous[0].page === page) return;
    const next = [{ id: file.id, revision: file.updatedAt, page }, ...previous.filter(item => item.id !== file.id)];
    try {
        localStorage.setItem(storagePrefix + username, JSON.stringify(next.slice(0, maximumEntries)));
    } catch {
        // 浏览器禁用持久化时继续正常阅读。@author WangYunL
    }
}
