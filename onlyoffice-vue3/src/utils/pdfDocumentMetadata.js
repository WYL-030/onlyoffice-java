import { formatDate } from './format.js';
import { loadPdfApi } from './pdfPreviewViewer.js';

const standard = [
    ['Title', '标题'], ['Author', '作者'], ['Subject', '主题'], ['Keywords', '关键字'],
    ['Creator', '创建工具'], ['Producer', '生成软件'], ['CreationDate', '创建时间'], ['ModDate', '修改时间']
];

function text(value) {
    if (Array.isArray(value)) return value.map(text).filter(Boolean).join('、');
    return ['string', 'number', 'boolean'].includes(typeof value) ? String(value).trim() : '';
}

function fields(entries, prefix) {
    return entries.map(([key, label, value]) => ({ key: prefix + key, label, value: text(value) })).filter(item => item.value);
}

/** 读取已加载的 PDF，保留同名的标准、自定义和 XMP 字段各自的身份。@author WangYunL */
export async function readPdfDocumentMetadata(pdf, displayDate = formatDate) {
    const [{ info, metadata }, { PDFDateString }] = await Promise.all([pdf.getMetadata(), loadPdfApi()]);
    const custom = info.Custom instanceof Map ? [...info.Custom] : Object.entries(info.Custom || {});
    const namedFields = entries => entries.map(([key, value]) => [key, key, value]);
    const standardFields = standard.map(([key, label]) => {
        const date = key.endsWith('Date') ? PDFDateString.toDateObject(info[key]) : null;
        return [key, label, date ? displayDate(date) : info[key]];
    });
    return {
        pages: pdf.numPages,
        version: info.PDFFormatVersion,
        fields: [...fields(standardFields, 'standard:'), ...fields(namedFields(custom), 'custom:')],
        xmp: fields(namedFields(metadata ? [...metadata] : []), 'xmp:')
    };
}

function keyedFields(report) {
    const properties = [
        { key: 'pages', label: '物理页数', value: String(report.pages) },
        { key: 'version', label: 'PDF 版本', value: report.version },
        ...report.fields, ...report.xmp
    ];
    return new Map(properties.filter(field => field.value).map(field => [field.key, field]));
}

/** 专项明细和汇总共用属性差异及时间精度。@author WangYunL */
export async function comparePdfDocumentMetadata(documents) {
    const [leftReport, rightReport] = await Promise.all(['left', 'right'].map(side =>
        readPdfDocumentMetadata(documents[side], date => date.toISOString())));
    const original = keyedFields(leftReport);
    const revised = keyedFields(rightReport);
    const keys = new Set([...original.keys(), ...revised.keys()]);
    return Array.from(keys, key => {
        const left = original.get(key)?.value;
        const right = revised.get(key)?.value;
        const prefix = key.startsWith('xmp:') ? 'XMP · ' : key.startsWith('custom:') ? '自定义 · ' : '';
        const label = prefix + (original.get(key) || revised.get(key)).label;
        const status = left === right ? '' : !left ? '新增' : !right ? '删除' : '修改';
        return { key, label, left, right, status };
    });
}
