/**
 * 按完整字段名建立索引，重复项标记为 null，避免静默覆盖先前的同名值。
 * @param {Array<object>} fields 当前表单字段或历史提交明细。
 * @returns {Map<string, object|null>} 每个有效字段名对应的唯一条目或重复标记。
 * @author WangYunL
 * @date 2026-12-19
 */
function indexFields(fields) {
    const entries = new Map();
    for (const field of fields) {
        const key = field?.key;
        if (typeof key === 'string' && key.trim()) entries.set(key, entries.has(key) ? null : field);
    }
    return entries;
}

/**
 * 按当前模板的选项名称显示填写值，保留无法匹配的历史选项原文。
 * @param {unknown} value 当前值或历史值。
 * @param {Map<string, string>} options 选项导出值到显示名称的映射。
 * @returns {string} 供用户逐项核对的值。
 * @author WangYunL
 * @date 2026-12-19
 */
function displayValue(value, options) {
    if (value == null || value === '' || (Array.isArray(value) && !value.length)) return '（空）';
    if (typeof value === 'boolean') return value ? '已勾选' : '未勾选';
    if (Array.isArray(value) && value.every(item => typeof item === 'string')) {
        return value.map(item => options.get(item) || item).join('、');
    }
    if (typeof value === 'string') return options.get(value) || (value.trim() ? value : '（空白）');
    return JSON.stringify(value);
}

/**
 * 比较当前值与兼容的历史值，多选项以所选集合为准。
 * @param {unknown} current 当前填写值。
 * @param {string|string[]|boolean} previous 已通过字段类型校验的历史值。
 * @returns {boolean} 两次填写的内容是否相同。
 * @author WangYunL
 * @date 2026-12-19
 */
function sameValue(current, previous) {
    if (!Array.isArray(previous) || !Array.isArray(current)) return current === previous;
    const selected = new Set(current);
    return selected.size === new Set(previous).size && previous.every(item => selected.has(item));
}

/**
 * 按当前 AcroForm 字段约束检查历史值，字符串长度使用与 Java 一致的 UTF-16 代码单元。
 * @param {object} field 当前字段定义。
 * @param {unknown} value 历史提交值。
 * @param {Map<string, string>} options 当前模板允许的选项。
 * @returns {string} 无法带入的具体原因，空字符串表示通过。
 * @author WangYunL
 * @date 2026-12-19
 */
function invalidValue(field, value, options) {
    if (value == null) return '历史值为空';
    if (field.type === 'checkbox') {
        if (typeof value !== 'boolean') return '历史值与复选框类型不符';
        return field.required && !value ? '必填复选框必须勾选' : '';
    }
    if (field.type === 'choice' && field.multiple) {
        if (!Array.isArray(value) || value.some(item => typeof item !== 'string')) return '历史值与多选字段类型不符';
        if (!value.length) return '历史值为空';
        return value.every(item => options.has(item)) ? '' : '部分历史选项已失效';
    }
    if (field.type !== 'text' && field.type !== 'choice') return '此字段类型不支持带入';
    if (typeof value !== 'string') return '历史值与当前字段类型不符';
    if (!value.trim()) return '历史值为空';
    if (field.type === 'choice' && !field.editable) return options.has(value) ? '' : '历史选项已失效';
    if (!field.multiline && /[\r\n\u2028\u2029]/u.test(value)) return '当前字段不支持换行';
    if (field.maxLength > 0 && value.length > field.maxLength) return `历史值超过当前字段的 ${field.maxLength} 字符限制`;
    return '';
}

/**
 * 仅为尚未填写的空字段预选带入，保留手动清空和手动取消勾选的意图。
 * @param {object} field 含初始值和可选 touched 标记的字段定义。
 * @param {unknown} current 当前填写值。
 * @returns {boolean} 当前字段是否适合默认选中。
 * @author WangYunL
 * @date 2026-12-19
 */
function untouchedBlank(field, current) {
    if (field.touched) return false;
    if (field.type === 'checkbox') return !current && !field.value;
    return current == null || current === '' || (Array.isArray(current) && !current.length);
}

/**
 * 按当前表单顺序生成带入预览，完整字段名精确匹配，历史多选值复制后交给确认流程。
 * @param {Array<object>} fields 当前可填写字段，含 key、label、type、约束与 touched 标记。
 * @param {object|Map<string, unknown>} values 以完整字段名索引的当前填写值。
 * @param {Array<{key: string, value: unknown}>} historicalFields 已提交记录中的原始字段值。
 * @returns {Array<object>} 当前值、历史值、不可用原因、默认勾选状态和候选值。仅 reason 为空的行可带入。
 * @author WangYunL
 * @date 2026-12-19
 */
export function pdfFormReuseRows(fields, values, historicalFields) {
    const currentFields = indexFields(fields);
    const history = indexFields(historicalFields);
    const inputs = values instanceof Map ? values : new Map(Object.entries(values));
    return fields.map(field => {
        const { key } = field;
        const current = inputs.has(key) ? inputs.get(key) : field.value;
        const entry = history.get(key);
        const previous = entry?.value;
        const options = new Map((field.options || []).map(item => [item.value, item.label]));
        let reason = '';
        if (!currentFields.has(key)) reason = '当前字段缺少名称';
        else if (currentFields.get(key) === null) reason = '当前表单存在同名字段';
        else if (entry === undefined) reason = '历史记录没有同名字段';
        else if (entry === null) reason = '历史记录存在同名字段';
        else reason = invalidValue(field, previous, options);
        if (!reason && sameValue(current, previous)) reason = '与当前值相同';
        const currentText = displayValue(current, options);
        const previousText = entry ? displayValue(previous, options) : '—';
        // 两个选项名称相同时附上导出值，方便核对真实差异。@author WangYunL @date 2026-12-19
        const showCodes = !reason && field.type === 'choice' && currentText === previousText;
        return {
            key, label: field.label || key || '未命名字段',
            currentText: showCodes ? `${currentText}（${JSON.stringify(current)}）` : currentText,
            previousText: showCodes ? `${previousText}（${JSON.stringify(previous)}）` : previousText,
            reason, defaultSelected: !reason && untouchedBlank(field, current),
            value: Array.isArray(previous) ? [...previous] : previous
        };
    });
}
