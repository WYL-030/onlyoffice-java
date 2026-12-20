import { ElMessageBox } from 'element-plus';
import { encode, post } from '@/api/http.js';

/** 文件库与编辑器时间线使用同样的副本命名与归档复制接口。@author WangYunL */
export async function promptRevisionCopyName(title) {
    const defaultName = title.replace(/\.[^.]+$/u, '').slice(0, 185) + '-恢复副本';
    const selection = await ElMessageBox.prompt('输入恢复后的文件名，扩展名会沿用此版本。', '恢复为新文件', {
        inputValue: defaultName, inputValidator: value => !!value?.trim() || '请输入文件名',
        confirmButtonText: '创建文件', cancelButtonText: '取消'
    }).catch(() => null);
    return selection?.value.trim() || '';
}

/** 复制已验证的归档摘要，扩展名和保存由服务端管理。@author WangYunL */
export function copyRevision({ fileId, digest }, name) {
    return post(`documents/${encode(fileId)}/versions/${encode(digest)}/copy`, { name });
}
