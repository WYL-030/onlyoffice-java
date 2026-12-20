/** 比较、定位、表名读取和导出始终引用同一对现稿或归档稿。@author WangYunL */
export function workbookComparisonSources(comparison) {
    const { originalFileId, revisedFileId, originalRevisionId, revisedRevisionId } = comparison;
    return { originalId: originalFileId, revisedId: revisedFileId, originalRevisionId, revisedRevisionId };
}

/** 同文件的不同版本按两份工作簿比较，原有同版本配对行为保持一致。@author WangYunL */
export function isSameWorkbookVersion(comparison) {
    return comparison.originalFileId === comparison.revisedFileId
        && (comparison.originalRevisionId || '') === (comparison.revisedRevisionId || '');
}
