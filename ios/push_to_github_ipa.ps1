[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  图书馆 (Library Archive) 双端一键云编译 & 自动发版 (iOS + Android)" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host ""

$gitCmd = Get-Command git -ErrorAction SilentlyContinue
if (-not $gitCmd) {
    foreach ($cand in @("D:\Git\cmd\git.exe", "C:\Program Files\Git\cmd\git.exe", "C:\Program Files (x86)\Git\cmd\git.exe")) {
        if (Test-Path $cand) {
            $env:PATH = "$(Split-Path $cand);$env:PATH"
            $gitCmd = Get-Command git -ErrorAction SilentlyContinue
            break
        }
    }
}
if (-not $gitCmd) {
    Write-Host "[错误] 未检测到 Git，请先安装 Git for Windows。" -ForegroundColor Red
    Read-Host "按回车键退出"
    exit 1
}

$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

if (-not (Test-Path ".git")) {
    git init
    git branch -M main
}

$existingOrigin = (git remote get-url origin 2>$null)
$repoUrl = ""
if (-not [string]::IsNullOrWhiteSpace($existingOrigin) -and ($existingOrigin -match "^https?://|^git@")) {
    Write-Host "检测到已绑定云发布仓库: $existingOrigin" -ForegroundColor Green
    $override = Read-Host "直接按回车使用该仓库（或粘贴新仓库链接替换）"
    if ([string]::IsNullOrWhiteSpace($override)) {
        $repoUrl = $existingOrigin.Trim()
    } else {
        $repoUrl = $override.Trim().TrimEnd("/")
    }
} else {
    $openNew = Read-Host "还没建仓库可输入 y 自动打开新建页；已有仓库直接按回车"
    if ($openNew.Trim().ToLower() -eq "y") {
        Start-Process "https://github.com/new"
    }
    while ($true) {
        $inputUrl = Read-Host "请粘贴完整 GitHub 仓库链接 (以 https://github.com/ 开头)"
        $inputUrl = $inputUrl.Trim().TrimEnd("/")
        if ([string]::IsNullOrWhiteSpace($inputUrl)) { exit 1 }
        if ($inputUrl -match "^https?://[^/]+/.+/.+" -or $inputUrl -match "^git@.+:.+/.+") {
            $repoUrl = $inputUrl
            break
        }
        Write-Host "[格式不对] 请粘贴完整的 https://github.com/用户名/仓库名" -ForegroundColor Red
    }
}

if ($repoUrl -notmatch "\.git$" -and $repoUrl -match "^https?://") {
    $repoUrl = "$repoUrl.git"
}

$releaseNotes = Read-Host "请输入本次更新说明（直接回车则自动使用默认更新日志）"
if ([string]::IsNullOrWhiteSpace($releaseNotes)) {
    $releaseNotes = "双端更新：支持应用内检查软件更新与云端自动直链发版"
}

# 自动检测 Windows 系统代理并临时注入 Git
$gitProxyArgs = @()
try {
    $inet = Get-ItemProperty "HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings" -ErrorAction SilentlyContinue
    if ($inet.ProxyEnable -eq 1 -and -not [string]::IsNullOrWhiteSpace($inet.ProxyServer)) {
        $psrv = $inet.ProxyServer.Trim()
        if ($psrv -notmatch "^https?://|^socks") { $psrv = "http://$psrv" }
        $gitProxyArgs = @("-c", "http.proxy=$psrv", "-c", "https.proxy=$psrv")
        Write-Host "已自动同步系统代理给 Git: $psrv" -ForegroundColor Green
    }
} catch {}

$uName = (git config user.name 2>$null)
$uEmail = (git config user.email 2>$null)
if ([string]::IsNullOrWhiteSpace($uName)) { git config user.name "LibraryArchive" }
if ([string]::IsNullOrWhiteSpace($uEmail)) { git config user.email "archive@local.dev" }

$gitignoreContent = @"
.gradle/
local.properties
build/
app/build/
*.apk
*.ipa
.idea/
.DS_Store
"@
[System.IO.File]::WriteAllText((Join-Path $projectRoot ".gitignore"), $gitignoreContent, (New-Object System.Text.UTF8Encoding($false)))

Write-Host ""
Write-Host "正在打包暂存 iOS + Android 源码与云发布工作流..." -ForegroundColor Green
git add ios .github .gitignore app gradle gradlew gradlew.bat build.gradle.kts settings.gradle.kts gradle.properties README.md 2>$null
git diff --cached --quiet
if ($LASTEXITCODE -ne 0) {
    git commit -m "$releaseNotes"
} else {
    Write-Host "源码无新变动，将触发推送..." -ForegroundColor DarkGray
}

git remote remove origin 2>$null
git remote add origin $repoUrl

Write-Host ""
Write-Host "正在推送到 $repoUrl ..." -ForegroundColor Green
$allArgs = $gitProxyArgs + @("push", "-u", "origin", "main", "--force")
& git @allArgs

if ($LASTEXITCODE -ne 0) {
    Write-Host "[推送失败] 请检查网络或 GitHub 登录授权。" -ForegroundColor Red
    Read-Host "按回车键退出"
    exit 1
}

$baseWeb = $repoUrl -replace "\.git$", ""
$actionsUrl = "$baseWeb/actions"
$releaseUrl = "$baseWeb/releases/latest"
Write-Host ""
Write-Host "================================================================" -ForegroundColor Green
Write-Host "  推送成功！云端正在同时编译最新 iOS .ipa 和 Android .apk！" -ForegroundColor Green
Write-Host "  构建进度页: $actionsUrl" -ForegroundColor Cyan
Write-Host "  免登录直链发版页(约3~4分钟后刷新): $releaseUrl" -ForegroundColor Yellow
Write-Host "  发版完成后，手机在「我的 -> 检查软件更新」即可一键更新！" -ForegroundColor Green
Write-Host "================================================================" -ForegroundColor Green
Start-Process $actionsUrl
Read-Host "按回车键关闭窗口"