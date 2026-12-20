const entities = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };

/** 离线报告把名称、筛选条件与文档内容转换为纯文本节点。@author WangYunL */
export function escapeHtml(value) {
    return String(value ?? '').replace(/[&<>"']/g, character => entities[character]);
}
