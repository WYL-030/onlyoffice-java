# 准备固定版本的开源中文字体，也可刷新当前运行的 Document Server。@author WangYunL
[CmdletBinding()]
param(
    [string]$SourceDirectory,
    [switch]$ApplyToRunning,
    [string]$ContainerName = 'spring-boot-onlyoffice-documentserver-1'
)

$ErrorActionPreference = 'Stop'
$fontRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../data/document-fonts'))
$appFontRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../data/pdf-fonts'))
$targetDirectory = '/usr/share/fonts/truetype/custom/office-workspace-cjk'
$manifest = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'document-fonts.json') -Encoding UTF8 -Raw | ConvertFrom-Json
$serverFonts = $manifest | Where-Object { !$_.applicationOnly }
if ($SourceDirectory) {
    $SourceDirectory = (Resolve-Path -LiteralPath $SourceDirectory).ProviderPath
}

function Test-FontHash($Path, $Hash) {
    return (Test-Path -LiteralPath $Path -PathType Leaf) -and
        ((Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -eq $Hash)
}

function Install-LocalFont($Font) {
    $directory = if ($Font.applicationOnly) { $appFontRoot } else { $fontRoot }
    $target = Join-Path $directory $Font.name
    if (Test-FontHash $target $Font.sha256) { return }
    # 旧的离线字体包可继续用于文档服务，目录页字体另放入同一离线来源。@author WangYunL
    if ($SourceDirectory -and $Font.applicationOnly -and !(Test-Path -LiteralPath (Join-Path $SourceDirectory $Font.name) -PathType Leaf)) {
        return
    }

    $temporary = Join-Path $directory ('.' + $Font.name + '.' + [Guid]::NewGuid().ToString('N') + '.part')
    try {
        if ($SourceDirectory) {
            Copy-Item -LiteralPath (Join-Path $SourceDirectory $Font.name) -Destination $temporary
        } else {
            $curl = Get-Command curl -CommandType Application -ErrorAction Stop
            & $curl.Source --fail --silent --show-error --location --retry 2 --max-time 240 --output $temporary $Font.url
            if ($LASTEXITCODE -ne 0) { throw ('无法下载字体发行文件 ' + $Font.name) }
        }
        if (!(Test-FontHash $temporary $Font.sha256)) {
            throw ('发行文件 SHA-256 与清单不匹配：' + $Font.name)
        }
        if (Test-Path -LiteralPath $target -PathType Leaf) {
            [IO.File]::Replace($temporary, $target, $null)
        } else {
            [IO.File]::Move($temporary, $target)
        }
    } finally {
        if (Test-Path -LiteralPath $temporary -PathType Leaf) { Remove-Item -LiteralPath $temporary }
    }
}

function Invoke-CheckedDocker {
    param([string[]]$DockerArguments)
    & docker @DockerArguments
    if ($LASTEXITCODE -ne 0) { throw ('Docker 命令未完成：' + $DockerArguments[0]) }
}

function Invoke-ContainerShell([string]$Content, [string[]]$ShellArguments = @()) {
    # 通过标准输入传脚本，兼容 Windows PowerShell 对原生命令双引号的处理。@author WangYunL
    (($Content -replace "`r", '') + "`n# end") | & docker exec -i $ContainerName sh -s -- @ShellArguments
    if ($LASTEXITCODE -ne 0) { throw '容器内字体检查或刷新失败。' }
}

function Copy-ContainerFont($Font) {
    $remote = $targetDirectory + '/' + $Font.name
    $temporary = $remote + '.' + [Guid]::NewGuid().ToString('N') + '.part'
    try {
        Invoke-CheckedDocker @('cp', (Join-Path $fontRoot $Font.name), ($ContainerName + ':' + $temporary))
        Invoke-CheckedDocker @('exec', $ContainerName, 'chmod', '644', $temporary)
        Invoke-CheckedDocker @('exec', $ContainerName, 'mv', '-f', $temporary, $remote)
    } finally {
        Invoke-CheckedDocker @('exec', $ContainerName, 'rm', '-f', $temporary)
    }
}

function Refresh-RunningServerFonts {
    if ($ContainerName -notmatch '^[A-Za-z0-9][A-Za-z0-9_.-]+$') { throw '容器名称格式无效。' }
    $running = Invoke-CheckedDocker @('inspect', '--format', '{{.State.Running}}', $ContainerName)
    if ($running -ne 'true') { throw '指定的 Document Server 容器未运行。' }
    # 仅刷新字体索引，官方脚本的 true 参数跳过服务重启和文档缓存清理。@author WangYunL
    $inspectGenerator = @'
set -eu
generator=$(command -v documentserver-generate-allfonts.sh)
grep -Fq 'ONLYOFFICE_DATA_CONTAINER=$1' "$generator"
grep -Fq '[ "$ONLYOFFICE_DATA_CONTAINER" != "true" ]' "$generator"
grep -Fq 'documentserver-flush-cache.sh' "$generator"
'@
    Invoke-ContainerShell $inspectGenerator

    $mounts = Invoke-CheckedDocker @('inspect', '--format', '{{json .Mounts}}', $ContainerName) | ConvertFrom-Json
    if (!($mounts | Where-Object Destination -eq $targetDirectory)) {
        Invoke-CheckedDocker @('exec', $ContainerName, 'mkdir', '-p', $targetDirectory)
        foreach ($font in $serverFonts) { Copy-ContainerFont $font }
    }
    foreach ($font in $serverFonts) {
        $inside = Invoke-CheckedDocker @('exec', $ContainerName, 'sha256sum', ($targetDirectory + '/' + $font.name))
        if (($inside -split '\s+')[0] -ne $font.sha256) {
            throw ('容器内字体文件与清单不匹配：' + $font.name)
        }
    }
    $refresh = @'
set -eu
fc-cache -f "$1"
fc-list :lang=zh family | grep -Fq 'Noto Sans CJK SC'
documentserver-generate-allfonts.sh true
root=/var/www/onlyoffice/documentserver
grep -Fq 'Noto Sans CJK SC' "$root/sdkjs/common/AllFonts.js"
grep -Fq 'Noto Serif CJK SC' "$root/sdkjs/common/AllFonts.js"
test -s "$root/server/FileConverter/bin/font_selection.bin"
'@
    Invoke-ContainerShell $refresh @($targetDirectory)
}

New-Item -ItemType Directory -Path $fontRoot -Force | Out-Null
New-Item -ItemType Directory -Path $appFontRoot -Force | Out-Null
foreach ($font in $manifest) { Install-LocalFont $font }
Write-Output ('已核对工作台中文字体目录：' + $fontRoot)
if (Test-Path -LiteralPath (Join-Path $appFontRoot 'NotoSansSC-VF.ttf') -PathType Leaf) {
    Write-Output ('已核对 PDF 目录字体目录：' + $appFontRoot)
}
if ($ApplyToRunning) {
    Refresh-RunningServerFonts
    Write-Output 'Document Server 字体索引已更新。可重新打开文档并运行中文渲染诊断。'
}
