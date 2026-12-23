# ONLYOFFICE Java 文档工作台

基于 **Spring Boot、Vue 3 和 ONLYOFFICE Docs** 的自托管文档工作台。可以在浏览器里编辑 Office 文档、左右核对两个版本、批量转换文件、整理 PDF，以及从截图中提取表格。

[快速启动](#快速启动) · [功能导航](#功能导航) · [文档比较](#文档比较) · [文件处理工具](#文件处理工具) · [部署与配置](#部署与配置) · [常见问题](#常见问题)

## 快速启动

准备好 Git 和 Docker Compose。Windows 用户可使用 Docker Desktop 的 Linux 容器模式。以下命令在 PowerShell 中执行。

### 1. 获取项目

```powershell
git clone https://github.com/WYL-030/onlyoffice-java.git
Set-Location onlyoffice-java/spring-boot-onlyoffice
if (!(Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

### 2. 设置登录密码和文档服务密钥

在本地 `.env` 中填写以下两项，使用**两个不同的随机值**。其余项目可以先保留默认值。

| 必填项 | 用途 |
| --- | --- |
| `ONLYOFFICE_JWT_SECRET` | Java 服务与 ONLYOFFICE Docs 之间的签名密钥 |
| `ONLYOFFICE_APP_PASSWORD` | 工作台登录密码 |

请勿将实际的 `.env`、业务文件、数据库或密钥提交到公开仓库。需要中文字体时，先查看[字体安装脚本](spring-boot-onlyoffice/scripts/Install-DocumentFonts.ps1)。

### 3. 启动服务

```powershell
docker compose up -d --build
docker compose ps
```

服务就绪后，打开 **[文档工作台](http://localhost:8095/)**。默认用户名为 `onlyoffice`，密码为上一步设置的 `ONLYOFFICE_APP_PASSWORD`。

第一次使用可以上传两份 DOCX，在「文档库 → 比较文档」中选择原稿和新版，点击「预览差异」。也可以点击「新建文档」，从空白 Word、Excel 或 PowerPoint 开始。

## 功能导航

已经选好文件时，点击文件行的「更多」。还没选文件时，打开「文档工具」，输入关键词，工作台会列出适用的文件。常用工具可以固定，最近使用的工具也能再次打开。

| 页面 | 主要功能 |
| --- | --- |
| 文档库 | 新建、上传、预览、编辑、全文检索、版本历史、文档比较、批量操作及回收站 |
| 格式转换 | 指定源版本、为同一文件选择多个目标格式、批量转换、单项重试、打包下载 |
| 我的模板 | 保存常用 Word、Excel、PPT 版式，从模板创建副本，按数据批量生成 Word |
| 文档分享 | 创建限时链接，配置访问口令、水印与下载权限，生成二维码，单条或批量撤销 |
| PDF 页面整理 | 合并、拆分、抽页、调序、旋转、插入目录、预览成品及复用整理方案 |
| PDF 表单 | 填写表单、保存个人草稿、继续填写、复用历史值、下载提交件及汇总字段 |
| 系统设置 | 配置 OCR 引擎、检查服务连接。入口按账号权限显示 |

### 文档库与版本管理

- **整理文件**：共享文件夹、个人收藏、最近打开和个人标签。可以按文件名、类型、目录、标签、更新时间和大小组合筛选，保存为常用视图。
- **查找内容**：搜索正文、查看命中位置、打开所在文件夹，或把命中记录加入批量选择。可检查重复文件和同名异版文件。
- **批量处理**：上传本地文件夹、从剪贴板粘贴截图、批量重命名、移动、复制、回收和恢复。可以导出当前列表或文件夹清单。
- **压缩包交接**：在浏览器预览 ZIP，按路径搜索、跨页勾选并保留目录层级导入。文件夹也可打包下载，附带 SHA-256 校验清单。
- **版本管理**：查看历史版本、上传本地新版本、标记命名版本、下载历史稿、恢复为独立副本，或选择历史稿参与比较。

## 文档比较

在「文档工具」搜索「比较」，选择下列组合。实际可用的核对项目取决于文件格式和文档内容。

| 比较组合 | 重点核对内容 |
| --- | --- |
| Word 与 Word | 保留原排版的双栏预览、文字增删、图片替换、表格结构和格式变化 |
| Excel 与 Excel | 工作表配对、按编号匹配记录、单元格值与公式、数值差额及变动率 |
| PPTX 与 PPTX | 幻灯片画面、文字、演讲者备注及页面变化 |
| PDF 与 PDF | 页面配对、文字和画面差异、目录、批注与页面版式 |
| Word 与 PDF | 核对 Word 原稿与导出 PDF 的分页和画面 |
| Excel 与 PDF | 核对工作表打印页与交付 PDF |
| PPTX 与 PDF | 核对幻灯片与导出 PDF 的页面内容 |

### 逐项复核 Word 修订

1. 进入「文档库 → 比较文档」，选择原稿和新版。同名文件可结合所在目录、大小和更新时间区分。
2. 在「原位标记」视图查看左右两份 Word。左侧用红色删除线标出删去的内容，右侧用绿色下划线标出新增内容。
3. 通过「差异清单」、上一处、下一处或跳转序号定位。两份文档分页不同时，可切换内容联动，也可以关闭联动独立浏览。
4. 记录核对状态和个人备注。点击「下载比较结果」，取得修订稿或包含左右两份标记稿的 ZIP。

> 连续滚动依赖文档服务加载同源导航插件。仓库的 Compose 配置已包含插件挂载。独立部署可查看[导航插件](spring-boot-onlyoffice/src/main/resources/public/api/comparison-navigation)与[安装脚本](spring-boot-onlyoffice/scripts/Install-ComparisonNavigation.ps1)。

## 文件处理工具

### Word 与 Markdown

| 工具 | 操作与产物 |
| --- | --- |
| Markdown 创建 Word | 输入 Markdown 或选择本地文本文件，生成可编辑的 DOCX |
| Word 导出图文 Markdown | 下载 ZIP，解压后打开 `README.md`，引用的内嵌图片放在同级 `images/` 目录 |
| Word 文档大纲 | 检索和定位标题，检查书签、超链接、图片说明、批注、域、内容控件和字数 |
| 按章节导出 | 选择单章或多章，可包含子章节，导出 TXT、Markdown 或含图片的章节 ZIP |
| 生成 Word 清稿 | 根据审阅需要处理修订和批注，生成独立副本 |
| 正文文字替换副本 | 先预览命中位置和上下文，确认后下载替换结果 |
| 字体与素材 | 检查字体、导出内嵌图片、检查或清理 Office 文档属性 |

图文 Markdown 使用 Word 中嵌入的图片原件。Word 里被裁剪或遮挡的区域可能仍在图片文件中，分享前请检查 `images/`。外链图片不会自动下载。

### Excel、CSV 与 TXT

- **工作簿结构检查**：查看工作表可见性、数据范围、合并区域、冻结窗格和隐藏行列。支持表头检查、组合列查重、必填列检查和列值分布统计。
- **清理空格**：显示清理前后的文本，支持首尾空格、连续空格、全角空格和不换行空格。可逐格确认或按列筛选，下载独立 XLSX 或 CSV 明细。
- **公式与规则检查**：检查公式、定义名称、外部链接、数据验证、条件格式、批注和打印设置。可生成数值副本，或只清空指定录入区的常量。
- **CSV 表格查找与导出**：选择编码、分隔符和表头，跨页查找、按组合列查重、导出去重副本，或按选定列序复制、下载 TSV 和 Excel。
- **TXT 与 CSV 原文**：支持关键词高亮、按行定位、复制行链接、全文与选区字数统计，还可下载统计 CSV。

**按状态筛选，只导出需要的字段**

在 CSV 的「预览 → 表格」里，勾选「第一条记录作为表头」，选择「状态」列并查找「待复核」。点击「复制命中记录」，移除状态列，把剩余列排成「备注、编号、部门」，再点击「按所选列下载 Excel」。查找仍按源文件的状态列执行，导出保留命中记录的原始顺序和编号前导零。

### PowerPoint

- **放映前检查**：按标题、页码、对象、替代文字、媒体、讲稿和链接筛选问题，定位目标页并导出清单。
- **提取幻灯片**：输入 `3,1,5-7` 或手动勾选并调序，生成可编辑 PPTX。默认去除演讲者备注，可按需保留。
- **放映设置**：生成显隐、换片计时和放映范围副本，设置自定义放映顺序。在「放映前检查」中使用「演讲排练计时」，下载排练 CSV。
- **讲义与素材**：导出 PDF 讲义、可编辑 Word 讲义、Markdown 提纲、逐页讲稿、幻灯片图片或内嵌音视频。

只想改变播放顺序时可以使用自定义放映。需要交付部分页面时请选择「提取幻灯片」。隐藏页仍在原文件中，选页副本也可能保留母版、嵌入对象与外部链接，发送前请复核。

### PDF 与表单

| 场景 | 可用功能 |
| --- | --- |
| 整理扫描件 | 按目录、空白隔页或页数拆分，批量旋转，交错合并正反面扫描页 |
| 阅读与检索 | 全文查找、目录定位、缩略图、个人页书签、继续阅读、页面链接 |
| 制作交付件 | 添加文字或图片水印、设置页码和纸张、压缩副本、加密下载、固定批注或清理审阅批注 |
| 提取内容 | 导出页面图片、文字、内嵌图片和附件，生成带可搜索文字层的 PDF |
| 填写表单 | 支持 ONLYOFFICE 原生表单和通用 AcroForm。通用表单可手动保存草稿、定位漏填项、选择性带入本人历史值 |
| 汇总表单 | 预览已提交 PDF，下载填写件或固定版 PDF，导出字段 CSV、JSON 和 Excel 汇总 |

### 图片与 OCR

1. 打开图片预览，按需要旋转、翻转，再选择「裁剪与调整尺寸」。
2. 拖动选区或输入像素坐标。可按 1:1、4:3、16:9 选择范围，调整尺寸后下载 PNG、JPEG、单页 PDF，或将图片另存到文件库。
3. 点击「识别选区文字」，先检查待识别图片，再启动识别。可以校对、复制或下载识别结果。
4. 对包含制表符的表格行，点击「表格转入 Excel」，核对分列后生成工作簿。

浏览器本地识别支持 Tesseract 中英文模型。也可以在「系统设置 → OCR 配置」连接已部署的 PaddleOCR、MinerU 或 Xiaomi-OCR 服务。使用服务端引擎前，请确认目标服务和数据传输范围。

## 部署与配置

### 服务组成

| 组件 | 技术与职责 |
| --- | --- |
| [前端](onlyoffice-vue3) | Vue 3、Vite、Element Plus、Pinia、Vue Router，负责文件管理和交互预览 |
| [后端](spring-boot-onlyoffice) | Spring Boot、Java 8，负责文件存储、访问校验、编辑回调和附件生成 |
| ONLYOFFICE Docs | 在线编辑、文档渲染及格式转换 |
| 数据存储 | 默认使用文件型 H2。Docker Compose 使用 `app-data` 卷持久化应用数据 |

### 常用配置

| 环境变量 | 默认值 | 用途 |
| --- | --- | --- |
| `ONLYOFFICE_APP_USERNAME` | `onlyoffice` | 工作台账号 |
| `ONLYOFFICE_HOST_PORT` | `8095` | 浏览器访问工作台的端口 |
| `ONLYOFFICE_DOCS_PORT` | `8088` | 浏览器访问文档服务的端口 |
| `ONLYOFFICE_DOCUMENT_SERVER_URL` | `http://localhost:8088` | 浏览器可访问的文档服务地址，默认跟随文档服务端口 |
| `ONLYOFFICE_WORKSPACE_DB_URL` | 文件型 H2 | 工作台数据库连接地址 |
| `ONLYOFFICE_WORKSPACE_DB_USER`、`ONLYOFFICE_WORKSPACE_DB_PASSWORD` | 按数据库配置 | 外部数据库账号和密码 |

[配置示例](spring-boot-onlyoffice/.env.example) · [Compose 服务配置](spring-boot-onlyoffice/compose.yml) · [Docker 构建文件](spring-boot-onlyoffice/Dockerfile)

默认 Compose 将两个端口绑定到本机回环地址。跨机器访问时，需要同时核对浏览器访问地址、文档服务取件地址、回调地址和反向代理配置。请保留身份认证与 JWT 校验，并定期备份文件和数据库。

### 数据库脚本

H2 按[初始化清单](spring-boot-onlyoffice/src/main/java/com/onlyoffice/document/activity/DocumentActivitySchema.java)自动建表。MySQL、Oracle 使用[数据库脚本目录](spring-boot-onlyoffice/src/main/resources/db)中对应的 `-mysql.sql`、`-oracle.sql` 文件。切换外部数据库前，请确认已配置相应 JDBC 驱动，在工作台专用库或 schema 中执行所需脚本。

| 功能 | MySQL | Oracle |
| --- | --- | --- |
| 共享文件夹 | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-library-folder-mysql.sql) | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-library-folder-oracle.sql) |
| 个人模板 | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-document-template-mysql.sql) | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-document-template-oracle.sql) |
| PDF 表单提交 | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-pdf-form-mysql.sql) | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-pdf-form-oracle.sql) |
| PDF 表单草稿 | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-pdf-form-draft-mysql.sql) | [建表](spring-boot-onlyoffice/src/main/resources/db/workspace-pdf-form-draft-oracle.sql) |

以上是常用脚本示例。完整部署应对照初始化清单逐项核对。已有数据库升级时请先检查表和列是否存在，特别是分享访问码的单次升级脚本。

## 常见问题

**为什么找不到某个工具？**  
文件菜单会根据格式和权限过滤。可以先在「文档工具」中搜索「清理空格」「提取幻灯片」「识别选区」等关键词，再选择符合条件的文件。

**为什么工作台能打开，Office 文档却无法加载？**  
在「文档工具 → 文档服务诊断」检查服务连接、签名和取件。使用默认端口时，也可以查看 [Document Server 健康状态](http://localhost:8088/healthcheck)。

**如何避免把额外数据发给别人？**  
分享链接指向创建时的 PDF 快照，可配置有效期、访问口令、水印和下载权限。导出 CSV 命中记录时，查找栏的「下载命中记录 Excel」包含全部列。只交付部分字段请使用「按所选列下载 Excel」。

**为什么部署后看不到更新的功能？**  
确认实际运行的 JAR 同时包含最新后端类和前端资源。可在后端目录运行 [Test-WorkspacePackage.ps1](spring-boot-onlyoffice/scripts/Test-WorkspacePackage.ps1) 检查待部署包。

---

本项目为独立的 ONLYOFFICE 集成项目。第三方组件适用各自许可证，前端授权声明见 [LICENSE](onlyoffice-vue3/LICENSE) 和[第三方声明](onlyoffice-vue3/public/licenses/third-party-notices.txt)。
