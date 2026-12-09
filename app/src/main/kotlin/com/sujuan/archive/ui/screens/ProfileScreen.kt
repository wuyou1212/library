package com.sujuan.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.engine.AppReleaseInfo
import com.sujuan.archive.data.engine.AppUpdateEngine
import com.sujuan.archive.data.model.ArchiveSettings
import java.io.File
import kotlinx.coroutines.launch
import com.sujuan.archive.data.model.ArchiveThemePreset
import com.sujuan.archive.ui.components.ArchivePageHeader
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import com.sujuan.archive.ui.theme.paletteForPreset

/**
 * Tab 4 · 我的页（`04 / Profile & sources`）。
 * - 馆藏纯数字统计卡（tabular-nums）
 * - 书源管理与精品书源直达入口
 * - ★ 8 套低饱和档案主题可视化色卡选择器（4 套浅色 + 4 套深色）
 * - 诊断崩溃日志查看与清空
 */
@Composable
fun ProfileScreen(
  shelfCount: Int,
  localCount: Int,
  totalSourceCount: Int,
  enabledSourceCount: Int,
  subscriptionCount: Int,
  settings: ArchiveSettings,
  onOpenSourcesInstalled: () -> Unit,
  onOpenSourcesCurated: () -> Unit,
  onOpenVideoSources: () -> Unit = {},
  onOpenBrowseHistory: () -> Unit = {},
  bookHistoryCount: Int = 0,
  videoHistoryCount: Int = 0,
  videoSourceCount: Int = 2,
  onImportSourceFile: () -> Unit,
  onSelectThemePreset: (ArchiveThemePreset) -> Unit = {},
  onToggleDarkTheme: () -> Unit,
  onToggleGridLines: () -> Unit,
  onSetSearchConcurrency: (Int) -> Unit = {},
  onRestoreBuiltinSources: () -> Unit,
  onExportSourcesCopy: () -> Unit,
  onReadCrashLog: () -> String? = { null },
  onClearCrashLog: () -> Unit = {},
  onShowToast: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val activePreset = settings.effectiveThemePreset
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val (currentVerName, currentVerCode) = remember(context) { AppUpdateEngine.currentVersion(context) }

  var showCrashDialog by remember { mutableStateOf(false) }
  var crashLogText by remember { mutableStateOf<String?>(null) }

  var isCheckingUpdate by remember { mutableStateOf(false) }
  var showUpdateDialog by remember { mutableStateOf(false) }
  var latestRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
  var isDownloadingUpdate by remember { mutableStateOf(false) }
  var downloadProgress by remember { mutableStateOf(0f) }
  var downloadStatusText by remember { mutableStateOf("") }
  var downloadedApkFile by remember { mutableStateOf<File?>(null) }

  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
  ) {
    ArchivePageHeader(
      title = "我的",
      subtitle = "馆藏、历史与个性化设置",
      actions = {
        CircleIconAction(
          icon = if (activePreset.isDark) ArchiveIcons.Sun else ArchiveIcons.Moon,
          contentDescription = "快速切换浅色或夜间模式",
          onClick = onToggleDarkTheme,
        )
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    // 馆藏统计纯数字行（三卡严格等高、大数字不换行）
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal),
      horizontalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
    ) {
      ArchiveStatCell(label = "书架藏书", value = shelfCount.toString(), unit = "本", modifier = Modifier.weight(1f))
      ArchiveStatCell(label = "本地档案", value = localCount.toString(), unit = "册", modifier = Modifier.weight(1f))
      ArchiveStatCell(
        label = "启用书源",
        value = enabledSourceCount.toString(),
        unit = "/$totalSourceCount",
        modifier = Modifier.weight(1.15f),
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.lg))

    // ★ 醒目直达「历史浏览」卡片（阅读历史 + 观影历史聚合记录）
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal)
        .clip(RoundedCornerShape(ArchiveRadius.card))
        .background(colors.surface)
        .border(0.75.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.card))
        .clickable(onClick = onOpenBrowseHistory)
        .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(38.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(colors.surfaceRaised)
          .border(0.6.dp, colors.hairline, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = ArchiveIcons.Clock,
          contentDescription = null,
          tint = colors.inkPrimary,
          modifier = Modifier.size(18.dp),
        )
      }
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "历史浏览",
          style = ArchiveType.cardTitle,
          color = colors.inkPrimary,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = if (bookHistoryCount + videoHistoryCount == 0) {
            "查看最近读过的小说漫画与看过的影视"
          } else {
            "阅读 $bookHistoryCount 条 · 观影 $videoHistoryCount 条，点击随时续看"
          },
          style = ArchiveType.caption,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "${bookHistoryCount + videoHistoryCount}",
        style = ArchiveType.tabularCount,
        color = colors.inkSecondary,
      )
      Spacer(modifier = Modifier.width(4.dp))
      Icon(
        imageVector = ArchiveIcons.ChevronRight,
        contentDescription = null,
        tint = colors.inkMuted,
        modifier = Modifier.size(16.dp),
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.xl))

    ArchiveSectionHeader(
      indexLabel = "",
      title = "主题外观",
      trailing = {
        Text(
          text = activePreset.label,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    // 4×2 精致低饱和档案主题色卡网格（前 4 浅色、后 4 深色）
    val lightPresets = remember { ArchiveThemePreset.entries.filter { !it.isDark } }
    val darkPresets = remember { ArchiveThemePreset.entries.filter { it.isDark } }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      ThemePresetGroupRow(
        groupCaption = "日间纸色 · Light",
        presets = lightPresets,
        activePreset = activePreset,
        onSelect = onSelectThemePreset,
      )
      ThemePresetGroupRow(
        groupCaption = "夜间墨色 · Dark",
        presets = darkPresets,
        activePreset = activePreset,
        onSelect = onSelectThemePreset,
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal)
        .clip(RoundedCornerShape(ArchiveRadius.card))
        .background(colors.surface.copy(alpha = 0.92f))
        .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card)),
    ) {
      SettingToggleRow(
        icon = ArchiveIcons.LayoutGrid,
        title = "档案方格底纸",
        subtitle = "在主页背景显示极细 60dp 建筑参考网格线",
        checked = settings.showShelfGridLines,
        onCheckedChange = { onToggleGridLines() },
      )
      HairlineDivider()
      SettingConcurrencyRow(
        icon = ArchiveIcons.GlobeSource,
        title = "搜索与换源并发线程",
        subtitle = "默认 16 线程兼顾速度与流畅；退出窗口后台续搜并保留缓存",
        selectedThreads = settings.searchConcurrency,
        options = listOf(8, 16, 24),
        onSelect = onSetSearchConcurrency,
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.xl))

    ArchiveSectionHeader(
      indexLabel = "",
      title = "书源与影视扩展",
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal)
        .clip(RoundedCornerShape(ArchiveRadius.card))
        .background(colors.surface.copy(alpha = 0.92f))
        .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card)),
    ) {
      SettingNavRow(
        icon = ArchiveIcons.GlobeSource,
        title = "已装书源管理",
        meta = "$enabledSourceCount 个启用",
        subtitle = "开关、测速校验、登录验证、六标签编辑器与清理",
        onClick = onOpenSourcesInstalled,
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.FilmReel,
        title = "影视扩展与仓库管理",
        meta = "$videoSourceCount 个启用",
        subtitle = "支持 TVBox 单/多仓、欧歌双龙、饭太硬、Mangayomi JS、苹果 CMS 与 M3U",
        onClick = onOpenVideoSources,
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.Download,
        title = "主流精品书源库",
        meta = "$subscriptionCount 个合集",
        subtitle = "内置 XIU2、YCK 源仓库、Yiove、大灰狼、轻小说与漫画源一键订阅",
        onClick = onOpenSourcesCurated,
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.CodeJson,
        title = "导入本地 JSON 书源",
        meta = ".json",
        subtitle = "支持 Legado 单个对象或批量数组 JSON 文件",
        onClick = onImportSourceFile,
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.Copy,
        title = "复制导出全部书源",
        meta = "JSON",
        subtitle = "将当前所有书源序列化为 Legado JSON 写入剪贴板",
        onClick = onExportSourcesCopy,
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.Download,
        title = "检查软件更新",
        meta = if (isCheckingUpdate) "检查中..." else "v$currentVerName",
        subtitle = "直连云端发布通道（含国内加速线路），应用内一键下载覆盖安装",
        onClick = {
          if (isCheckingUpdate) return@SettingNavRow
          isCheckingUpdate = true
          scope.launch {
            val res = AppUpdateEngine.checkForUpdate(context)
            isCheckingUpdate = false
            res.onSuccess { info ->
              latestRelease = info
              downloadedApkFile = null
              downloadProgress = 0f
              downloadStatusText = ""
              if (info.hasUpdate) {
                showUpdateDialog = true
              } else {
                onShowToast("当前已是最新版本 v${info.currentVersionName}")
              }
            }.onFailure { err ->
              onShowToast("检查更新失败：${err.message ?: "请检查网络"}")
            }
          }
        },
      )
      HairlineDivider()
      SettingNavRow(
        icon = ArchiveIcons.Bug,
        title = "运行诊断与崩溃日志",
        meta = "查看",
        subtitle = "若曾遇到异常退出，可在此复制堆栈日志用于排查",
        onClick = {
          crashLogText = onReadCrashLog()
          showCrashDialog = true
        },
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.xl))

    ArchiveSectionHeader(
      indexLabel = "",
      title = "关于图书馆",
    )
    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))
    Text(
      text = "图书馆 · Library Archive v$currentVerName (Build $currentVerCode)\n纯净无预装演示数据的本地阅读与观影工具，兼容 Legado 3.0 书源规则、TVBox 单/多仓（含 Spider JAR / 网盘配置交互 / 欧歌双龙 / 2423 AES 加密 / 伪装图 Base64 / 中文域名 / T4 / 直播单）、Mangayomi JavaScript 扩展、苹果 CMS v10 与 M3U/#genre#，内置 Media3 双态影院播放器、Android 原生 TTS 听书、交互式网页验证窗口与云端一键自更新。",
      style = ArchiveType.caption,
      color = colors.inkMuted,
      modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.dockClearance))
  }

  if (showUpdateDialog) {
    val info = latestRelease
    if (info != null) {
      AlertDialog(
        onDismissRequest = { if (!isDownloadingUpdate) showUpdateDialog = false },
        containerColor = colors.surface,
        title = {
          Text(
            text = "发现新版本 v${info.versionName}",
            style = ArchiveType.featuredBookTitle,
            color = colors.inkPrimary,
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val sizeLabel = if (info.sizeBytes > 0) {
              String.format(" · %.1f MB", info.sizeBytes / (1024f * 1024f))
            } else {
              ""
            }
            Text(
              text = "当前 v${info.currentVersionName} → 最新 v${info.versionName}$sizeLabel",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
            )
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceSubtle)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            ) {
              Text(
                text = info.releaseNotes,
                style = ArchiveType.body,
                color = colors.inkSecondary,
              )
            }
            if (isDownloadingUpdate || downloadStatusText.isNotEmpty()) {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                  progress = { downloadProgress.coerceIn(0f, 1f) },
                  modifier = Modifier.fillMaxWidth(),
                  color = colors.inkPrimary,
                  trackColor = colors.surfaceSubtle,
                )
                Text(
                  text = downloadStatusText,
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                )
              }
            }
          }
        },
        confirmButton = {
          val readyFile = downloadedApkFile
          if (readyFile != null && readyFile.exists()) {
            TextButton(onClick = {
              val warn = AppUpdateEngine.launchApkInstaller(context, readyFile)
              if (warn != null) onShowToast(warn)
            }) {
              Text("立即安装", color = colors.inkPrimary)
            }
          } else {
            TextButton(
              enabled = !isDownloadingUpdate,
              onClick = {
                isDownloadingUpdate = true
                downloadProgress = 0f
                downloadStatusText = "正在连接国内加速通道下载安装包..."
                scope.launch {
                  val dl = AppUpdateEngine.downloadApk(context, info.downloadUrl) { done, total ->
                    val mbDone = done / (1024f * 1024f)
                    if (total > 0L) {
                      val mbTotal = total / (1024f * 1024f)
                      downloadProgress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                      downloadStatusText = String.format("已下载 %.1f / %.1f MB (%d%%)", mbDone, mbTotal, (downloadProgress * 100).toInt())
                    } else {
                      downloadStatusText = String.format("已下载 %.1f MB...", mbDone)
                    }
                  }
                  isDownloadingUpdate = false
                  dl.onSuccess { apkFile ->
                    downloadedApkFile = apkFile
                    downloadProgress = 1f
                    downloadStatusText = "下载完成，正在拉起系统安装器（覆盖安装不丢数据）"
                    val warn = AppUpdateEngine.launchApkInstaller(context, apkFile)
                    if (warn != null) onShowToast(warn)
                  }.onFailure { err ->
                    downloadStatusText = "下载失败：${err.message ?: "网络异常"}"
                  }
                }
              },
            ) {
              Text(if (isDownloadingUpdate) "下载中..." else "立即更新", color = colors.inkPrimary)
            }
          }
        },
        dismissButton = {
          if (!isDownloadingUpdate) {
            TextButton(onClick = { showUpdateDialog = false }) {
              Text("稍后再说", color = colors.inkMuted)
            }
          }
        },
      )
    }
  }

  if (showCrashDialog) {
    AlertDialog(
      onDismissRequest = { showCrashDialog = false },
      containerColor = colors.surface,
      title = { Text("最近崩溃日志", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        val log = crashLogText
        if (log.isNullOrBlank()) {
          Text(
            text = "运行正常，暂无未捕获崩溃记录。",
            style = ArchiveType.body,
            color = colors.inkSecondary,
          )
        } else {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 300.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surfaceSubtle)
              .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
              .verticalScroll(rememberScrollState())
              .padding(10.dp),
          ) {
            Text(text = log, style = ArchiveType.indexMeta, color = colors.inkSecondary)
          }
        }
      },
      confirmButton = {
        Row {
          if (!crashLogText.isNullOrBlank()) {
            TextButton(onClick = {
              clipboard.setText(AnnotatedString(crashLogText.orEmpty()))
              onShowToast("已复制诊断日志到剪贴板")
            }) { Text("复制", color = colors.inkPrimary) }
            TextButton(onClick = {
              onClearCrashLog()
              crashLogText = null
            }) { Text("清空", color = colors.statusError) }
          }
          TextButton(onClick = { showCrashDialog = false }) {
            Text("关闭", color = colors.inkPrimary)
          }
        }
      },
    )
  }
}

@Composable
private fun ThemePresetGroupRow(
  groupCaption: String,
  presets: List<ArchiveThemePreset>,
  activePreset: ArchiveThemePreset,
  onSelect: (ArchiveThemePreset) -> Unit,
) {
  val colors = ArchiveTheme.colors
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(text = groupCaption, style = ArchiveType.indexMeta, color = colors.inkMuted)
    val chunked = presets.chunked(2)
    chunked.forEach { pair ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        pair.forEach { preset ->
          ThemeSwatchCard(
            preset = preset,
            selected = preset == activePreset,
            onClick = { onSelect(preset) },
            modifier = Modifier.weight(1f),
          )
        }
        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
      }
    }
  }
}

/**
 * 迷你档案书盒主题预览卡：直接呈现真实纸底、书盒纸板、主墨色条与 4×4 方块印记
 */
@Composable
private fun ThemeSwatchCard(
  preset: ArchiveThemePreset,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val appColors = ArchiveTheme.colors
  val sample = remember(preset) { paletteForPreset(preset) }

  Row(
    modifier = modifier
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(appColors.surface.copy(alpha = 0.94f))
      .border(
        width = if (selected) 1.5.dp else 0.75.dp,
        color = if (selected) appColors.inkPrimary else appColors.hairline,
        shape = RoundedCornerShape(ArchiveRadius.card),
      )
      .clickable(role = Role.RadioButton, onClick = onClick)
      .padding(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    // 微缩主题预览窗（纸底 + 迷你立式书脊 + 招牌横线与 4×4 墨点）
    Box(
      modifier = Modifier
        .size(width = 40.dp, height = 46.dp)
        .clip(RoundedCornerShape(6.dp))
        .background(sample.background)
        .border(0.75.dp, sample.borderStrong, RoundedCornerShape(6.dp))
        .padding(5.dp),
    ) {
      Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .weight(1f)
              .height(1.dp)
              .background(sample.hairline),
          )
          Spacer(modifier = Modifier.width(2.dp))
          Box(
            modifier = Modifier
              .size(3.5.dp)
              .background(sample.inkPrimary),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(3.dp),
          verticalAlignment = Alignment.Bottom,
        ) {
          Box(
            modifier = Modifier
              .width(7.dp)
              .height(21.dp)
              .background(sample.bookBoardSpine)
              .border(0.6.dp, sample.bookEdge),
          )
          Box(
            modifier = Modifier
              .weight(1f)
              .height(26.dp)
              .background(sample.bookBoardFront)
              .border(0.6.dp, sample.bookEdge)
              .padding(3.dp),
            contentAlignment = Alignment.BottomStart,
          ) {
            Box(
              modifier = Modifier
                .fillMaxWidth(0.75f)
                .height(3.dp)
                .background(sample.primaryButtonBg),
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.width(10.dp))

    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = preset.label,
          style = ArchiveType.cardTitle,
          color = appColors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (selected) {
          Box(
            modifier = Modifier
              .size(5.dp)
              .background(appColors.inkPrimary),
          )
        }
      }
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = preset.subtitle,
        style = ArchiveType.indexMeta,
        color = appColors.inkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun ArchiveStatCell(
  label: String,
  value: String,
  unit: String,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface.copy(alpha = 0.92f))
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .padding(horizontal = ArchiveSpacing.sm, vertical = ArchiveSpacing.md),
  ) {
    Text(text = label, style = ArchiveType.caption, color = colors.inkMuted)
    Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
    Row(verticalAlignment = Alignment.Bottom) {
      Text(
        text = value,
        style = ArchiveType.statFigure,
        color = colors.inkPrimary,
        maxLines = 1,
        softWrap = false,
      )
      Spacer(modifier = Modifier.width(3.dp))
      Text(
        text = unit,
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        modifier = Modifier.padding(bottom = 3.dp),
      )
    }
  }
}

@Composable
private fun SettingNavRow(
  icon: ImageVector,
  title: String,
  meta: String,
  subtitle: String,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = ArchiveSpacing.md, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.inkSecondary,
        modifier = Modifier.size(18.dp),
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = ArchiveType.control, color = colors.inkPrimary)
      Spacer(modifier = Modifier.height(2.dp))
      Text(text = subtitle, style = ArchiveType.caption, color = colors.inkMuted)
    }
    Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
    Text(text = meta, style = ArchiveType.indexMeta, color = colors.inkMuted)
    Spacer(modifier = Modifier.width(4.dp))
    Icon(
      imageVector = ArchiveIcons.ChevronRight,
      contentDescription = null,
      tint = colors.inkMuted,
      modifier = Modifier.size(15.dp),
    )
  }
}

@Composable
private fun SettingToggleRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onCheckedChange(!checked) }
      .padding(horizontal = ArchiveSpacing.md, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.inkSecondary,
        modifier = Modifier.size(18.dp),
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = ArchiveType.control, color = colors.inkPrimary)
      Spacer(modifier = Modifier.height(2.dp))
      Text(text = subtitle, style = ArchiveType.caption, color = colors.inkMuted)
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors = SwitchDefaults.colors(
        checkedThumbColor = colors.primaryButtonFg,
        checkedTrackColor = colors.primaryButtonBg,
        uncheckedThumbColor = colors.inkMuted,
        uncheckedTrackColor = colors.surfaceSubtle,
        uncheckedBorderColor = colors.borderStrong,
      ),
    )
  }
}

@Composable
private fun SettingConcurrencyRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  selectedThreads: Int,
  options: List<Int>,
  onSelect: (Int) -> Unit,
) {
  val colors = ArchiveTheme.colors
  val activeOption = options.minByOrNull { kotlin.math.abs(it - selectedThreads) } ?: 16
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.md, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.inkSecondary,
        modifier = Modifier.size(18.dp),
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = ArchiveType.control, color = colors.inkPrimary)
      Spacer(modifier = Modifier.height(2.dp))
      Text(text = subtitle, style = ArchiveType.caption, color = colors.inkMuted)
    }
    Spacer(modifier = Modifier.width(8.dp))
    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .background(colors.surfaceSubtle)
        .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
        .padding(2.dp),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      options.forEach { count ->
        val selected = count == activeOption
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) colors.primaryButtonBg else colors.surfaceSubtle)
            .clickable(role = Role.RadioButton) { onSelect(count) }
            .padding(horizontal = 8.dp, vertical = 5.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "$count",
            style = ArchiveType.indexMeta,
            color = if (selected) colors.primaryButtonFg else colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
          )
        }
      }
    }
  }
}

@Composable
private fun HairlineDivider() {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 50.dp)
      .height(0.75.dp)
      .background(ArchiveTheme.colors.hairline),
  )
}
