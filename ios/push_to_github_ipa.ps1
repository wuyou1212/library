[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host "  图书馆 (Library Archive) iOS 免 Mac 云编译 IPA 一键上传" -ForegroundColor Cyan
Write-Host "============================================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "准备工作（只需 30 秒）：" -ForegroundColor Yellow
Write-Host "  1. 在浏览器打开 https://github.com/new 登录 GitHub"
Write-Host "  2. Repository name 随便填个英文名（例如 library-ios），选 Private(私有) 或 Public"
Write-Host "  3. 点绿色按钮 Create repository 创建空仓库"
Write-Host "  4. 复制页面上显示的仓库链接（格式：https://github.com/你的用户名/仓库名.git）"
Write-Host ""

$openNew = Read-Host "如果还没建仓库，输入 y 自动在浏览器打开新建页；已有仓库直接按回车跳过"
if ($openNew.Trim().ToLower() -eq "y") {
    Start-Process "https://github.com/new"
    Write-Host "已在浏览器打开 GitHub 新建仓库页面，建好后复制链接回到这里粘贴即可。" -ForegroundColor Green
    Write-Host ""
}

$repoUrl = ""
while ($true) {
    $inputUrl = Read-Host "请粘贴完整的 GitHub 仓库链接 (必须以 https://github.com/ 或 git@ 开头)"
    $inputUrl = $inputUrl.Trim().TrimEnd("/")
    if ([string]::IsNullOrWhiteSpace($inputUrl)) {
        Write-Host "[已取消] 未输入仓库地址。" -ForegroundColor Red
        Read-Host "按回车键退出"
        exit 1
    }
    if ($inputUrl -match "^https?://[^/]+/.+/.+" -or $inputUrl -match "^git@.+:.+/.+") {
        $repoUrl = $inputUrl
        break
    }
    Write-Host "[格式不对] 你输入的是 '$inputUrl'，请粘贴完整的仓库网址，例如：https://github.com/张三/library-ios" -ForegroundColor Red
}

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

# 自动检测 Windows 系统代理并临时注入 Git，解决开代理后 git push 连不上 GitHub 的问题
$gitProxyArgs = @()
try {
    $inet = Get-ItemProperty "HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings" -ErrorAction SilentlyContinue
    if ($inet.ProxyEnable -eq 1 -and -not [string]::IsNullOrWhiteSpace($inet.ProxyServer)) {
        $psrv = $inet.ProxyServer.Trim()
        if ($psrv -notmatch "^https?://|^socks") {
            $psrv = "http://$psrv"
        }
        $gitProxyArgs = @("-c", "http.proxy=$psrv", "-c", "https.proxy=$psrv")
        Write-Host "已自动检测到系统代理并同步给 Git: $psrv" -ForegroundColor Green
    }
} catch {}

$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

if (-not (Test-Path ".git")) {
    git init
    git branch -M main
}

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
    Write-Host "iOS 源码已是最新提交，直接推送。" -ForegroundColor DarkGray
}

git remote remove origin 2>$null
git remote add origin $repoUrl

Write-Host ""
Write-Host "正在推送到 $repoUrl ..." -ForegroundColor Green
Write-Host "（如首次推送，请在弹出的 GitHub 登录框点 Sign in with your browser 完成授权）" -ForegroundColor Yellow

$allArgs = $gitProxyArgs + @("push", "-u", "origin", "main", "--force")
& git @allArgs

if ($LASTEXITCODE -ne 0) {
    Write-Host ""
    Write-Host "[推送失败] 常见原因排查：" -ForegroundColor Red
    Write-Host "  1. 尚未登录 GitHub 或弹窗被取消；"
    Write-Host "  2. 仓库链接拼写错误，或不是你本人账号下的仓库；"
    Write-Host "  3. 若你刚才登录时选择用 Token，请确保勾选了 repo 和 workflow 两项权限！"
    Read-Host "按回车键退出"
    exit 1
}

$actionsUrl = ($repoUrl -replace "\.git$", "") + "/actions"
Write-Host ""
Write-Host "============================================================" -ForegroundColor Green
Write-Host "  推送成功！GitHub 正在自动用云端 macOS 为你编译 .ipa！" -ForegroundColor Green
Write-Host "  即将为你自动打开构建进度页: $actionsUrl" -ForegroundColor Cyan
Write-Host "  等待约 3~4 分钟变绿后，拉到页面底部 Artifacts 下载即可！" -ForegroundColor Green
Write-Host "============================================================" -ForegroundColor Green
Start-Process $actionsUrl
Read-Host "按回车键关闭窗口"