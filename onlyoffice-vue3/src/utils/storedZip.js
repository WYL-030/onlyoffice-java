import { crc32 } from './crc32.js';

const utf8 = new TextEncoder();
const efsFlag = 0x0800;
const version = 20;
const date1980 = 33;

function makeHeader(size, name, signature) {
    const bytes = new Uint8Array(size + name.length);
    bytes.set(name, size);
    const header = new DataView(bytes.buffer);
    header.setUint32(0, signature, true);
    return { bytes, header };
}

function localRecord(entry) {
    const { bytes, header } = makeHeader(30, entry.name, 0x04034b50);
    header.setUint16(4, version, true);
    header.setUint16(6, efsFlag, true);
    header.setUint16(12, date1980, true);
    header.setUint32(14, entry.crc, true);
    header.setUint32(18, entry.size, true);
    header.setUint32(22, entry.size, true);
    header.setUint16(26, entry.name.length, true);
    return bytes;
}

function directoryRecord(entry, offset) {
    const { bytes, header } = makeHeader(46, entry.name, 0x02014b50);
    header.setUint16(4, version, true);
    header.setUint16(6, version, true);
    header.setUint16(8, efsFlag, true);
    header.setUint16(14, date1980, true);
    header.setUint32(16, entry.crc, true);
    header.setUint32(20, entry.size, true);
    header.setUint32(24, entry.size, true);
    header.setUint16(28, entry.name.length, true);
    header.setUint32(42, offset, true);
    return bytes;
}

function endOfDirectory(count, length, offset) {
    const { bytes, header } = makeHeader(22, new Uint8Array(), 0x06054b50);
    header.setUint16(8, count, true);
    header.setUint16(10, count, true);
    header.setUint32(12, length, true);
    header.setUint32(16, offset, true);
    return bytes;
}

/** 将文件字节原样装入经典 ZIP，保留中文文件名并逐份校验。@author WangYunL */
export async function packStoredZip(files, signal) {
    const contents = [];
    const directory = [];
    let offset = 0;
    let directorySize = 0;
    for (const file of files) {
        signal.throwIfAborted();
        const buffer = new Uint8Array(await file.blob.arrayBuffer());
        signal.throwIfAborted();
        const entry = { name: utf8.encode(file.name), size: buffer.length, crc: crc32(buffer) };
        const local = localRecord(entry);
        const record = directoryRecord(entry, offset);
        contents.push(local, file.blob);
        directory.push(record);
        offset += local.length + entry.size;
        directorySize += record.length;
    }
    return new Blob([...contents, ...directory, endOfDirectory(files.length, directorySize, offset)], { type: 'application/zip' });
}
