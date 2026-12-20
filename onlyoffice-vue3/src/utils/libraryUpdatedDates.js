const timeZone = 'Asia/Shanghai';
const day = new Intl.DateTimeFormat('zh-CN', {
    timeZone, calendar: 'iso8601', numberingSystem: 'latn', year: 'numeric', month: '2-digit', day: '2-digit'
});
const display = new Intl.DateTimeFormat('zh-CN', { timeZone, dateStyle: 'medium', timeStyle: 'short' });

/** 用北京时间的日历日匹配文件更新时间，两端日期均包含。@author WangYunL */
export function matchesLibraryUpdatedDates(updatedAt, range) {
    if (!range.from && !range.to) return true;
    if (!updatedAt) return false;
    const stamp = new Date(updatedAt);
    if (!Number.isFinite(stamp.getTime())) return false;
    const parts = Object.fromEntries(day.formatToParts(stamp).map(({ type, value }) => [type, value]));
    const date = parts.year.padStart(4, '0') + '-' + parts.month + '-' + parts.day;
    return (!range.from || date >= range.from) && (!range.to || date <= range.to);
}

/** 列表与 CSV 使用同一时区，和日期筛选结果一致。@author WangYunL */
export function formatLibraryUpdatedAt(value) {
    if (!value) return '—';
    const stamp = new Date(value);
    return Number.isFinite(stamp.getTime()) ? display.format(stamp) : '—';
}

export function describeLibraryUpdatedDates({ from, to }) {
    if (from && from === to) return from;
    if (from && to) return from + ' 至 ' + to;
    if (from) return from + ' 起';
    return to ? '截至 ' + to : '';
}
