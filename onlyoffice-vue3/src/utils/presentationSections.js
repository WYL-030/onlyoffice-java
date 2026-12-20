/** 节成员使用源物理页码，同一张幻灯片只属于一个已保存的节。@author WangYunL */
export async function readPresentationSections(part, count) {
    if (!(part instanceof Blob)) return null;
    try {
        const data = JSON.parse(await part.text());
        const seen = new Set();
        return Array.isArray(data) && data.length <= 160 && data.every(item =>
            typeof item?.id === 'string' && (item.id === '' || /^[0-9a-f-]{36}$/.test(item.id))
            && typeof item.name === 'string' && item.name.length <= 241 && /^[0-9a-f]{64}$/.test(item.nameKey)
            && Array.isArray(item.pages) && item.pages.length <= count && item.pages.every(page => {
                if (!Number.isInteger(page) || page < 1 || page > count || seen.has(page)) return false;
                seen.add(page);
                return true;
            })) ? data : null;
    } catch {
        return null;
    }
}

function uniqueIndex(sections, identify) {
    const index = new Map();
    for (const section of sections) {
        const key = identify(section);
        if (key) index.set(key, index.has(key) ? null : section);
    }
    return index;
}

function pairSections(left, right, matches, identify) {
    const destinations = uniqueIndex(right, identify);
    for (const [key, before] of uniqueIndex(left, identify)) {
        const after = destinations.get(key);
        if (!before || !after) continue;
        matches.set(before, after);
        left.delete(before);
        right.delete(after);
    }
}

function withSlideIdentities(sections, side, pages) {
    return sections.map(section => {
        const identities = section.pages.map(page => pages.get(page) || `${side}:${page}`);
        return { ...section, memberKey: identities.length ? JSON.stringify([...identities].sort()) : '', sequence: JSON.stringify(identities) };
    });
}

/** 按唯一章节 ID、名称及相同页成员配对，再逐项核对成员、节内顺序和节间顺序。@author WangYunL */
export function comparePresentationSections(original, revised, pairs) {
    if (!original || !revised) return null;
    const linked = pairs.filter(pair => pair.left && pair.right);
    const before = withSlideIdentities(original, 'left', new Map(linked.map(pair => [pair.left, pair.id])));
    const after = withSlideIdentities(revised, 'right', new Map(linked.map(pair => [pair.right, pair.id])));
    const left = new Set(before);
    const right = new Set(after);
    const matches = new Map();
    pairSections(left, right, matches, section => section.id);
    pairSections(left, right, matches, section => section.name && section.nameKey);
    pairSections(left, right, matches, section => section.memberKey);
    const matchedAfter = after.filter(section => !right.has(section));
    let position = 0;
    const rows = before.map(section => {
        const revisedSection = matches.get(section);
        if (!revisedSection) return { left: section, right: null, status: '删除', changes: [] };
        const changes = [];
        if (section.nameKey !== revisedSection.nameKey) changes.push('节名称');
        if (section.memberKey !== revisedSection.memberKey) changes.push('包含的幻灯片');
        else if (section.sequence !== revisedSection.sequence) changes.push('节内顺序');
        if (matchedAfter[position++] !== revisedSection) changes.push('节顺序');
        return { left: section, right: revisedSection, status: changes.length ? '修改' : '相同', changes };
    });
    return rows.concat([...right].map(section => ({ left: null, right: section, status: '新增', changes: [] })));
}
