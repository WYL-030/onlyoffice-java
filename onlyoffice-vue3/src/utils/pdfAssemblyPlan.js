import { pdfPageRangeLimit } from './pdfPageRanges.js';

export const pdfPlanFileLimit = 128 * 1024;
const kind = 'onlyoffice-pdf-pages';
const planVersion = 1;
const fileId = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const digest = /^[0-9a-f]{64}$/;
const papers = ['A4', 'A3', 'LETTER'];
const positions = ['TOP_LEFT', 'TOP_CENTER', 'TOP_RIGHT', 'BOTTOM_LEFT', 'BOTTOM_CENTER', 'BOTTOM_RIGHT'];
const flags = ['preserveNavigation', 'groupBookmarks', 'printedContents', 'duplexFront', 'numberPages',
    'uniformPaper', 'reverseBack', 'appendRemaining'];

/** 文件只保存复现清单所需的标识、版本和配置。@author WangYunL */
export function serializePdfAssemblyPlan(rows, settings) {
    return JSON.stringify({
        kind, version: planVersion, settings,
        groups: rows.map(({ blank, file, revision, pageCount, range, rotation, title }) => blank
            ? { blank: { ...blank }, title: title ?? '' }
            : { id: file.id, sourceName: file.name, revision, pageCount, range, rotation, title: title ?? '' })
    }, null, 2);
}

function fail() { throw new Error('文件不是有效的 PDF 整理方案，或使用了不支持的方案版本。'); }

function booleanFields(data, keys) {
    return Object.fromEntries(keys.map(key => {
        if (typeof data?.[key] !== 'boolean') fail();
        return [key, data[key]];
    }));
}

function textField(value, length) {
    if (typeof value !== 'string' || value.length > length) fail();
    return value;
}

function numericInput(value) {
    if (value !== '' && !Number.isFinite(value)) fail();
    return value;
}

function option(value, allowed) {
    if (!allowed.includes(value)) fail();
    return value;
}

function readSettings(data) {
    if (!data?.paperLayout || !data.pageNumbers) fail();
    const { paperLayout, pageNumbers } = data;
    return {
        name: textField(data.name, 200),
        outputMode: option(data.outputMode, ['merge', 'interleave', 'split']),
        // 旧版方案在缺少拆分选项时恢复按来源组拆分。@author WangYunL
        splitByCount: option(data.splitByCount ?? false, [true, false]),
        pagesPerPart: numericInput(data.pagesPerPart ?? 1),
        ...booleanFields(data, flags),
        paperLayout: {
            paper: option(paperLayout.paper, papers),
            orientation: option(paperLayout.orientation, ['AUTO', 'PORTRAIT', 'LANDSCAPE']),
            marginMm: numericInput(paperLayout.marginMm)
        },
        pageNumbers: {
            start: numericInput(pageNumbers.start),
            position: option(pageNumbers.position, positions),
            format: option(pageNumbers.format, ['NUMBER', 'FRACTION']),
            ...booleanFields(pageNumbers, ['skipFirst', 'continuous'])
        }
    };
}

function readGroup(row) {
    if (!row || typeof row !== 'object') fail();
    const title = textField(row.title, 320);
    if (row.blank) {
        return { title, blank: {
            count: numericInput(row.blank.count),
            paper: option(row.blank.paper, [...papers, 'PREVIOUS', 'NEXT']),
            ...booleanFields(row.blank, ['landscape'])
        } };
    }
    if (typeof row.id !== 'string' || !fileId.test(row.id)
        || typeof row.revision !== 'string' || !digest.test(row.revision)
        || !Number.isSafeInteger(row.pageCount) || row.pageCount < 1) fail();
    return { title, id: row.id, sourceName: textField(row.sourceName ?? '', 320), revision: row.revision, pageCount: row.pageCount,
        range: textField(row.range, pdfPageRangeLimit), rotation: option(row.rotation, [0, 90, 180, 270]) };
}

/** 读取已知字段，不让导入文件覆盖组件状态或包含自定义执行指令。@author WangYunL */
export function readPdfAssemblyPlan(text) {
    let data;
    try {
        data = JSON.parse(text);
    } catch {
        fail();
    }
    if (data?.kind !== kind || data.version !== planVersion
        || !Array.isArray(data.groups) || data.groups.length < 1 || data.groups.length > 20) fail();
    return { settings: readSettings(data.settings), groups: data.groups.map(readGroup) };
}
