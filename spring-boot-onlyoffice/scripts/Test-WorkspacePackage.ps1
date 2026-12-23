# 检查工作台 JAR 的前端、后端功能和内置 SQL，不启动服务、不解压写盘。@author WangYunL 2026-12-20
[CmdletBinding()]
param(
    [string]$JarPath = (Join-Path $PSScriptRoot '../target/onlyoffice-java-1.0.0.jar'),
    [string]$DistPath,
    [switch]$AsJson
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$classes = 'BOOT-INF/classes/'
$web = $classes + 'static/'
$issues = [Collections.Generic.List[string]]::new()

<#
.SYNOPSIS
按限制读取归档中的文本，避免把大型前端依赖一次性载入内存。@author WangYunL 2026-12-20
.PARAMETER Entry
JAR 的文本条目。
.OUTPUTS
UTF-8 字符串。
#>
function Read-WorkspacePackageText($Entry) {
    if ($Entry.Length -gt 16MB) { throw "文本条目超过 16 MiB，无法核对 $($Entry.FullName)" }
    $reader = [IO.StreamReader]::new($Entry.Open(), [Text.UTF8Encoding]::new($false, $true))
    try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
}

<#
.SYNOPSIS
比较包内条目和指定参考文件的实际字节，不读取配置密钥。@author WangYunL 2026-12-20
.PARAMETER Entry
JAR 文件条目，可为空。
.PARAMETER Reference
本地参考文件。
.OUTPUTS
相同为真，缺失或内容不同为假。
#>
function Test-WorkspaceEntryBytes($Entry, [IO.FileInfo]$Reference) {
    if (!$Entry -or $Entry.Length -ne $Reference.Length) { return $false }
    $stream = $Entry.Open()
    try {
        $packed = Get-FileHash -InputStream $stream -Algorithm SHA256
        $local = Get-FileHash -LiteralPath $Reference.FullName -Algorithm SHA256
        return $packed.Hash -eq $local.Hash
    } finally { $stream.Dispose() }
}

<#
.SYNOPSIS
核对工作台和分享页中直接引用的本地脚本及样式。@author WangYunL 2026-12-20
.PARAMETER Archive
打开的只读 JAR。
.PARAMETER Name
页面入口名称。
.OUTPUTS
无。异常条目登记到问题清单。
#>
function Test-WorkspaceEntryPage($Archive, [string]$Name) {
    $entry = $Archive.GetEntry($web + $Name)
    if (!$entry) {
        $issues.Add("缺少网页入口 $Name")
        return
    }
    $html = Read-WorkspacePackageText $entry
    $links = [regex]::Matches($html, '(?i)\b(?:src|href)\s*=\s*["'']([^"'']+\.(?:js|css))(?:[?#][^"'']*)?["'']')
    $scripts = 0
    foreach ($link in $links) {
        $path = $link.Groups[1].Value
        if ($path -match '^(?:[a-z]+:|//)') { continue }
        if ($path -match '\.js$') { $scripts++ }
        $path = $path -replace '^(\./|/)', ''
        $resource = $Archive.GetEntry($web + $path)
        if (!$resource -or !$resource.Length) { $issues.Add("$Name 缺失或空的本地引用 $path") }
    }
    if (!$scripts) { $issues.Add("$Name 没有可核对的本地脚本") }
}

$jar = Get-Item -LiteralPath $JarPath
$sqlDir = (Get-Item -LiteralPath (Join-Path $PSScriptRoot '../src/main/resources/db')).FullName
$scripts = @(Get-ChildItem -LiteralPath $sqlDir -File -Filter '*.sql')
if (!$scripts.Count) { throw '缺少工作台 SQL 参考文件' }
# 按业务分包后的类路径核验实现，保留原有的前端标识和协议检查。@author WangYunL 2026-12-23
$features = [ordered]@{
    'PDF 个人草稿' = @('editor/form/PdfFormDraftController', 'pdf-forms/drafts')
    'Word 图文包' = @('word/markdown/WordMarkdownArchive', 'md-zip')
    'Excel 清理空格' = @('workbook/copy/WorkbookTrimSpaces', 'trim-spaces-')
    'PPTX 提取幻灯片' = @('presentation/extract/PresentationExtractController', 'presentation-extract')
    'CSV 选列导出' = @('document/csv/CsvPreviewSearch', 'csv/search/records', 'outputColumns')
    'CSV 选列确认' = @('document/preview/QuickPreviewController', 'X-Office-CSV-Projection', 'X-Office-CSV-Projection')
}
$archive = [IO.Compression.ZipFile]::OpenRead($jar.FullName)
try {
    $duplicates = @($archive.Entries | Group-Object -Property FullName -CaseSensitive | Where-Object { $_.Count -gt 1 })
    if ($duplicates.Count) { $issues.Add("归档内存在 $($duplicates.Count) 个重复路径，无法确认加载内容") }
    foreach ($name in @('index.html', 'share.html')) { Test-WorkspaceEntryPage $archive $name }
    $assets = @($archive.Entries | Where-Object { $_.FullName -clike ($web + 'assets/*.js') })
    $unmatched = [Collections.Generic.List[string]]::new()
    foreach ($feature in $features.Keys) {
        $classPath = $classes + 'com/onlyoffice/' + $features[$feature][0] + '.class'
        $entry = $archive.GetEntry($classPath)
        if (!$entry -or !$entry.Length) {
            $issues.Add("缺少后端实现 $feature")
        } elseif ($features[$feature].Count -gt 2) {
            # 这些类早于选列功能，需要核对编译产物中的方法名或协议标识。@author WangYunL 2026-12-20
            $binary = [IO.StreamReader]::new($entry.Open(), [Text.Encoding]::ASCII)
            try {
                if ($entry.Length -gt 2MB -or !$binary.ReadToEnd().Contains($features[$feature][2])) {
                    $issues.Add("未识别后端功能标识 $feature")
                }
            } finally { $binary.Dispose() }
        }
        $unmatched.Add($feature)
    }
    $hasColumnOrder = $false
    foreach ($asset in $assets) {
        if (!$unmatched.Count -and $hasColumnOrder) { break }
        if ($asset.Length -gt 16MB) { continue }
        $text = Read-WorkspacePackageText $asset
        if ($text.Contains('columnOrder')) { $hasColumnOrder = $true }
        foreach ($key in $unmatched.ToArray()) {
            if ($text.Contains($features[$key][1])) { [void]$unmatched.Remove($key) }
        }
    }
    foreach ($key in $unmatched) { $issues.Add("未识别前端功能标识 $key") }
    if (!$hasColumnOrder) { $issues.Add('未识别前端列序参数') }
    $sqlDifferences = @(
        foreach ($sql in $scripts) {
            if (!(Test-WorkspaceEntryBytes ($archive.GetEntry($classes + 'db/' + $sql.Name)) $sql)) { $sql.Name }
        }
    )
    if ($sqlDifferences.Count) { $issues.Add("有 $($sqlDifferences.Count) 份 SQL 缺失或内容不同") }
    $distCount = 0
    if ($DistPath) {
        $dist = (Get-Item -LiteralPath $DistPath).FullName
        if (!(Test-Path -LiteralPath (Join-Path $dist 'index.html') -PathType Leaf)) { throw '指定目录缺少 dist/index.html' }
        foreach ($file in Get-ChildItem -LiteralPath $dist -File -Recurse -Force) {
            $relative = $file.FullName.Substring($dist.Length).TrimStart('\', '/').Replace('\', '/')
            if ($relative -match '^(vendor/)|(^|/)\.env($|\.)|\.vue$') { continue }
            $distCount++
            if (!(Test-WorkspaceEntryBytes ($archive.GetEntry($web + $relative)) $file)) {
                $issues.Add("前端文件缺失或内容不同 $relative")
            }
        }
    }
    $result = [ordered]@{
        Jar = $jar.FullName
        Passed = $issues.Count -eq 0
        FeatureChecks = $features.Count
        JavascriptFiles = $assets.Count
        ComparedDistFiles = $distCount
        ComparedSqlFiles = $scripts.Count
        SqlDifferences = $sqlDifferences
        Issues = $issues.ToArray()
    }
} finally { $archive.Dispose() }
if ($AsJson) { $result | ConvertTo-Json -Depth 4 } else {
    Write-Output "检查文件 $($result.Jar)"
    Write-Output "功能 $($features.Count) 项，JS $($assets.Count) 份，SQL $($scripts.Count) 份，前端逐文件对照 $distCount 份。"
    foreach ($issue in $issues) { Write-Output "- $issue" }
    if (!$issues.Count) { Write-Output '已通过上述包内容检查。仍需部署后进行实际操作验收。' }
}
if ($issues.Count) { exit 1 }
# 直接从现有 PowerShell 会话调用时，也应覆盖上一条外部命令的退出码。@author WangYunL 2026-12-20
exit 0
