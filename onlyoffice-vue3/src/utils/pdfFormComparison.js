import { loadPdfApi, pdfAllowsContentCopy } from './pdfPreviewViewer.js';

const types = {
    text: '文本', checkbox: '复选框', radiobutton: '单选按钮', combobox: '下拉框',
    listbox: '列表框', button: '按钮', signature: '签名栏'
};

async function readForm(pdf, signal) {
    const fields = await pdf.getFieldObjects();
    signal.throwIfAborted();
    const widgets = new Map();
    let partial = false;
    if (!fields?.size) return { fields: new Map(), widgets, partial };
    for (let number = 1; number <= pdf.numPages; number++) {
        try {
            const page = await pdf.getPage(number);
            signal.throwIfAborted();
            const annotations = await page.getAnnotations({ intent: 'display' });
            for (const item of annotations) {
                if (item.subtype === 'Widget') widgets.set(item.id, { item, number });
            }
        } catch {
            signal.throwIfAborted();
            partial = true;
        }
        signal.throwIfAborted();
    }
    const terminal = new Map();
    for (const [name, objects] of fields) {
        const entries = objects.filter(object => Object.hasOwn(types, object.type));
        if (entries.length) terminal.set(name, entries);
    }
    return { fields: terminal, widgets, partial };
}

function metadata(form, name) {
    return (form.fields.get(name) || []).map(field => {
        const found = form.widgets.get(field.id);
        const fallbackPage = Number.isInteger(field.page) && field.page >= 0 ? field.page + 1 : null;
        return { field, annotation: found?.item, page: found?.number || fallbackPage };
    });
}

function distinct(values) {
    return [...new Set(values.filter(value => value !== null && value !== undefined && value !== ''))].sort();
}

function valueText(value) {
    if (Array.isArray(value)) return value.length > 1 ? JSON.stringify(value) : valueText(value[0]);
    return value == null ? '' : String(value);
}

function optionText(option) {
    return option.displayValue === option.exportValue ? valueText(option.displayValue)
        : `${valueText(option.displayValue)}（${valueText(option.exportValue)}）`;
}

/** 同名控件视为一个逻辑字段，展示当前值、默认值、选项和可读设置。@author WangYunL */
function describe(entries, masked) {
    const props = [
        ['类型', entry => types[entry.field.type]],
        ['当前值', ({ field, annotation }) => masked ? '已隐藏' : valueText(annotation?.fieldValue ?? field.value)],
        ['默认值', ({ field, annotation }) => masked ? '已隐藏' : valueText(annotation?.defaultFieldValue ?? field.defaultValue)],
        ['选项', ({ field }) => field.items?.map(optionText).join('\n') || valueText(field.exportValues)],
        ['必填', ({ annotation }) => annotation?.required ? '是' : ''],
        ['设置', ({ field }) => [
            field.editable === false ? '只读' : '',
            field.hidden ? '隐藏' : '', field.multiline ? '多行' : '', field.multipleSelection ? '多选' : '',
            field.password ? '密码字段' : '', field.charLimit ? `最多 ${field.charLimit} 字符` : ''
        ].filter(Boolean).join('、')]
    ];
    const pages = [...new Set(entries.map(entry => entry.page).filter(Boolean))].sort((a, b) => a - b);
    return {
        entries: props.map(([label, extract]) => ({ label, values: distinct(entries.map(extract)) })),
        pages,
        count: entries.length
    };
}

function compareField(name, original, revised, pairedPages) {
    const a = metadata(original, name);
    const b = metadata(revised, name);
    const masked = [...a, ...b].some(({ field }) => field.password);
    const left = describe(a, masked);
    const right = describe(b, masked);
    const requiredKnown = [...a, ...b].every(({ annotation }) => typeof annotation?.required === 'boolean');
    const details = left.entries.map(({ label, values }, index) => {
        const other = right.entries[index].values;
        const changed = (label !== '必填' || requiredKnown) && JSON.stringify(values) !== JSON.stringify(other);
        return { label, left: values.join('\n'), right: other.join('\n'), changed };
    }).filter(item => item.left || item.right);
    const mapped = left.pages.map(page => pairedPages.get(page)).sort((x, y) => x - y);
    const locationsChanged = !original.partial && !revised.partial && left.pages.length > 0 && right.pages.length > 0
        && JSON.stringify(mapped) !== JSON.stringify(right.pages);
    const uncertain = masked || [...a, ...b].some(({ field, annotation }) => field.numItems > 1 && !annotation);
    const changed = locationsChanged || left.count !== right.count || details.some(item => item.changed);
    const status = !a.length ? '新增' : !b.length ? '删除' : changed ? '修改' : uncertain ? '待核对' : '相同';
    return { name, status, uncertain, details, left, right, locationsChanged };
}

/** 只读比较 AcroForm 快照，密码值和表单动作不进入展示数据。@author WangYunL */
export async function comparePdfForms(documents, pagePairs, signal) {
    const [api, originalPermissions, revisedPermissions] = await Promise.all([
        loadPdfApi(), documents.left.getPermissions(), documents.right.getPermissions()
    ]);
    signal.throwIfAborted();
    if (![originalPermissions, revisedPermissions].every(flags => pdfAllowsContentCopy(api, flags))) return { restricted: true };
    const [original, revised] = await Promise.all([readForm(documents.left, signal), readForm(documents.right, signal)]);
    const names = [...new Set([...original.fields.keys(), ...revised.fields.keys()])].sort((a, b) => a.localeCompare(b));
    const pairedPages = new Map(pagePairs.filter(pair => pair.left && pair.right).map(pair => [pair.left, pair.right]));
    return { partial: original.partial || revised.partial, rows: names.map(name => compareField(name, original, revised, pairedPages)) };
}
