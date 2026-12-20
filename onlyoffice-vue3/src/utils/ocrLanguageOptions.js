/** 统一即时识别与可搜索 PDF 的本地模型选择。@author WangYunL */
export const defaultOcrLanguage = 'chi_sim+eng';

export const ocrLanguageOptions = [
    { value: defaultOcrLanguage, label: '中英混合' },
    { value: 'eng', label: '英文' },
    { value: 'chi_sim', label: '简体中文' }
];
