import { fileURLToPath, URL } from 'node:url';
import tailwindcss from '@tailwindcss/vite';
import vue from '@vitejs/plugin-vue';
import AutoImport from 'unplugin-auto-import/vite';
import ElementPlus from 'unplugin-element-plus/vite';
import Components from 'unplugin-vue-components/vite';
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers';
import { defineConfig, loadEnv } from 'vite';
import { ocrAssets } from './scripts/ocr-assets';

const fromSource = (directory = '') => fileURLToPath(new URL(directory ? `./src/${directory}` : './src', import.meta.url));
const entry = (name: string) => fileURLToPath(new URL(name, import.meta.url));

/** 接入 Art Design Pro 组件、样式与自动导入，保留回环地址 Java 代理。@author WangYunL */
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const apiProxy = {
    '/api': {
      target: env.VITE_API_PROXY_TARGET || 'http://127.0.0.1:10002',
      // 保留浏览器访问的主机，便于后端识别真实的本机入口。@author WangYunL
      changeOrigin: false,
      xfwd: false
    }
  };

  return {
    plugins: [
      vue(),
      ocrAssets(),
      tailwindcss(),
      AutoImport({
        imports: ['vue', 'vue-router', 'pinia', '@vueuse/core', { 'element-plus': ['ElMessage'] }],
        dts: 'src/types/import/auto-imports.d.ts',
        resolvers: [ElementPlusResolver()],
        eslintrc: { enabled: true, filepath: '.auto-import.json', globalsPropValue: 'readonly' }
      }),
      Components({
        // 官方基础组件自动发现，业务组件继续显式导入。@author WangYunL
        dirs: ['src/components/core'],
        dts: 'src/types/import/components.d.ts',
        resolvers: [ElementPlusResolver()]
      }),
      ElementPlus({ useSource: true })
    ],
    define: { __APP_VERSION__: JSON.stringify(env.VITE_VERSION || '3.0.2') },
    base: env.VITE_BASE_URL || './',
    resolve: {
      alias: {
        '@': fromSource(),
        '@views': fromSource('views'),
        '@imgs': fromSource('assets/images'),
        '@icons': fromSource('assets/icons'),
        '@utils': fromSource('utils'),
        '@stores': fromSource('store'),
        '@plugins': fromSource('plugins'),
        '@styles': fromSource('assets/styles')
      }
    },
    server: { host: '127.0.0.1', port: Number(env.VITE_PORT || 10001), strictPort: true, proxy: apiProxy },
    preview: { host: '127.0.0.1', proxy: apiProxy },
    // 访客入口独立构建，打开分享时不加载工作台路由或身份。@author WangYunL
    build: { rollupOptions: { input: { workspace: entry('./index.html'), share: entry('./share.html') } } },
    optimizeDeps: {
      // 启动时识别按需页面和 Element Plus 样式，首次切页无需重新预构建。@author WangYunL
      entries: ['index.html', 'src/**/*.{vue,ts,js}'],
      include: [
        'element-plus',
        'element-plus/es',
        'element-plus/es/components/*/style/css',
        'element-plus/es/components/*/style/index'
      ]
    },
    css: {
      preprocessorOptions: {
        scss: {
          additionalData: '@use "@styles/core/el-light.scss" as *;\n@use "@styles/core/mixin.scss" as *;\n'
        }
      },
      postcss: {
        plugins: [{ postcssPlugin: 'charset-removal', AtRule: { charset(rule) { rule.remove(); } } }]
      }
    }
  };
});
