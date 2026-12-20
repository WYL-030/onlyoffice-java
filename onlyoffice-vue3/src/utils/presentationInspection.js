import { encode, request } from '@/api/http.js';
import { encodeComparisonCsv } from './comparisonExportFiles.js';
import { readPresentationSlideMap, validNotes, validSlideLinks } from './presentationComparison.js';

/** 检查数据与渲染 PDF 从同一响应读取，避免换版后问题标记落到其它页。@author WangYunL */
export async function loadPresentationInspection(fileId, signal, includeNotes = false, includeLinks = false) {
    const notesQuery = includeNotes ? '&includeNotes=true' : '';
    const linksQuery = includeLinks ? '&includeLinks=true' : '';
    const { blob, headers } = await request('onlyoffice/conversion/' + encode(fileId) + '/presentation-comparison?includeInspection=true' + notesQuery + linksQuery,
        { binary: true, includeHeaders: true, signal });
    const pages = readPresentationSlideMap(headers.get('X-Office-Slide-Map'));
    const multipart = new Response(blob, { headers: { 'Content-Type': headers.get('Content-Type') || '' } });
    const fields = await multipart.formData();
    const preview = fields.get('preview');
    const document = fields.get('inspection');
    if (!(preview instanceof Blob && preview.type === 'application/pdf' && document instanceof Blob)) {
        throw new Error('检查清单或幻灯片预览缺失，请重试。');
    }
    const findings = JSON.parse(await document.text());
    if (!Array.isArray(findings) || findings.length !== pages.length || !findings.every(page => validPage(page, pages))) {
        throw new Error('检查清单与幻灯片页序不符，请重试。');
    }
    const notes = includeNotes ? await readNotes(fields.get('notes'), pages.length) : null;
    const links = includeLinks ? await readLinks(fields.get('links'), pages.length) : null;
    signal.throwIfAborted();
    const data = new Uint8Array(await preview.arrayBuffer());
    signal.throwIfAborted();
    return { data, revision: headers.get('X-Office-Presentation-Revision'), pages: pages.map((page, index) => ({ ...findings[index], ...page, number: index + 1,
        note: notes?.[index], linkInventory: links?.[index] })) };
}

/** 批量核对只接收原稿清单及讲稿状态，画布预览由单份检查按需加载。@author WangYunL */
export async function loadPresentationInspectionReport(fileId, signal) {
    const report = await request('onlyoffice/conversion/' + encode(fileId) + '/presentation-inspection-report', { signal });
    const slides = readPresentationSlideMap(report?.slideMap);
    const { inspection, hasNotes, revision } = report;
    if (!Array.isArray(inspection) || inspection.length !== slides.length || !inspection.every(page => validPage(page, slides))
        || !Array.isArray(hasNotes) || hasNotes.length !== slides.length || !hasNotes.every(value => typeof value === 'boolean')
        || typeof revision !== 'string' || !/^[0-9a-f]{64}$/.test(revision)) {
        throw new Error('检查清单与幻灯片页序不符，请重试。');
    }
    return { revision, pages: slides.map((slide, i) => ({ ...inspection[i], ...slide, number: i + 1, hasNotes: hasNotes[i] })) };
}

/** 链接源页与预览同源，目标页号也限制在本次快照内。@author WangYunL */
async function readLinks(part, size) {
    const result = part instanceof Blob ? JSON.parse(await part.text()) : null;
    if (!Array.isArray(result) || result.length !== size || !result.every(slide => validSlideLinks(slide, size))) {
        throw new Error('链接清单与幻灯片页序不符，请重试。');
    }
    return result;
}

export function presentationLinks(page, kind, targetPage = 0) {
    return (page.linkInventory?.links || []).filter(({ target }) => {
        const rightKind = kind === 'all' || (kind === 'internal' && target.slide > 0)
            || (kind === 'external' && target.uri) || (kind === 'other' && !target.slide && !target.uri);
        return rightKind && (!targetPage || target.slide === targetPage);
    });
}

export function presentationLinkTarget(target) {
    if (target.slide) return '第 ' + target.slide + ' 张' + (target.slideTitle ? ' · ' + target.slideTitle : '');
    return target.uri || (target.unresolved ? '链接目标无法确认' : target.action || '未保存目标');
}

/** 外部地址按原始文字导出，CSV 沿用公式保护。@author WangYunL */
export function presentationLinksCsv(pages, kind, targetPage = 0) {
    const rows = [['来源幻灯片', '来源标题', '对象', '对象位置', '触发方式', '显示文字', '目标页', '目标或动作', '提示', '链接节选']];
    for (const page of pages) {
        for (const link of presentationLinks(page, kind, targetPage)) {
            rows.push([page.number, page.title, link.owner, link.position, link.trigger === 'hover' ? '悬停' : '单击', link.label,
                link.target.slide || '', presentationLinkTarget(link.target), link.target.tooltip,
                page.linkInventory.count > page.linkInventory.links.length ? '是' : '否']);
        }
    }
    return encodeComparisonCsv(rows);
}

/** 备注与问题清单共用同一个 PDF 快照和源页顺序。@author WangYunL */
async function readNotes(part, size) {
    const result = part instanceof Blob ? JSON.parse(await part.text()) : null;
    if (!Array.isArray(result) || result.length !== size || !result.every(validNotes)) {
        throw new Error('讲稿与幻灯片页序不符，请重试。');
    }
    return result;
}

export function hasPresentationNote(note) {
    return Boolean(note && (note.truncated || /[^\s\p{Cf}]/u.test(note.text)));
}

/** 讲稿 CSV 与问题清单分别生成，保留源页顺序和节选提示。@author WangYunL */
export function presentationNoteCsv(pages) {
    const rows = [['幻灯片序号', '标题', '页状态', '讲稿状态', '演讲者备注', '讲稿节选']];
    for (const page of pages) {
        const present = hasPresentationNote(page.note);
        rows.push([page.number, page.title, page.hidden ? '隐藏' : '可放映', present ? '已有讲稿' : '缺少讲稿',
            present ? page.note.text : '', page.note?.truncated ? '是' : '否']);
    }
    return encodeComparisonCsv(rows);
}

/** 逐页讲稿保留幻灯片源序号和段落，空稿与节选均在对应页注明。@author WangYunL */
export function presentationNotesText(fileName, pages) {
    const sections = pages.map(page => {
        const title = page.title?.replace(/\s+/gu, ' ').trim() || '无标题';
        const heading = `第 ${page.number} 张 · ${title}${page.hidden ? '（隐藏）' : ''}`;
        const text = hasPresentationNote(page.note) ? page.note.text.replace(/\r\n?/gu, '\n').trim() : '';
        const body = text || (page.note?.truncated ? '' : '未填写讲稿');
        return [heading, body, page.note?.truncated ? '［讲稿节选］' : ''].filter(Boolean).join('\n');
    });
    return [fileName, ...sections].join('\n\n') + '\n';
}

/** 对象结构和媒体依赖问题分别支持筛选、对象定位和 CSV。@author WangYunL */
export const findingTypes = {
    outside: '对象越界', placeholder: '空占位符', alt: '图片缺少替代文字',
    'chart-alt': '图表缺少替代文字', 'diagram-alt': 'SmartArt 缺少替代文字',
    'table-header': '表格未设置标题行', 'table-header-blank': '表格标题行含空白列', 'table-merged': '表格含合并单元格',
    'media-external': '媒体链接到外部文件', 'media-missing': '媒体引用缺失',
    'broken-link': '链接目标缺失', 'hidden-link': '链接跳到隐藏页', 'missing-note': '缺少讲稿',
    'missing-title': '缺少标题', 'duplicate-title': '标题重复'
};

/** 使用源文件完整标题的规范化摘要，避免把相同开头的长标题误判为重复。@author WangYunL */
export function presentationTitleFindings(pages) {
    const groups = new Map();
    const issues = new Map();
    for (const page of pages) {
        if (!page.titleKey || !/[^\s\p{Cf}]/u.test(page.title)) {
            issues.set(page.number, { code: 'missing-title', name: '幻灯片标题', path: '' });
            continue;
        }
        const group = groups.get(page.titleKey) || [];
        group.push(page.number);
        groups.set(page.titleKey, group);
    }
    for (const group of groups.values()) {
        if (group.length < 2) continue;
        for (const number of group) {
            const others = group.filter(page => page !== number);
            issues.set(number, { code: 'duplicate-title', name: '幻灯片标题', path: '',
                detail: '同名源页：第 ' + others.join('、') + ' 张' });
        }
    }
    return issues;
}

export function findingLabel(item) {
    if (item.code === 'outside') return item.box?.beyond ? '完全在页外' : '部分超出页面';
    return findingTypes[item.code] || '';
}

/** 搜索已加载的问题字段，关键词可以分别命中标题、对象和问题说明。@author WangYunL */
export function matchesPresentationFinding(page, item, words) {
    if (!words.length) return true;
    const text = [page.title, findingLabel(item), item.name, item.path, item.detail].join('\n').normalize('NFKC').toLocaleLowerCase();
    return words.every(word => text.includes(word));
}

/** 讲义使用当前实际命中问题的源页及对应快照，省略仅含节选提示的页。@author WangYunL */
export function presentationIssueHandoutSelection(pages, revision) {
    const matched = pages.filter(page => page.visibleFindings.length);
    return {
        pages: matched.map(page => page.number),
        revision,
        includeHidden: matched.some(page => page.hidden)
    };
}

/** 目标源页号需要在同一快照中存在并对应隐藏页。@author WangYunL */
function validPage(page, slides) {
    return typeof page?.title === 'string' && Array.isArray(page.findings) && page.findings.length <= 100
        && Number.isInteger(page.count) && page.count >= page.findings.length
        && page.findings.every(item => validFinding(item, slides));
}

function validFinding(item, slides) {
    if (!item || !Object.hasOwn(findingTypes, item.code) || typeof item.path !== 'string' || typeof item.name !== 'string') return false;
    if (item.detail != null && typeof item.detail !== 'string') return false;
    if (item.targetPage != null && (item.code !== 'hidden-link' || !Number.isInteger(item.targetPage)
        || !slides[item.targetPage - 1]?.hidden)) return false;
    const box = item.box;
    if (!box) return item.code !== 'outside';
    return [box.left, box.top, box.right, box.bottom].every(Number.isFinite)
        && box.left <= box.right && box.top <= box.bottom && typeof box.beyond === 'boolean';
}

/** CSV 保留来源、目标的独立页号及筛选范围，超出的记录在对应页另行标明。@author WangYunL */
export function inspectionCsv(pages, issueLink) {
    return encodeComparisonCsv([inspectionColumns, ...inspectionRows(pages, issueLink)]);
}

const inspectionColumns = ['幻灯片序号', '标题', '页状态', '检查项', '对象', '对象位置', '说明', '链接目标页', '问题定位链接'];

/** 真实问题保留定位地址，节选提示行的地址列留空。@author WangYunL */
function inspectionRows(pages, issueLink) {
    const rows = [];
    for (const page of pages) {
        const state = page.hidden ? '隐藏' : '可放映';
        for (const item of page.visibleFindings) {
            rows.push([page.number, page.title, state, findingLabel(item), item.name, item.path, item.detail ?? '',
                item.targetPage ?? '', issueLink?.(page, item) || '']);
        }
        if (page.partial) rows.push([page.number, page.title, state, '部分问题待核对', '', '', '', '', '']);
    }
    return rows;
}

/** 批量结果默认核对标题和讲稿状态，隐藏页重新分组时不发起请求。@author WangYunL */
export function presentationBatchPages(pages, includeHidden, kind) {
    const scope = pages.filter(page => includeHidden || !page.hidden);
    const titleIssues = presentationTitleFindings(scope);
    return scope.map(page => {
        const extra = [];
        const title = titleIssues.get(page.number);
        if (title) extra.push(title);
        if (!page.hasNotes) extra.push({ code: 'missing-note', name: '演讲者备注', path: '' });
        const visibleFindings = [...page.findings, ...extra].filter(item => kind === 'all' || item.code === kind);
        return { ...page, visibleFindings, partial: page.count > page.findings.length,
            total: kind === 'all' ? page.count + extra.length : visibleFindings.length };
    });
}

/** 下载包含文件身份、检查结果、问题明细及单份失败原因的汇总表。@author WangYunL */
export function presentationBatchCsv(files, issueLink) {
    return encodeComparisonCsv(presentationBatchRows(files, issueLink));
}

/** 归档交给服务端逐字段编码，同时复用当前清单的列和值。@author WangYunL */
export function presentationBatchRows(files, issueLink) {
    const rows = [['文件名', '文件标识', '检查结果', ...inspectionColumns]];
    for (const row of files) {
        const prefix = [row.file.name, row.file.id, row.status];
        const details = inspectionRows(row.pages, (page, item) => issueLink?.(row, page, item));
        if (details.length) rows.push(...details.map(detail => [...prefix, ...detail]));
        else rows.push([...prefix, '', '', '', '', '', '', row.error || '', '', '']);
    }
    return rows;
}
