import { existsSync, readFileSync } from 'node:fs';
import js from '@eslint/js';
import vue from 'eslint-plugin-vue';
import globals from 'globals';
import tseslint from 'typescript-eslint';

const generatedGlobals = new URL('./.auto-import.json', import.meta.url);
const autoImports = existsSync(generatedGlobals)
  ? JSON.parse(readFileSync(generatedGlobals, 'utf-8')).globals
  : {};

/** 检查 JavaScript、TypeScript 和 Vue 单文件组件。@author WangYunL */
export default [
  { ignores: ['dist/**', 'node_modules/**', 'public/**', 'src/types/import/**'] },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...vue.configs['flat/essential'],
  {
    files: ['src/**/*.{js,ts,tsx,vue}'],
    languageOptions: {
      globals: { ...globals.browser, ...autoImports, __APP_VERSION__: 'readonly' },
      parserOptions: { parser: tseslint.parser }
    }
  },
  {
    files: ['vite.config.ts', 'eslint.config.mjs', 'scripts/*.mjs'],
    languageOptions: { globals: globals.node }
  }
];
