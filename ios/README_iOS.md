# 图书馆（Library Archive）苹果版 iOS / iPadOS 完整指南

本目录是专为 **iPhone / iPad（iOS 16+）** 原生打造的「图书馆」SwiftUI 客户端，与 Android `v2.5.0` 全面对齐核心体验，并针对 iOS 系统深度优化。

## 已全面补齐的核心能力（无阉割版）

1. **满血 Legado 书源引擎**：
   - 原生 `JavaScriptCore` 沙箱，支持 `<js>...</js>`、`@js:`、`{{js}}` 规则及 `java.ajax / post / base64 / md5 / encodeURI / get / put / cookie / source` 桥接；
   - 完整支持 **GBK / GB18030** 搜索编码（解决老中文小说站搜索乱码）、POST/JSON 请求、Legado 下标与切片排除（`.0` / `.-1` / `!0:3`）、`&&` / `||`、简易 XPath、JSONPath 模板插值；
   - 支持 **多页目录连续拉取 (`nextTocUrl`)**、**多页正文自动拼接 (`nextContentUrl`)** 与广告净化正则 (`replaceRegex`)；
   - **宽松 TLS 证书 + 无头 `WKWebView` 渲染与探活**，网站能打开就标“需网页验证”绝不误杀好源，网页登录退出自动同步 Cookie 至全局 `HTTPCookieStorage` 并单源复测，原列表位置 100% 保持；
   - 内置 **可视化书源编辑器**（规则表单 + 原始 JSON 双向编辑）。
2. **文库小说与漫画独立分治**：
   - 顶部「小说｜漫画」独立双频道，各自独立记住上次选定书源、分类与书单，互不干涉；
   - 书源广场支持 iOS 原生左滑删除。
3. **沉浸分页 / 滚动小说与漫画阅读器**：
   - 支持 **按屏自动分页（左/中/右点击 & 滑动翻页）** 与 **上下连续滚动** 自由切换；
   - 右下角极简数字状态栏（当前页/总页 + 全书百分比数字）；
   - 5 套纸张色调、字号/行距调节、快速滑块切章与目录速滑定位、阅读器内直呼全网换源；
   - **原生中文听书 (`AVSpeechSynthesizer`)** 已配置 `.playback` 音频会话，iPhone 开启侧边静音键或锁屏下照常流畅听书；
   - 漫画支持 **纵向条漫 / 左右翻页**、双指缩放与双击 2x 放大；
   - 本地 TXT 文件导入支持 UTF-8 / GB18030 自动识别与智能分章。
4. **放映室（满血影视解析 + 旗舰手势播放器）**：
   - 原生支持：**苹果 CMS v10 (JSON)**、**苹果 CMS XML (`type=0`)**、**TVBox T4**、**`csp_AppYsV2`**、**`csp_XBPQ / XYQHiker / XYQBiu` 网页规则站**、**TVBox 多仓 (`storeHouse` / `urls`) 自动递归展开**、图片隐写 `**` Base64 与 `2423...2324` AES-128-CBC 加密配置解密、**M3U / `#genre#` 直播单** 与本地 MP4/MOV 导入；
   - **旗舰自定义手势播放器**：支持带防盗链 `Referer / User-Agent` 播放、自动断点续播、一键全屏横屏、左滑亮度 / 右滑音量 / 横滑快进快退、双击播停、**长按 2x 临时倍速**、0.75x~3.0x 变速、自适应/铺满/拉伸画面比例、AirPlay 投屏、全屏选集抽屉与防误触锁屏；
   - 遇到网页播放地址自动调用 **无头 `WKWebView` 流媒体嗅探器** 抓取真实 `.m3u8` / `.mp4` 直链。
   > 关于 iOS 系统唯一客观边界：苹果系统安全沙箱不允许任何 App 动态加载 Android `.dex/.jar` 二进制字节码，因此 TVBox 配置里仅依赖 Android `.jar` 的私有加密站会被自动跳过，同时最大限度提取出同仓内所有 CMS / XML / T4 / AppYsV2 / XBPQ / 直播站点。
5. **跨端数据备份迁移、应用内检查更新 & 8 套低饱和档案主题**：
   - 「我的」支持 **导出全量备份 JSON（一键分享/存入文件）** 与 **恢复备份 / 导入 Android Legado 书源 JSON**；
   - **应用内一键检查云端更新**（内置国内加速通道自动回退），支持 **TrollStore 巨魔直装**、**SideStore / AltStore 一键更新** 及 **免登录直链裸下 `.ipa`**；
   - 已配备 1024×1024 高清立式书套几何图标 `AppIcon.png`。

---

## 日常修改与手机一键更新闭环（免 Mac，3 分钟发新版）

1. 在本地修改完功能后，双击运行 **[一键上传到GitHub云打包IPA.bat](./一键上传到GitHub云打包IPA.bat)**（会自动识别已绑定的仓库与系统代理，直接回车即可）；
2. GitHub 云端自动并行编译 **iOS `.ipa`** 与 **Android `.apk`**，约 3~4 分钟自动发布到公开免登录直链页面：
   - **最新直链发版页**：`https://github.com/wuyou1212/library/releases/latest`
   - **SideStore / AltStore 订阅源**：`https://github.com/wuyou1212/library/releases/download/latest/altstore_source.json`（在 SideStore 订阅一次后，今后发新版手机自动提示更新！）
3. **Android 手机**：打开「图书馆 → 我的 → 检查软件更新」，应用内直接走国内加速通道下载并自动拉起系统覆盖安装（不丢书架、书源与记录）；
4. **iPhone 手机**：打开「图书馆 → 我的 → 检查软件更新」，可一键唤起巨魔 / SideStore 覆盖更新，或直接免登录下载最新裸 `.ipa`（也可一键复制直链发给国内微信朋友）。

---

## 没有 Mac 电脑？3 分钟免费云编译出 `.ipa` 并装进你的 iPhone

### 第 1 步：免 Mac 云端编出 `.ipa`
1. 在 [GitHub](https://github.com) 免费注册/登录账号，点右上角 `+` → **New repository**，建一个空仓库（可选 **Private 私有**，完全保密）；
2. 在你的 Windows 电脑上双击运行同目录下的 **[一键上传到GitHub云打包IPA.bat](./一键上传到GitHub云打包IPA.bat)**，粘贴刚刚新建仓库的链接并回车；
   *(如果习惯网页操作，也可以直接在 GitHub 网页上传 `ios/` 与 `.github/` 两个文件夹)*
3. 打开你的 GitHub 仓库 → 点击顶部 **Actions** → 看到 **Build iOS IPA (图书馆)** 正在免费用苹果云端 `macos-15` 编译，等待约 **3~4 分钟** 变成绿色对勾；
4. 点进该次构建页面，拉到底部 **Artifacts**，点击下载 `LibraryArchive-iOS-v1.0.0-IPA`，解压得到 **`图书馆-iOS-v1.0.0.ipa`**。

### 第 2 步：把 `.ipa` 安装到 iPhone / iPad（无需 Mac）
根据你的手机系统版本选择最顺手的一种：
- **方式 A：TrollStore 巨魔商店（强烈推荐，永久不掉签）**
  - 若你的 iPhone 处于 iOS 14.0 – 17.0 支持巨魔的版本，直接把 `图书馆-iOS-v1.0.0.ipa` 发到手机用巨魔打开安装即可，永久免签。
- **方式 B：SideStore（仅首次用 Windows 电脑激活，之后手机上永久自续签无需电脑！）**
  - 用 Windows 上的 AltServer / SideStore 把 `图书馆-iOS-v1.0.0.ipa` 装进手机，之后每 7 天在手机上点一下刷新即可，彻底摆脱电脑。
- **方式 C：Sideloadly / 爱思助手（Windows 电脑接数据线直接签装）**
  - 手机插上 Windows 电脑，打开 **Sideloadly** 或 **爱思助手 → 工具箱 → IPA 签名**，拖入 `图书馆-iOS-v1.0.0.ipa`，输入免费 Apple ID 一键装到手机；
  - 首次打开前到 iPhone **设置 → 通用 → VPN与设备管理** 中点“信任”你的 Apple ID 即可畅用。
- **方式 D：个人证书 / 轻松签 / 魔术师（零电脑纯手机安装）**
  - 若你有个人开发者证书或共享企业/个人签名，直接把 `.ipa` 发到手机导入签名工具即可安装。
