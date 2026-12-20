import { encode } from '@/api/http.js';

/** 报告列表与操作窗口共用的标题、接口路径和编辑参数。@author WangYunL */
export const statusLabels = {
    draft: '草稿', uploaded: '已上传', writing: '书写中', pending: '待复核',
    passed: '复核通过', rejected: '已驳回', withdrawn: '已撤回复核'
};

export function reportPath(id) {
    return `reports/${encode(id)}`;
}

export function reportEditLaunch(report) {
    return {
        title: report.title,
        source: { fileId: report.documentId },
        mode: 'edit',
        reportId: report.id,
        canSign: report.reportType === 'ngs',
        layout: 'full',
        saveMode: 'newVersion'
    };
}
