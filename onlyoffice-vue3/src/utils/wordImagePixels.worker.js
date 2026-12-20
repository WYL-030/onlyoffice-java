import { compareWordImagePixels } from './wordImagePixels.js';

/** 保存当前图片像素，在后台按阈值重新绘制并转移结果缓冲区。@author WangYunL */
let current;
self.onmessage = ({ data }) => {
    const { job, images, threshold } = data;
    if (images) current = images;
    try {
        const result = compareWordImagePixels(current.original, current.revised, threshold);
        self.postMessage({ job, result }, [result.pixels.buffer]);
    } catch {
        self.postMessage({ job, failed: true });
    }
};
