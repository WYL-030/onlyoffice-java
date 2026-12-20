import { crc32 } from './crc32.js';

export { readLibraryZip } from './libraryZipDirectory.js';

/** 逐个校验本地 ZIP 中已选的文件，上传前始终限制解压输出。@author WangYunL 2026-12-19 */
const maxFileSize = 100 * 1024 * 1024;
const compressedChunkSize = 8192;

/**
 * 只向浏览器原生解压流送入小块压缩数据，限制单次解压在检查输出长度之前的内存开销。
 * @param {Blob} slice 已核对边界的文件压缩数据。
 * @param {AbortSignal} signal 本次读取的取消信号。
 * @returns {ReadableStream} 原生 Deflate 解压结果。
 * @author WangYunL 2026-12-19
 */
function inflate(slice, signal) {
    let inflater;
    try {
        inflater = new DecompressionStream('deflate-raw');
    } catch {
        throw new Error('当前浏览器不支持 ZIP 解压，请升级浏览器或先在本地解压。');
    }
    const blocks = new TransformStream({
        /**
         * 将浏览器读取的压缩块拆成有界片段。
         * @param {Uint8Array} bytes 当前读取的压缩字节。
         * @param {TransformStreamDefaultController} controller 向原生解压流写入数据的控制器。
         * @returns {void} 按原有顺序发送全部片段。
         * @author WangYunL 2026-12-19
         */
        transform(bytes, controller) {
            for (let start = 0; start < bytes.length; start += compressedChunkSize) {
                controller.enqueue(bytes.subarray(start, start + compressedChunkSize));
            }
        }
    });
    return slice.stream().pipeThrough(blocks, { signal }).pipeThrough(inflater, { signal });
}

/**
 * 逐块核对实际输出字节，超出声明长度或提前结束时丢弃本次结果。
 * @param {ReadableStream} stream 存储或解压后的数据流。
 * @param {object} entry 已选目录项。
 * @param {AbortSignal} signal 本次读取的取消信号。
 * @returns {Promise<Uint8Array>} 与目录长度完全相同的文件字节。
 * @author WangYunL 2026-12-19
 */
async function readCheckedBytes(stream, entry, signal) {
    const bytes = new Uint8Array(entry.size);
    const reader = stream.getReader();
    let offset = 0;
    try {
        for (;;) {
            const { done, value } = await reader.read();
            if (signal?.aborted) {
                await reader.cancel();
                signal.throwIfAborted();
            }
            if (done) break;
            if (value.byteLength > entry.size - offset) {
                await reader.cancel();
                throw new Error('解压长度超过 ZIP 中的声明值。');
            }
            bytes.set(value, offset);
            offset += value.byteLength;
        }
    } catch {
        signal?.throwIfAborted();
        throw new Error('无法解压或文件长度异常，请检查 ZIP 中的文件「' + entry.path + '」。');
    } finally {
        reader.releaseLock();
    }
    if (offset !== entry.size || crc32(bytes) !== entry.crc) {
        throw new Error('ZIP 中文件「' + entry.path + '」的长度或 CRC32 校验失败。');
    }
    return bytes;
}

/**
 * 仅解压本次选中的成员，目录层级由上传队列单独处理。
 * @param {File} file 读取目录时选择的 ZIP 文件。
 * @param {object} entry readLibraryZip 返回的目录项。
 * @param {AbortSignal} signal 本次解压的取消信号。
 * @returns {Promise<File>} 保留原始内容且仅带叶文件名的上传文件。
 * @author WangYunL 2026-12-19
 */
export async function extractLibraryZipFile(file, entry, signal) {
    signal?.throwIfAborted();
    const { start, compressedSize, size, method, path } = entry;
    if (size > maxFileSize) throw new Error('ZIP 内单个文件解压后不能超过 100 MB。');
    if (![start, compressedSize, size].every(value => Number.isSafeInteger(value) && value >= 0)
        || start + compressedSize > file.size || ![0, 8].includes(method)) throw new Error('ZIP 文件位置或压缩方式无效。');
    const slice = file.slice(start, start + compressedSize);
    const bytes = await readCheckedBytes(method === 8 ? inflate(slice, signal) : slice.stream(), entry, signal);
    signal?.throwIfAborted();
    return new File([bytes], path.slice(path.lastIndexOf('/') + 1));
}
