/**
 * 读取本地经典 ZIP 的目录、文件头和数据描述符，生成已经过范围核对的文件切片坐标。
 * @author WangYunL 2026-12-19
 */
const maxArchiveSize = 200 * 1024 * 1024;
const maxDirectorySize = 8 * 1024 * 1024;
const maxEntries = 2000;
const endSize = 22;
const directoryHeaderSize = 46;
const localHeaderSize = 30;
const descriptorFlag = 0x0008;
const utf8Flag = 0x0800;
const utf8 = new TextDecoder('utf-8', { fatal: true });
const zip64Message = '暂不支持 ZIP64，请使用普通 ZIP 格式重新打包。';
const invalidDirectory = 'ZIP 目录不完整或格式不正确，请检查压缩包。';
const invalidHeader = 'ZIP 文件头与目录不一致，请检查压缩包。';

/**
 * 按范围读取压缩包元数据，在文件读取前后响应取消。
 * @param {Blob} file 压缩包。
 * @param {number} start 起始位置。
 * @param {number} end 结束位置，不含该字节。
 * @param {AbortSignal} signal 本次操作的取消信号。
 * @returns {Promise<DataView>} 采用 ZIP 偏移读取的二进制视图。
 * @author WangYunL 2026-12-19
 */
async function readRange(file, start, end, signal) {
    signal?.throwIfAborted();
    const bytes = await file.slice(start, end).arrayBuffer();
    signal?.throwIfAborted();
    return new DataView(bytes);
}

/**
 * 从文件尾查找带可选注释的目录结束记录，先核查容量再读取目录。
 * @param {Blob} file 压缩包。
 * @param {AbortSignal} signal 本次操作的取消信号。
 * @returns {Promise<object>} 目录起止位置和记录数。
 * @author WangYunL 2026-12-19
 */
async function directoryBounds(file, signal) {
    if (file.size > maxArchiveSize) throw new Error('ZIP 压缩包最大为 200 MB。');
    const start = Math.max(0, file.size - endSize - 0xffff);
    const tail = await readRange(file, start, file.size, signal);
    for (let pos = tail.byteLength - endSize; pos >= 0; pos--) {
        if (tail.getUint32(pos, true) !== 0x06054b50
            || pos + endSize + tail.getUint16(pos + 20, true) !== tail.byteLength) continue;
        const count = tail.getUint16(pos + 10, true);
        const length = tail.getUint32(pos + 12, true);
        const offset = tail.getUint32(pos + 16, true);
        if (count === 0xffff || offset === 0xffffffff || length === 0xffffffff) throw new Error(zip64Message);
        if (tail.getUint32(pos + 4, true) || tail.getUint16(pos + 8, true) !== count) {
            throw new Error('暂不支持分卷 ZIP，请选择完整的单个压缩包。');
        }
        if (count > maxEntries) throw new Error('ZIP 内的文件与文件夹合计不能超过 2000 项。');
        if (length > maxDirectorySize) throw new Error('ZIP 目录数据不能超过 8 MB。');
        if (offset + length !== start + pos) {
            if (pos >= 20 && tail.getUint32(pos - 20, true) === 0x07064b50) throw new Error(zip64Message);
            throw new Error(invalidDirectory);
        }
        if (length < count * directoryHeaderSize) throw new Error(invalidDirectory);
        return { offset, end: offset + length, count };
    }
    throw new Error('未找到完整的 ZIP 目录，请确认选择了有效的 ZIP 压缩包。');
}

/**
 * 校验变长扩展字段。本地文件头可能单独使用 ZIP64，不能只检查中央目录的长度标记。
 * @param {DataView} view 当前文件头或中央目录。
 * @param {number} start 扩展字段起点。
 * @param {number} length 扩展字段总长度。
 * @returns {void} 拒绝越界记录和 ZIP64 扩展。
 * @author WangYunL 2026-12-19
 */
function checkExtras(view, start, length) {
    const end = start + length;
    let pos = start;
    while (pos < end) {
        if (pos + 4 > end) throw new Error(invalidHeader);
        if (view.getUint16(pos, true) === 1) throw new Error(zip64Message);
        pos += 4 + view.getUint16(pos + 2, true);
        if (pos > end) throw new Error(invalidHeader);
    }
}

/**
 * 优先按 UTF-8 解码，未声明编码的旧式中文压缩包在解码失败时回退到 GB18030。
 * @param {Uint8Array} name 文件名原始字节。
 * @param {number} flags 通用标志位。
 * @returns {string} 统一使用斜杠的相对路径。
 * @author WangYunL 2026-12-19
 */
function decodeName(name, flags) {
    try {
        return utf8.decode(name).replaceAll('\\', '/');
    } catch {
        if (!(flags & utf8Flag)) {
            try {
                return new TextDecoder('gb18030', { fatal: true }).decode(name).replaceAll('\\', '/');
            } catch {
                // 两种编码都不能无损解码时，提示重新打包。@author WangYunL 2026-12-19
            }
        }
        throw new Error('无法识别 ZIP 内的文件名编码，请改用 UTF-8 重新打包。');
    }
}

/**
 * 统一核对文件与目录的路径段，防止绝对路径、回退路径、控制字符和重复条目。
 * @param {string} path 已解码的相对路径，目录尾部的斜杠已去除。
 * @param {Set<string>} paths 已检查的文件与目录名称。
 * @returns {void} 核对后登记当前路径。
 * @author WangYunL 2026-12-19
 */
function registerPath(path, paths) {
    const parts = path.split('/');
    for (const part of parts) {
        const normalized = part.normalize('NFKC').trim();
        if (!normalized || normalized === '.' || normalized === '..' || /[\\/\p{Cc}]/u.test(normalized)
            || /[:\p{Cc}\u202a-\u202e\u2066-\u2069]/u.test(part) || /^[a-z]:/iu.test(normalized)) {
            throw new Error('ZIP 内含无效或不安全的文件路径，请检查后重新打包。');
        }
    }
    const key = path.normalize('NFC');
    if (paths.has(key)) throw new Error('ZIP 内存在重复路径，请先区分同名文件或文件夹。');
    paths.add(key);
}

/**
 * 检查单个中央目录项的来源类型、标志、压缩方式及字节边界。
 * @param {DataView} view 中央目录。
 * @param {number} pos 当前目录项起点。
 * @param {Set<string>} paths 已登记的路径。
 * @returns {object} 下一项偏移和本次需核对的成员记录。
 * @author WangYunL 2026-12-19
 */
function directoryRecord(view, pos, paths) {
    if (pos + directoryHeaderSize > view.byteLength || view.getUint32(pos, true) !== 0x02014b50) throw new Error(invalidDirectory);
    const flags = view.getUint16(pos + 8, true);
    const method = view.getUint16(pos + 10, true);
    const crc = view.getUint32(pos + 16, true);
    const compressedSize = view.getUint32(pos + 20, true);
    const size = view.getUint32(pos + 24, true);
    const nameLength = view.getUint16(pos + 28, true);
    const extraLength = view.getUint16(pos + 30, true);
    const attributes = view.getUint32(pos + 38, true);
    const offset = view.getUint32(pos + 42, true);
    const start = pos + directoryHeaderSize;
    const next = start + nameLength + extraLength + view.getUint16(pos + 32, true);
    if (next > view.byteLength || !nameLength) throw new Error(invalidDirectory);
    if (view.getUint16(pos + 34, true)) throw new Error('暂不支持分卷 ZIP。');
    if (flags & 0x2041) throw new Error('暂不支持加密 ZIP，请选择未加密的压缩包。');
    if (flags & ~0x080e) throw new Error('ZIP 含有暂不支持的压缩标志。');
    if (![0, 8].includes(method)) throw new Error('仅支持使用存储或 Deflate 方式压缩的 ZIP。');
    if ([size, compressedSize, offset].includes(0xffffffff)) throw new Error(zip64Message);
    if (method === 0 && size !== compressedSize) throw new Error(invalidDirectory);
    checkExtras(view, start + nameLength, extraLength);
    const name = new Uint8Array(view.buffer, start, nameLength);
    const decoded = decodeName(name, flags);
    const kind = attributes >>> 28;
    if (![0, 4, 8].includes(kind) || attributes & 0x400) throw new Error('ZIP 内含符号链接或特殊文件，请移除后重新打包。');
    const directory = decoded.endsWith('/') || kind === 4 || Boolean(attributes & 0x10);
    if (directory && size) throw new Error(invalidDirectory);
    const path = decoded.endsWith('/') ? decoded.slice(0, -1) : decoded;
    registerPath(path, paths);
    return { next, record: { path, directory, offset, name, flags, method, crc, size, compressedSize } };
}

/**
 * 核对流式 ZIP 的数据描述符，同时兼容带签名及省略签名的经典格式。
 * @param {DataView} descriptor 数据体紧随的描述符。
 * @param {object} entry 中央目录记录。
 * @returns {void} 长度及校验码必须与中央目录一致。
 * @author WangYunL 2026-12-19
 */
function checkDescriptor(descriptor, entry) {
    for (const start of [0, 4]) {
        if (descriptor.byteLength < start + 12) break;
        if (start && descriptor.getUint32(0, true) !== 0x08074b50) break;
        if (descriptor.getUint32(start, true) === entry.crc
            && descriptor.getUint32(start + 4, true) === entry.compressedSize
            && descriptor.getUint32(start + 8, true) === entry.size) return;
    }
    throw new Error('ZIP 数据描述符与目录不一致，请检查压缩包。');
}

/**
 * 核对本地文件头和数据区，确保数据不会跨到下一个成员或中央目录。
 * @param {Blob} file 原始压缩包。
 * @param {object} entry 中央目录记录。
 * @param {number} limit 当前成员的结束上界。
 * @param {AbortSignal} signal 本次操作的取消信号。
 * @returns {Promise<number>} 文件数据切片起点。
 * @author WangYunL 2026-12-19
 */
async function dataStart(file, entry, limit, signal) {
    const { offset, name, flags, method, crc, size, compressedSize } = entry;
    const nameStart = offset + localHeaderSize;
    if (nameStart + name.length > limit) throw new Error(invalidHeader);
    const header = await readRange(file, offset, nameStart + name.length, signal);
    if (header.getUint32(0, true) !== 0x04034b50 || header.getUint16(6, true) !== flags
        || header.getUint16(8, true) !== method || header.getUint16(26, true) !== name.length
        || name.some((byte, index) => byte !== header.getUint8(localHeaderSize + index))) throw new Error(invalidHeader);
    const extraLength = header.getUint16(28, true);
    const start = nameStart + name.length + extraLength;
    const end = start + compressedSize;
    if (end > limit) throw new Error(invalidHeader);
    if (extraLength) checkExtras(await readRange(file, start - extraLength, start, signal), 0, extraLength);
    const streamed = Boolean(flags & descriptorFlag);
    for (const [position, expected] of [[14, crc], [18, compressedSize], [22, size]]) {
        const value = header.getUint32(position, true);
        if (value !== expected && !(streamed && value === 0)) throw new Error(invalidHeader);
    }
    if (streamed) checkDescriptor(await readRange(file, end, Math.min(limit, end + 16), signal), entry);
    return start;
}

/**
 * 保留归档目录顺序，只读取元数据；按文件头偏移核对各条目的有效范围。
 * @param {Blob} file 本地 ZIP 文件。
 * @param {AbortSignal} signal 选择其他文件或关闭窗口时取消。
 * @returns {Promise<object[]>} 原始目录顺序的普通文件信息，不含目录项及文件内容。
 * @author WangYunL 2026-12-19
 */
export async function readLibraryZip(file, signal) {
    signal?.throwIfAborted();
    const { offset, end, count } = await directoryBounds(file, signal);
    const view = await readRange(file, offset, end, signal);
    const paths = new Set();
    const records = [];
    let pos = 0;
    for (let index = 0; index < count; index++) {
        const { next, record } = directoryRecord(view, pos, paths);
        records.push(record);
        pos = next;
    }
    if (pos !== view.byteLength) throw new Error(invalidDirectory);
    const ordered = [...records].sort((a, b) => a.offset - b.offset);
    for (const [index, record] of ordered.entries()) {
        record.start = await dataStart(file, record, ordered[index + 1]?.offset ?? offset, signal);
    }
    return records.filter(record => !record.directory).map(({ path, size, compressedSize, start, method, crc }) =>
        Object.freeze({ path, size, compressedSize, start, method, crc }));
}
