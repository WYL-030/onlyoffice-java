# ONLYOFFICE Java 文档工作台

基于 Spring Boot、Java 8、Vue 3 和 ONLYOFFICE Docs 的独立文档工作台。

## 主要功能

- 文件库支持共享目录、版本记录、标签、文档检索、压缩包导入和格式转换。
- Word 支持在线编辑、左右双栏比较、差异定位、大纲检查和图文 Markdown 导出。
- Excel 与 CSV 支持查重、清理空格、数据检查和选列导出。
- PPTX 支持提取可编辑幻灯片、放映检查和讲义生成。
- PDF 和图片支持页面整理、表单填写、图片裁剪、文字识别及表格导入。

## 快速开始

使用 Docker Compose，从仓库根目录进入后端目录。首次配置时复制示例文件。

~~~powershell
Set-Location spring-boot-onlyoffice
Copy-Item .env.example .env
~~~

在本地 .env 文件中为 ONLYOFFICE_JWT_SECRET 和 ONLYOFFICE_APP_PASSWORD 分别设置独立的随机值。不要公开实际配置或提交运行数据。可按需使用 [字体安装脚本](spring-boot-onlyoffice/scripts/Install-DocumentFonts.ps1) 配置中文字体。

~~~powershell
docker compose up -d --build
docker compose ps
~~~

服务就绪后访问 [本机工作台](http://localhost:8095/)。使用自己配置的账号登录，并根据实际环境配置访问控制和备份。

## 项目目录

| 目录 | 内容 |
| --- | --- |
| [onlyoffice-vue3](onlyoffice-vue3) | Vue 3 前端、Vite 配置、pnpm 锁文件 |
| [spring-boot-onlyoffice](spring-boot-onlyoffice) | Java 后端、Docker Compose 配置和运行脚本 |
| [数据库脚本](spring-boot-onlyoffice/src/main/resources/db) | H2、MySQL 与 Oracle 的建表和升级脚本 |

本项目为独立集成项目。第三方组件适用各自许可证，前端声明见 [LICENSE](onlyoffice-vue3/LICENSE) 和 [第三方声明](onlyoffice-vue3/public/licenses/third-party-notices.txt)。
