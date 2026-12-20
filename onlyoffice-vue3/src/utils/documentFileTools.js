import { isImageDocument } from './documentFormats.js';

/** 文件行菜单与按文件查找共用名称、命令、图标和格式限制。@author WangYunL */
const officeTools = [
    { key: 'office-properties', label: 'Office 属性检查', icon: 'review', terms: '元数据 作者 标题 属性 检查' },
    { key: 'office-images', label: '导出内嵌图片', icon: 'image', terms: '图片 导出 提取 zip' }
];

// 跨格式预览工具只登记一次，候选文件仍按真实类型和当前权限过滤。@author WangYunL 2026-12-20
const textCounts = { key: 'text-counts', label: '原文字数统计', icon: 'text', formats: 'TXT CSV', terms: '全文 字符 选区 行数 汉字 文本 txt csv' };
const cropTools = [
    { key: 'image-crop', label: '裁剪与调整图片尺寸', icon: 'image', formats: 'PNG JPG JPEG GIF WebP',
        terms: '图片裁剪 图片转pdf 选区 转换 缩放 调整尺寸 另存 图片识别 识别选区文字 局部 OCR' }
];
const formatTools = {
    csv: [{ key: 'csv-table', label: 'CSV 表格查找与导出', icon: 'sheet', terms: '复制命中记录 跨页 查重 去重 查找 选列 导出 Excel TSV' }],
    docx: [
        { key: 'word-md-zip', label: 'Word 导出图文 Markdown', icon: 'download', terms: 'markdown 含图片 正文 知识库 md zip' },
        { key: 'word-review-clean', label: '生成 Word 清稿', icon: 'review', terms: '清稿 审阅 修订 批注 去除 副本' },
        { key: 'word-outline', label: 'Word 文档大纲', icon: 'list', terms: '章节 标题 书签 图片说明 替代文字 超链接 域 批注 控件 字数 正文统计' },
        { key: 'word-literal-replace', label: '正文文字替换副本', icon: 'replace', terms: '查找替换 删除 项目名称 术语 字符串' },
        { key: 'word-fonts', label: 'Word 字体清单', icon: 'text', terms: 'DOCX 字体 主题字体 字体声明 东亚字体 中文 样式 嵌入' },
        { key: 'compare-as-original', label: '以此为原稿比较', icon: 'layers', terms: '对比 比较 差异 原稿' },
        { key: 'recent-comparison', label: '该文件的比较记录', icon: 'history', terms: '最近 历史 对比 差异' }
    ],
    xlsx: [
        { key: 'trim-spaces', label: '清理空格', icon: 'sheet', terms: 'Excel 去空格 首尾空格 全角空格 合并连续空格 trim 数据清洗' },
        { key: 'workbook-values-copy', label: '生成数值副本', icon: 'copy', terms: '结果 缓存 公式转数值' },
        { key: 'inspect-workbook-formulas', label: '公式检查', icon: 'formula', terms: '计算 错误 公式 外部引用' },
        { key: 'inspect-workbook-names', label: '名称检查', icon: 'tag', terms: '自定义名称 定义名称 命名区域' },
        { key: 'inspect-workbook-validations', label: '数据验证检查', icon: 'review', terms: '校验 验证 数据有效性 下拉列表 输入规则' },
        { key: 'inspect-workbook-conditions', label: '条件格式检查', icon: 'filter', terms: '条件格式 高亮 规则 重叠' },
        { key: 'inspect-workbook-links', label: '链接检查', icon: 'link', terms: '超链接 外链 地址' },
        { key: 'inspect-workbook-comments', label: '批注检查', icon: 'comment', terms: '评论 备注 讨论' },
        { key: 'inspect-workbook-structure', label: '工作簿结构检查', icon: 'sheet',
            terms: '工作表 表头 查重 重复行 必填列检查 缺值 列值分布 频率 冻结 窗格 隐藏 行列 标签颜色 标签配色 清空录入区 空白填报 清除常量 CSV 数据导出' },
        { key: 'inspect-workbook-print', label: '打印检查', icon: 'printer', terms: '打印 排版 页面 重复打印标题 分页' }
    ],
    pptx: [
        // 选页生成独立的 PPTX，不依赖放映时隐藏页面。@author WangYunL 2026-12-20
        { key: 'extract-slides', label: '提取幻灯片', icon: 'slides', terms: 'PPTX 选页 导出 拆分 重排 可编辑 独立副本' },
        { key: 'inspect-presentation', label: '放映前检查', icon: 'slides', terms: '预检 放映显隐 标题 替代文字 幻灯片' },
        // 文件工具与全局工具共用讲义入口，支持按导出格式检索。@author WangYunL 2026-12-19
        { key: 'presentation-handout', label: '导出幻灯片讲义', icon: 'slides', terms: '导出 文字提纲 markdown 讲义 pdf Word docx 演讲者备注 讲稿' },
        { key: 'presentation-notes-copy', label: '去除演讲者备注', icon: 'copy', terms: '讲稿 备注 去除 副本' },
        { key: 'presentation-playback-copy', label: '放映设置副本', icon: 'slides', terms: '循环 播放 旁白 动画 换片计时' },
        { key: 'presentation-timings', label: '放映计时清单', icon: 'slides', terms: '换片时间 自动换片 点击 延迟 轮播 计时 csv' },
        { key: 'presentation-fonts', label: '字体清单', icon: 'text', terms: '字体 缺失 替换' },
        { key: 'presentation-media', label: '提取内嵌音视频', icon: 'download', terms: '下载 音频 视频 媒体' }
    ],
    pdf: [
        { key: 'searchable-pdf', label: '生成可搜索 PDF', icon: 'scan', terms: 'ocr 扫描 文字层 图片识别 搜索' },
        { key: 'annotate-pdf', label: '批注并另存', icon: 'comment', terms: 'PDF 高亮 文字批注 手绘 副本' },
        { key: 'pdf-link-copy', label: '取消外链副本', icon: 'link', terms: 'PDF 去除外链 网址 超链接 外部跳转 链接' },
        { key: 'pdf-annotation-flatten', label: '批注固定副本', icon: 'comment', terms: 'PDF 批注固定 标记 打印 高亮 手绘 文字批注 扁平化' },
        { key: 'pdf-review-cleanup', label: '清理审阅批注副本', icon: 'comment', terms: 'PDF 删除批注 清除批注 审阅 讨论 便签 手绘 弹窗 清稿' },
        { key: 'pdf-print-preferences', label: '打印设置副本', icon: 'printer', terms: 'PDF 默认打印 打印预设 单双面 缩放 纸盒 份数 页段' },
        { key: 'pdf-initial-view', label: '打开方式副本', icon: 'pages', terms: 'PDF 打开页 首页 整页 页宽 页面布局 书签目录 缩略图 阅读方向 打开位置' },
        { key: 'share-pdf', label: '创建限时分享', icon: 'link', terms: 'PDF 分享 共享 外发 到期' }
    ]
};

const formatLabels = { docx: 'DOCX Word', xlsx: 'XLSX Excel', pptx: 'PPTX PowerPoint', pdf: 'PDF', csv: 'CSV' };

/** 全局工具可以先按格式术语查找，再绑定文件库里的实际来源。@author WangYunL */
export const globalFileTools = [
    textCounts, ...cropTools,
    ...officeTools.map(tool => ({ ...tool, formats: 'DOCX Word XLSX Excel PPTX PowerPoint' })),
    ...Object.entries(formatTools).flatMap(([format, tools]) => tools.map(tool => ({ ...tool, formats: formatLabels[format] })))
];

export const documentFileToolKeys = globalFileTools.map(tool => tool.key);

/**
 * 根据文件权限和类型返回可用工具，图片、原文与 CSV 表格使用对应的预览入口。
 * @param {object} file 文件库元数据。
 * @returns {Array<object>} 适用于该文件的工具列表。
 * @author WangYunL 2026-12-20
 */
export function documentFileTools(file) {
    if (!file?.fileManagementAllowed) return [];
    if (isImageDocument(file.fileType)) return cropTools;
    if (file.fileType === 'txt') return [textCounts];
    if (file.fileType === 'csv') return [textCounts, ...formatTools.csv];
    const tools = Object.hasOwn(formatTools, file.fileType) ? formatTools[file.fileType] : [];
    return ['docx', 'xlsx', 'pptx'].includes(file.fileType) ? [...officeTools, ...tools] : tools;
}
