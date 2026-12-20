const format = 'onlyoffice-workspace-csv-import';
const version = 1;
const encodings = ['UTF-8', 'GB18030', 'UTF-16LE', 'UTF-16BE'];
const separators = ['comma', 'tab', 'semicolon', 'pipe'];
const fingerprint = /^[a-f0-9]{64}$/u;
export const csvImportPlanSizeLimit = 16 * 1024;

function range(value, max) {
    return Number.isInteger(value) && value > 0 && value <= max;
}

function validColumns(values, width) {
    return Array.isArray(values) && values.length <= width
        && new Set(values).size === values.length && values.every(value => range(value, width));
}

/** 导出配置仅含解析方式、源列序号和表头校验值。@author WangYunL */
export function makeCsvExcelImportPlan({ encoding, separator, firstRow, header, strictRecordWidths, columns,
    headerFingerprint, columnOrder, numeric }) {
    return { format, version, encoding, separator, firstRow, header, strictRecordWidths, columns, columnOrder: [...columnOrder],
        numericColumns: columnOrder.filter(column => numeric.has(column)), headerFingerprint: header ? headerFingerprint : null };
}

/** 仅识别本工具的版本化配置，读出的值不会带入文件路径、单元格或运行数据。@author WangYunL */
export function readCsvExcelImportPlan(raw) {
    let plan;
    try {
        plan = JSON.parse(raw.replace(/^\uFEFF/u, ''));
    } catch {
        throw new Error('导入方案不是有效的 JSON 文件。');
    }
    if (plan?.format !== format || plan.version !== version) throw new Error('无法识别此 CSV 导入方案的格式或版本。');
    const { encoding, separator, firstRow, header, strictRecordWidths, columns, columnOrder, numericColumns, headerFingerprint } = plan;
    const validSettings = encodings.includes(encoding) && separators.includes(separator) && range(firstRow, 20000)
        && typeof header === 'boolean' && typeof strictRecordWidths === 'boolean' && range(columns, 128);
    if (!validSettings || !validColumns(columnOrder, columns) || !columnOrder.length || !validColumns(numericColumns, columns)
        || !numericColumns.every(value => columnOrder.includes(value))) {
        throw new Error('导入方案的分列或数值设置无效。');
    }
    const validFingerprint = header ? typeof headerFingerprint === 'string' && fingerprint.test(headerFingerprint) : headerFingerprint === null;
    if (!validFingerprint) throw new Error('导入方案的表头校验值无效。');
    return { encoding, separator, firstRow, header, strictRecordWidths, columns, columnOrder, numericColumns, headerFingerprint };
}

/** 新数据完成预览后再确认配置兼容，不改变此前的编辑状态。@author WangYunL */
export function requireCsvExcelPlanMatch(plan, preview) {
    if (plan.columns !== preview.columns) throw new Error(`来源有 ${preview.columns} 列，与方案的 ${plan.columns} 列不一致。`);
    if (plan.header && plan.headerFingerprint !== preview.headerFingerprint) {
        throw new Error('来源表头与方案不一致，请核对表头名称和排列顺序。');
    }
}
