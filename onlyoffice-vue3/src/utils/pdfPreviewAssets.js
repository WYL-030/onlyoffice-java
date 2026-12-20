// 由 Vite 生成本地资源地址，字符映射和字体按需下载。@author WangYunL
const assets = import.meta.glob([
    '/node_modules/pdfjs-dist/cmaps/*.bcmap',
    '/node_modules/pdfjs-dist/standard_fonts/*.{pfb,ttf}',
    '/node_modules/pdfjs-dist/wasm/*.{wasm,js}'
], { query: '?url', import: 'default', eager: true });

/** 仅从随应用安装的 PDF.js 资源中选取所需数据。@author WangYunL */
export class PdfPreviewAssets {
    async fetch({ kind, filename }) {
        const folder = { cMapUrl: 'cmaps', standardFontDataUrl: 'standard_fonts', wasmUrl: 'wasm' }[kind];
        const url = assets[`/node_modules/pdfjs-dist/${folder}/${filename}`];
        if (!url) throw new Error('PDF 渲染资源不可用');
        const result = await fetch(url);
        if (!result.ok) throw new Error('无法读取 PDF 渲染资源');
        return new Uint8Array(await result.arrayBuffer());
    }
}
