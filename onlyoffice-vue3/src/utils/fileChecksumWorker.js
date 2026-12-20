/** 在独立 Worker 内读取文件并计算 SHA-256，文件内容留在浏览器。@author WangYunL */
self.onmessage = async ({ data: file }) => {
    try {
        const bytes = await file.arrayBuffer();
        const digest = await crypto.subtle.digest('SHA-256', bytes);
        const sha256 = Array.from(new Uint8Array(digest), value => value.toString(16).padStart(2, '0')).join('');
        self.postMessage({ sha256 });
    } catch {
        self.postMessage({ error: '无法读取文件或计算 SHA-256，请重新选择文件。' });
    }
};
