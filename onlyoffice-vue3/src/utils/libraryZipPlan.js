import { acceptedLibraryTypes } from './documentFormats.js';

/** 对照共享目录上传规则整理 ZIP 候选文件，选中项在本地校验通过后才加入队列。@author WangYunL 2026-12-19 */
const supported = new Set(acceptedLibraryTypes.split(','));
const maxDepth = 8;
const maxFileSize = 100 * 1024 * 1024;
const maxTotalSize = 200 * 1024 * 1024;
export const zipSelectionLimit = 200;

/**
 * 校验准备提交给共享目录的单层名称，拒绝会被路径解析或自动修剪的名称。
 * @param {string} name 目录名。
 * @returns {boolean} 名称符合共享目录输入规则时为真。
 * @author WangYunL 2026-12-19
 */
function validFolder(name) {
    const normalized = name.normalize('NFKC').trim();
    return Boolean(normalized) && name.length <= 80 && name === name.trim() && !['.', '..'].includes(normalized)
        && !/[\\/:*?"<>|\p{Cc}]/u.test(name);
}

/**
 * 对不应导入的成员解释原因，保留条目供用户核对。
 * @param {object} entry ZIP 目录条目。
 * @param {string[]} folders 原始目录段。
 * @param {string} name 成员文件名。
 * @returns {string} 空字符串表示可继续核对目标层级。
 * @author WangYunL 2026-12-19
 */
function skipReason(entry, folders, name) {
    if (folders.includes('__MACOSX') || /^(?:\._|\.DS_Store$|Thumbs\.db$|desktop\.ini$|~\$)/iu.test(name)) return '系统或临时文件';
    if (!entry.size) return '空文件';
    if (entry.size > maxFileSize) return '单文件超过 100 MB';
    if (name.length > 200 || name.trim() !== name) return '文件名不符合要求';
    if (!supported.has(/\.[^.]+$/u.exec(name)?.[0].toLowerCase())) return '不支持的格式';
    return '';
}

/**
 * 从全部可用成员推断共同的顶层文件夹，搜索和勾选不改变目录布局。
 * @param {string} filename 压缩包名称。
 * @param {object[]} entries 浏览器读取的文件条目。
 * @param {number} parentDepth 当前目标文件夹在共享库中的层级。
 * @returns {{root:string,rows:object[]}} 默认根目录名及候选成员。
 * @author WangYunL 2026-12-19
 */
export function planLibraryZip(filename, entries, parentDepth = 0) {
    const rows = entries.map(entry => {
        const folders = entry.path.split('/');
        const name = folders.pop();
        const manifest = entry.path.toLowerCase() === 'sha256sums.txt';
        return { entry, name, folders, manifest, reason: skipReason(entry, folders, name) };
    });
    const content = rows.filter(row => !row.reason && !row.manifest);
    const first = content[0]?.folders[0];
    const common = first && content.every(row => row.folders[0] === first);
    for (const row of rows) {
        if (common && row.folders.length) row.folders.shift();
        if (row.reason) continue;
        if (!row.folders.every(validFolder)) row.reason = '目录名不符合要求';
        else if (parentDepth + 1 + row.folders.length > maxDepth) row.reason = '目标路径超过 8 层';
    }
    return { root: common ? first : filename.replace(/\.zip$/iu, ''), rows };
}

/**
 * 将本次选择与共享目录的同级名称、数量和容量限制一起检查。
 * @param {string} root 用户确认的目标根名。
 * @param {object[]} selected 依照压缩包原顺序排列的选中项。
 * @returns {string} 有冲突时给出原因，空字符串表示可解压。
 * @author WangYunL 2026-12-19
 */
export function zipSelectionError(root, selected) {
    if (!validFolder(root)) return '导入文件夹名应为 1 至 80 个字符，不能包含路径符号、首尾空格或点路径。';
    if (selected.length > zipSelectionLimit) return '一次最多导入 200 个文件，请减少勾选数量。';
    if (selected.reduce((sum, row) => sum + row.entry.size, 0) > maxTotalSize) return '已选文件解压后超过 200 MB，请分批导入。';
    const paths = new Map();
    const destinations = new Set();
    for (const row of selected) {
        const destination = [...row.folders, row.name].join('/');
        if (destinations.has(destination)) return '多个文件会落在同一路径“' + destination + '”，请只选择其中一份。';
        destinations.add(destination);
        // 任意一层的名称冲突都要提示，包括末级目录名不同的两个分支。@author WangYunL 2026-12-19
        const keys = [];
        for (const name of row.folders) {
            keys.push(name.normalize('NFKC').trim().toLowerCase());
            const level = JSON.stringify(keys);
            const previous = paths.get(level);
            if (previous && previous !== name) return '目录“' + previous + '”与“' + name + '”名称等价，请分开选择或修改目录名。';
            paths.set(level, name);
        }
    }
    return '';
}
