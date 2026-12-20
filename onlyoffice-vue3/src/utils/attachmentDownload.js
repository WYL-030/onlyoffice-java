import { request } from '@/api/http.js';

/** 使用服务端 UTF-8 附件名称下载，同步处理页面退出后的取消。@author WangYunL */
export async function downloadAttachment(path, fallback, signal, options = {}) {
    const { blob, headers } = await request(path, { ...options, binary: true, includeHeaders: true, signal });
    if (signal.aborted) return;
    saveDownload(blob, attachmentName(headers, fallback));
}

/** 生成后预览的附件沿用相同的文件名解析。@author WangYunL */
export function attachmentName(headers, fallback) {
    const encoded = /filename\*=UTF-8''([^;]+)/i.exec(headers.get('Content-Disposition') || '')?.[1];
    return encoded ? decodeURIComponent(encoded) : fallback;
}

/** 文件库各类附件共用浏览器保存和对象地址回收。@author WangYunL */
export function saveDownload(binary, filename) {
    const url = URL.createObjectURL(binary);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.append(link);
    try {
        link.click();
    } finally {
        link.remove();
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    }
}
