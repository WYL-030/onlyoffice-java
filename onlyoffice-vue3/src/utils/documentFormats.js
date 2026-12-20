// 与文件库上传字段和外部文档格式选择共用的扩展名。@author WangYunL
export const acceptedTypes = '.docx,.doc,.odt,.rtf,.txt,.xlsx,.xls,.ods,.csv,.pptx,.ppt,.odp,.pdf';
// 图片只从本地文件库进入快速预览，外部 Office 格式选择沿用原列表。@author WangYunL
const images = ['png', 'jpg', 'jpeg', 'gif', 'webp'];
/** 文件库可接收 EPUB，并通过分页预览或 Office 副本继续使用。@author WangYunL */
export const acceptedLibraryTypes = `${acceptedTypes},.epub,${images.map(type => '.' + type).join(',')}`;
export const isImageDocument = type => images.includes(type);
export const canQuickPreview = type => ['pdf', 'epub', 'txt', 'csv'].includes(type) || isImageDocument(type);

/** 支持 Word、工作簿或幻灯片与导出 PDF 按渲染页配对。@author WangYunL */
export function pdfComparisonFormat(left, right) {
    const office = left === 'pdf' ? right : (right === 'pdf' ? left : '');
    return ['docx', 'pptx', 'xlsx'].includes(office) ? office + '-pdf' : '';
}
// 旧格式通过现有文档服务另存为可编辑的新文件。@author WangYunL
export const editableCopyTargets = { doc: 'docx', odt: 'docx', rtf: 'docx', epub: 'docx', xls: 'xlsx', ods: 'xlsx', ppt: 'pptx', odp: 'pptx' };
