/// <reference types="vite/client" />

/** Art Design Pro 与工作台使用的公开构建变量。@author WangYunL */
interface ImportMetaEnv {
  readonly VITE_API_PROXY_TARGET?: string;
  readonly VITE_BASE_URL?: string;
  readonly VITE_PORT?: string;
  readonly VITE_VERSION?: string;
}

declare const __APP_VERSION__: string;
