/** 剪贴板图片保留原字节，在加入上传队列前分配受支持的扩展名。@author WangYunL */
const extensions = new Map([
    ['image/png', 'png'], ['image/jpeg', 'jpg'], ['image/gif', 'gif'], ['image/webp', 'webp']
]);

export function clipboardUploadImages(clipboard, number, now = new Date()) {
    const items = Array.from(clipboard?.items || []);
    const fromItems = items.filter(item => item.kind === 'file').map(item => item.getAsFile()).filter(Boolean);
    const files = fromItems.length ? fromItems : Array.from(clipboard?.files || []);
    const images = files.filter(file => file.size > 0 && extensions.has(file.type));
    const stamp = now.toISOString().slice(0, 19).replace(/[:T]/g, '-');
    const named = images.map((file, index) => {
        const filename = `剪贴板截图-${stamp}-${number + index + 1}.${extensions.get(file.type)}`;
        return new File([file], filename, { type: file.type, lastModified: now.getTime() });
    });
    return { files: named, skipped: files.length - images.length };
}
