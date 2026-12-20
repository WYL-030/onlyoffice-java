/** 单独检查指定的 Vue 组件，适合在修改页面后快速验证。@author WangYunL */
import { readFile } from 'node:fs/promises'
import { resolve } from 'node:path'
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc'

const files = process.argv.slice(2)
if (!files.length) {
  console.error('用法：pnpm check:sfc src/views/report/index.vue')
  process.exitCode = 1
}

for (const filename of files) {
  try {
    if (!filename.endsWith('.vue')) throw new Error('请输入 .vue 组件路径')
    const source = await readFile(resolve(filename), 'utf8')
    const { descriptor, errors } = parse(source, { filename })
    if (errors.length) throw errors[0]
    const script = descriptor.script || descriptor.scriptSetup
      ? compileScript(descriptor, { id: filename })
      : undefined
    if (descriptor.template) {
      const result = compileTemplate({
        id: filename,
        filename,
        source: descriptor.template.content,
        compilerOptions: { bindingMetadata: script?.bindings }
      })
      if (result.errors.length) throw result.errors[0]
    }
    console.log(`通过 ${filename}`)
  } catch (error) {
    console.error(`${filename}  ${error instanceof Error ? error.message : String(error)}`)
    process.exitCode = 1
  }
}
