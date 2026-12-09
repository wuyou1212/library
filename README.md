# 图书馆 · Library Reading Archive (v1.2.0)

一款基于原生 **Android（Kotlin + Jetpack Compose）** 打造的低饱和档案纸风格手机小说与漫画阅读器。界面参考日系美术馆立式书套 3D 书架，并按 `/unslop` 规范精修间距、字重与层级；底部悬浮导航采用**双边非对称弹簧物理驱动的半透明液态玻璃胶囊**，支持 **8 套低饱和档案主题**、**书源广场手风琴发现**、**可见 WebView 登录/安全验证窗口**与 **Android 原生 TTS 语音朗读**。

## 核心特性

- **发现页双视图（`DiscoverScreen` + `ExploreCategoryBooksScreen`）**：
  - **立体展架**：修长挺拔的 `2.38 : 1` 立式长方体 3D 等轴测书架（含展台基线导轨、竖排书脊、斜切页纹与上倾封面窗格），搭配单行快捷分类胶囊条、带 `NV`/`CM` 编号与简介摘要的精选书签卡，支持按任意可发现书源动态切榜。
  - **书源广场**：仿 Legado 展开式手风琴书源发现页，支持 `筛选发现` 实时检索、媒介与分组筛选、懒解析 `exploreUrl`（兼容 `layout_flexBasisPercent` 整行标题/2/3/4 列胶囊），点击分类进入独立分页榜单页并支持一键「置入展架」。
- **8 套低饱和档案主题（4 浅 + 4 深）**：
  - 日间纸色：`素纸炭墨`、`旧书宣纸`、`青瓷松烟`、`雾蓝晒图`
  - 夜间墨色：`夜墨石墨`、`子夜靛蓝`、`墨松护眼`、`胡桃暖夜`
  - 底部液态玻璃导航底托与系统状态栏随所选主题自动适配染色。
- **方向同步页面过渡动画**：
  - 主 4 Tab 切换附带与液态玻璃胶囊滑动方向一致的水平视差滑动与淡入淡出过渡；二级页面栈支持推入/返回视差滑动，登录/验证 WebView 采用底部弹出过渡。
- **液态半透明玻璃滑动胶囊底栏（`LiquidGlassNavBar`）**：
  - 实时 120fps 双边非对称阻尼弹簧物理积分（`withFrameNanos`），移动中沿移动方向拉长、到位弹性回弹，边缘带 360° 精细高光描边，支持点按与横向拖拽。
- **高稳定 Legado 3.0 书源引擎（`BookSourceEngine`）**：
  - 真正可取消的协程 OkHttp 调用（`suspendCancellableCoroutine` + `call.cancel()`）、固定工作池（批量搜索/换源彻底禁用无头 WebView、单响应限流 `1 MB`）、共享密封 Rhino JS 原型（`LegadoJsRuntime`）、`largeHeap` 与受控 Coil 单例缓存，适配 255+ 书源稳定检索与换源。
  - 完整修复 Legado `,{"method":...,"headers":...}` 参数拼接导致的 HTTP 404 与封面丢失，支持 404 主域/斜杠/`m.`↔`www.` 自动回退及 `tocUrl` 回退详情页解析。
  - 内置简繁归一化与双语括号别名识别（如 `當時間靜止後(当时间静止后)` → `当时间静止后`）、标签尾部标点清洗（如 `都市,` → `都市`）、Vue `{{item.title}}` 模板去噪、同名多源聚合与严格换源匹配。
  - **六标签可视化书源编辑器（`SourceEditorScreen`）**：支持基本/搜索/发现/详情/目录/正文分栏编辑、常用符号快捷栏与四步实时调试器。
  - **内置公开直连源与主流精品书源订阅库**：见 `app/src/main/assets/curated_sources.json` 与 `source_subscriptions.json`。
- **可见交互式登录 / 安全验证窗口（`SourceAuthWebViewScreen`）**：
  - 遇到 `401 / 403 / 429 / 503`、登录拦截或人机安全验证时，提供可见内置浏览器窗口由用户亲自手动完成登录/验证，点击「完成并重试」自动同步 `CookieManager` 会话 Cookie 到 `ArchiveCookieJar` 并重试加载（不做任何自动化绕过）。
- **双模沉浸阅读器 + TTS 语音朗读 + 本地导入**：
  - **小说阅读器**：6 种护眼纸色（素纸 / 宣纸 / 青纸 / 冷灰 / 夜墨 / 子夜）、字号/行距/边距调节；内置 **TTS 语音朗读（`NovelTtsController`）**，支持逐段高亮、平滑自动滚屏、点段跳播、语速 `0.6x–2.2x`、音调 `0.7x–1.4x`、定时关闭（15/30/60 分）、自动连播下章与系统音色选择。
  - **漫画阅读器**：条漫连续竖滑 / 左右翻页 / 日漫右翻、双指缩放与每图独立防盗链 `Referer` 支持。
  - **本地导入**：支持 `.txt`（UTF-8/GB18030 自动识别 + 智能章回切分）、`.epub`、`.cbz` / `.zip` 漫画压缩包。
- **崩溃日志诊断（`CrashLogger`）**：在「我的 → 运行诊断与崩溃日志」中查看、复制或清空最近异常堆栈。

## 构建与安装

```powershell
# 运行单元测试并构建 Debug APK
.\gradlew.bat testDebugUnitTest assembleDebug

# 输出 APK 路径（支持保留 255+ 已导入书源原地覆盖升级）
# app\build\outputs\apk\debug\app-debug.apk
```

将 `app-debug.apk` 传输至 Android 8.0（API 26）及以上手机安装即可（`versionCode = 3`，`versionName = "1.2.0"`）。

## 免责与许可说明

- 本应用为本地阅读工具与通用规则解析器，不存储或托管任何第三方网络作品。社区书源链接均来自公开维护项目，第三方内容可用性与版权请在使用时自行甄别。
- 界面精修流程遵循 [unslop](https://heydamir.design/unslop) by Damir Sokolovsky ([@heydamir](https://x.com/heydamir)), CC BY 4.0。
