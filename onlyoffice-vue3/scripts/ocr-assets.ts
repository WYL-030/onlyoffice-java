import { createReadStream, readFileSync, statSync } from 'node:fs';
import { createRequire } from 'node:module';
import type { Plugin } from 'vite';

const require = createRequire(import.meta.url);
const folder = 'assets/ocr-models';
const languages = ['chi_sim', 'eng'];

/** Tesseract 按语言名称读取同目录模型，开发和发布使用一致的静态路径。@author WangYunL */
export function ocrAssets(): Plugin {
  const assets = languages.map((language) => ({
    path: `${folder}/${language}.traineddata.gz`,
    source: require.resolve(`@tesseract.js-data/${language}/4.0.0_best_int/${language}.traineddata.gz`)
  }));
  return {
    name: 'workspace-ocr-assets',
    configureServer(server) {
      const base = server.config.base.startsWith('/') ? server.config.base : '/';
      const models = new Map(assets.map(({ path, source }) => [`${base}${path}`, source]));
      server.middlewares.use((request, response, next) => {
        const source = models.get(request.url?.split('?')[0] || '');
        const method = request.method;
        if (!source || (method !== 'GET' && method !== 'HEAD')) return next();
        response.setHeader('Content-Type', 'application/gzip');
        response.setHeader('Content-Length', statSync(source).size);
        if (method === 'HEAD') return response.end();
        const stream = createReadStream(source);
        stream.on('error', next);
        response.on('close', () => stream.destroy());
        stream.pipe(response);
      });
    },
    generateBundle() {
      for (const { path, source } of assets) this.emitFile({ type: 'asset', fileName: path, source: readFileSync(source) });
    }
  };
}
