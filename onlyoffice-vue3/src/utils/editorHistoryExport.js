import { saveDownload } from './attachmentDownload.js';
import { comparisonExportName, encodeComparisonCsv } from './comparisonExportFiles.js';

const sourceLabels = {
    overwrite: '覆盖保存',
    newVersion: '另存新版本',
    uploadedVersion: '本地上传',
    uploadBaseline: '上传前归档',
    checkpoint: '归档快照'
};

/** 导出时间线中可选的版本，归档识别使用摘要，选稿方向以导出时的选择为准。@author WangYunL */
export function exportEditorVersionList({ title, versions, original, revised }) {
    const header = ['时间线版本', '角色', '来源', '保存名称', '上传文件名', '保存时间', '保存时间（UTC）',
        '保存人', '文件字节数', '备注', 'SHA-256'];
    const rows = versions.map((version, index) => {
        const roles = [];
        if (original?.digest === version.digest) roles.push('原稿');
        if (revised?.digest === version.digest) roles.push('新版');
        const source = version.version ? sourceLabels[version.saveMode] || '历史归档' : '当前打开的版本';
        return [index + 1, roles.join('、'), source, version.name, version.uploadName, version.date,
            version.created, version.operator, version.size, version.note, version.digest];
    });
    const blob = new Blob([encodeComparisonCsv([header, ...rows])], { type: 'text/csv;charset=utf-8' });
    saveDownload(blob, comparisonExportName(title, '-版本清单.csv'));
}
