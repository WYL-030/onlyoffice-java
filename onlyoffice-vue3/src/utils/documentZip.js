import { encode, request } from '@/api/http.js';
import { downloadAttachment, saveDownload } from '@/utils/attachmentDownload.js';

/** 文件库和转换结果都使用原有的受权 ZIP 打包接口。@author WangYunL */
export async function downloadDocumentsZip(fileIds, filename, { includeChecksums = false } = {}) {
    const json = includeChecksums ? { fileIds, includeChecksums } : { fileIds };
    const binary = await request('documents/download-zip', { method: 'POST', json, binary: true });
    saveDownload(binary, filename);
}

/** 整目录使用服务端归档名称，保持中文名称和 ZIP 内的根目录一致。@author WangYunL */
export function downloadLibraryFolderZip(id, signal, includeChecksums = false) {
    const query = includeChecksums ? '?includeChecksums=true' : '';
    return downloadAttachment(`document-folders/${encode(id)}/download${query}`, '共享文件夹.zip', signal);
}
