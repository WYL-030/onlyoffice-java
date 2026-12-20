# 将导航插件安装到已有的 Document Server 官方插件目录。@author WangYunL
[CmdletBinding()]
param(
    [string]$ContainerName = 'spring-boot-onlyoffice-documentserver-1'
)

$ErrorActionPreference = 'Stop'
$pluginDirectory = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../src/main/resources/public/api/comparison-navigation'))
$targetDirectory = '/var/www/onlyoffice/documentserver/sdkjs-plugins/office-compare-navigation'
if (!(Test-Path -LiteralPath (Join-Path $pluginDirectory 'config.json'))) {
    throw '未找到文档比较导航插件。'
}
& docker inspect --format '{{.State.Running}}' $ContainerName | Out-Null
if ($LASTEXITCODE -ne 0) { throw '未找到指定的 Document Server 容器。' }
& docker exec $ContainerName mkdir -p $targetDirectory
if ($LASTEXITCODE -ne 0) { throw '创建插件目录失败。' }
& docker cp (Join-Path $pluginDirectory '.') ($ContainerName + ':' + $targetDirectory)
if ($LASTEXITCODE -ne 0) { throw '复制导航插件失败。' }
# Document Server 可能优先发出已预压缩的旧文件，逐个重建本插件的 gzip。@author WangYunL
$refreshGzip = @'
set -eu
cd "$1"
for file in config.json index.html plugin.js viewport-scroll.js viewport-content.js viewport-zoom.js viewport-find.js workbook/config.json workbook/index.html workbook/plugin.js workbook/translations/langs.json translations/langs.json; do
    gzip -n -c "$file" > "$file.gz.tmp"
    chmod 644 "$file.gz.tmp"
    mv -f "$file.gz.tmp" "$file.gz"
done
'@
& docker exec $ContainerName sh -c ($refreshGzip -replace "`r", '') refresh-navigation $targetDirectory
if ($LASTEXITCODE -ne 0) { throw '刷新导航插件预压缩文件失败。' }
Write-Output '文档比较导航插件已安装。重新打开比较页面后生效。'
