[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host "  图书馆 (Library Archive) iOS 免 Mac 云编译 IPA 一键上传" -ForegroundColor Cyan
Write-Host "============================================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "使用步骤：" -ForegroundColor Yellow
Write-Host "  1. 打开 https://github.com/new 新建一个空仓库（可选 Private 私有）"
Write-Host "  2. 复制仓库地址（例如 https://github.com/你的用户名/library-archive）"
Write-Host ""

$repoUrl = Read-Host "请粘贴你的 GitHub 仓库地址后按回车"
if ([string]::IsNullOrWhiteSpace($repoUrl)) {
    Write-Host "[已取消] 未输入仓库地址。" -ForegroundColor Red
    Read-Host "按回车键退出"
    exit 1
}
$repoUrl = $repoUrl.Trim().TrimEnd("/")
if ($repoUrl -notmatch "\.git$" -and $repoUrl -match "^https?://") {
    $repoUrl = "$repoUrl.git"
}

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
Write-Host "工作目录: $projectRoot" -ForegroundColor DarkGray
Write-Host "Git 路径: $($gitCmd.Source)" -ForegroundColor DarkGray

if (-not (Test-Path ".git")) {
    git init
    git branch -M main
}

# 若未配置过 git 用户名/邮箱，仅在当前仓库自动补全，防止 git commit 报错
$uName = (git config user.name 2>$null)
$uEmail = (git config user.email 2>$null)
if ([string]::IsNullOrWhiteSpace($uName)) { git config user.name "LibraryArchive" }
if ([string]::IsNullOrWhiteSpace($uEmail)) { git config user.email "archive@local.dev" }

# 精简 .gitignore，只推送 iOS 源码与云打包工作流，不上传大型 APK 或 Gradle 缓存
$gitignoreContent = @"
.gradle/
local.properties
build/
app/build/
*.apk
.idea/
.DS_Store
"@
[System.IO.File]::WriteAllText((Join-Path $projectRoot ".gitignore"), $gitignoreContent, (New-Object System.Text.UTF8Encoding($false)))

Write-Host ""
Write-Host "正在打包暂存 ios/ 与 .github/workflows/..." -ForegroundColor Green
git add ios .github .gitignore
git diff --cached --quiet
if ($LASTEXITCODE -ne 0) {
    git commit -m "Build iOS LibraryArchive v1.0.0 IPA"
} else {
    Write-Host "文件已是最新提交状态，直接执行推送。" -ForegroundColor DarkGray
}

git remote remove origin 2>$null
git remote add origin $repoUrl

Write-Host ""
Write-Host "正在推送到 $repoUrl ..." -ForegroundColor Green
Write-Host "（如首次使用 GitHub，请在弹出的登录窗口完成授权登录）" -ForegroundColor Yellow
git push -u origin main --force

if ($LASTEXITCODE -ne 0) {
    Write-Host ""
    Write-Host "[推送失败] 请确认：" -ForegroundColor Red
    Write-Host "  1. 仓库地址是否正确且已存在；"
    Write-Host "  2. GitHub 登录授权是否已完成，或网络能否直连 github.com。"
    Read-Host "按回车键退出"
    exit 1
}

$actionsUrl = ($repoUrl -replace "\.git$", "") + "/actions"
Write-Host ""
Write-Host "============================================================" -ForegroundColor Green
Write-Host "  推送成功！GitHub 正在自动用云端 macOS 为你编译 .ipa！" -ForegroundColor Green
Write-Host "  请打开查看进度: $actionsUrl" -ForegroundColor Cyan
Write-Host "  等待约 3~4 分钟变绿后，在页面底部 Artifacts 下载即可！" -ForegroundColor Green
Write-Host "============================================================" -ForegroundColor Green
Read-Host "按回车键关闭窗口"