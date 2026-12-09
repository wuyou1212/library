package com.sujuan.archive.data.model

import kotlinx.serialization.Serializable

/**
 * 影视源协议类型：
 * - [BUILTIN_OPEN]：内置合法开源/公版影片与公开 API（Blender 开源电影馆、Internet Archive）
 * - [MANGAYOMI_JS]：Mangayomi JavaScript 扩展（`anime_index.json` 或单文件 `.js`）
 * - [MACCMS_JSON]：苹果 CMS v10 通用 JSON / XML 影视采集接口（`?ac=videolist`）
 * - [TVBOX_T4]：TVBox T4 开放式 HTTP JSON 远程站点接口（`?ac=list` / `?wd=` / `?ids=` / `?play=`）
 * - [M3U_PLAYLIST]：M3U / M3U8 / TVBox `#genre#` / JSON 直播与点播片单
 */
@Serializable
enum class VideoSourceKind(val label: String, val badge: String) {
  BUILTIN_OPEN("开源直连", "OPEN"),
  TVBOX_SPIDER("TVBox 站", "TVBOX"),
  MANGAYOMI_JS("Mangayomi JS", "JS"),
  MACCMS_JSON("苹果 CMS API", "CMS"),
  TVBOX_T4("TVBox T4 接口", "T4"),
  M3U_PLAYLIST("M3U / 直播单", "LIVE"),
}

/**
 * 影视站点分类标签（如 TVBox `homeContent` 返回的 `电影 / 剧集 / 动漫 / 综艺` 或苹果 CMS `class`）
 */
@Serializable
data class VideoCategory(
  val id: String,
  val name: String,
)

/**
 * 已安装 / 已订阅的影视扩展源
 */
@Serializable
data class VideoSource(
  val id: String,
  val name: String,
  val kind: VideoSourceKind = VideoSourceKind.MANGAYOMI_JS,
  val baseUrl: String = "",
  val apiUrl: String = "",
  val lang: String = "zh",
  val iconUrl: String? = null,
  val version: String = "1.0.0",
  val repoUrl: String? = null,
  val sourceCodeUrl: String? = null,
  /** Mangayomi `sourceCodeLanguage`：`0 = Dart`（暂不支持），`1 = JavaScript` */
  val sourceCodeLanguage: Int = 1,
  /** Mangayomi `itemType`：`0 = 漫画`，`1 = 影视/动漫`，`2 = 小说` */
  val itemType: Int = 1,
  val typeSource: String = "single",
  val isNsfw: Boolean = false,
  val hasCloudflare: Boolean = false,
  val enabled: Boolean = true,
  val hasCachedCode: Boolean = false,
  val dateFormat: String = "",
  val dateFormatLocale: String = "",
  val additionalParams: String = "",
  val notes: String = "",
  /** TVBox 站点字段（均有默认值，老配置无损升级） */
  val siteKey: String = "",
  val spiderJarUrl: String = "",
  val spiderExt: String = "",
  val searchable: Boolean = true,
  /** TVBox 站点默认卡片展示样式（`oval` 圆形配置图标 / `rect` 卡片 / `list` 列表）与宽高比 */
  val styleType: String = "",
  val styleRatio: Float = 0f,
  /** 扩展专属 `SharedPreferences` 持久化键值（如代理地址、画质/字幕语言等） */
  val preferences: Map<String, String> = emptyMap(),
  val addedAt: Long = 0L,
  val lastUpdatedAt: Long = 0L,
) {
  val isSupportedRuntime: Boolean
    get() = when (kind) {
      VideoSourceKind.MANGAYOMI_JS -> sourceCodeLanguage == 1
      else -> true
    }

  val displayLang: String
    get() = when (lang.lowercase()) {
      "zh", "zh-cn", "zh-hans" -> "中文"
      "zh-tw", "zh-hk", "zh-hant" -> "繁中"
      "en" -> "EN"
      "ja", "jp" -> "JP"
      "all", "multi" -> "多语"
      else -> lang.uppercase().ifBlank { "ALL" }
    }
}

/**
 * 已添加的 Mangayomi 扩展仓库索引记录
 */
@Serializable
data class VideoRepoRecord(
  val url: String,
  val name: String,
  val totalCount: Int = 0,
  val supportedJsCount: Int = 0,
  val lastSyncedAt: Long = 0L,
)

/**
 * Mangayomi `anime_index.json` / `const mangayomiSources = [...]` 单条扩展元数据
 */
@Serializable
data class MangayomiIndexEntry(
  val name: String = "",
  val id: Long? = null,
  val baseUrl: String = "",
  val apiUrl: String = "",
  val lang: String = "en",
  val typeSource: String = "single",
  val iconUrl: String? = null,
  val dateFormat: String = "",
  val dateFormatLocale: String = "",
  val isNsfw: Boolean = false,
  val hasCloudflare: Boolean = false,
  val sourceCodeUrl: String = "",
  val version: String = "0.1.0",
  val isManga: Boolean = false,
  val itemType: Int = 1,
  val isFullData: Boolean = false,
  val appMinVerReq: String = "",
  val additionalParams: String = "",
  val sourceCodeLanguage: Int = 1,
  val notes: String = "",
  val pkgPath: String = "",
)

/**
 * 统一影视条目模型（动漫、剧集、电影、纪录片、M3U 频道与本地视频）
 */
@Serializable
data class VideoItem(
  val id: String,
  val title: String,
  val catalogCode: String = "VD-00001",
  val link: String = "",
  val posterUrl: String? = null,
  /** 内置无字 2:3 胶片档案海报 drawable 名称 */
  val posterDrawableName: String? = null,
  /** 内置无字 16:9 银幕剧照头图 drawable 名称 */
  val heroDrawableName: String? = null,
  val posterReferer: String? = null,
  val sourceId: String = "builtin:blender",
  val sourceName: String = "开源电影馆",
  val lang: String = "多语",
  val year: String = "",
  val status: String = "正片",
  val qualityHint: String = "",
  val durationHint: String = "",
  val director: String = "",
  val genres: List<String> = emptyList(),
  val description: String = "",
  val totalEpisodes: Int = 0,
  val isLocal: Boolean = false,
  val localUri: String? = null,
  val inWatchlist: Boolean = false,
  val addedAt: Long = 0L,
  val lastWatchedAt: Long = 0L,
  val lastEpisodeIndex: Int = 0,
  val lastEpisodeTitle: String = "",
  val lastPositionMs: Long = 0L,
  val lastDurationMs: Long = 0L,
  /** TVBox 交互配置与文件夹协议字段（对齐 OK影视 `Vod.action` / `vod_tag` / `style`） */
  val action: String = "",
  val vodTag: String = "",
  val styleType: String = "",
  val styleRatio: Float = 0f,
) {
  val isAction: Boolean
    get() = action.isNotBlank() || vodTag.equals("action", ignoreCase = true)

  val isFolder: Boolean
    get() = vodTag.equals("folder", ignoreCase = true)

  val progressFraction: Float
    get() = if (lastDurationMs > 1_000L) (lastPositionMs.toFloat() / lastDurationMs).coerceIn(0f, 1f) else 0f

  fun metaSummary(): String = listOf(year, status, qualityHint.ifBlank { durationHint })
    .filter { it.isNotBlank() }
    .joinToString(" · ")
}

/**
 * 影视分集 / 播放线路条目
 */
@Serializable
data class VideoEpisode(
  val index: Int,
  val name: String,
  val url: String,
  /** 线路/字幕组分组名（如 MacCMS `$$$` 多线路或 Mangayomi `scanlator`） */
  val group: String = "主线路",
  val dateUpload: String = "",
  val durationHint: String = "",
  /** 直链地址（内置开源源、M3U、MacCMS、本地视频可直接播放，无需二次 JS 解析） */
  val directStreamUrl: String? = null,
)

/**
 * 外挂字幕轨（WebVTT / SRT / ASS）
 */
@Serializable
data class VideoSubtitleTrack(
  val file: String,
  val label: String = "字幕",
  val lang: String = "",
)

/**
 * 单个可播放视频流候选（清晰度 / 备用节点 / 防盗链请求头 / 字幕）
 */
@Serializable
data class VideoStreamCandidate(
  val url: String,
  val originalUrl: String = "",
  val quality: String = "默认线路",
  val headers: Map<String, String> = emptyMap(),
  val subtitles: List<VideoSubtitleTrack> = emptyList(),
)

/**
 * 影视分类/分页返回
 */
data class VideoFeedPage(
  val items: List<VideoItem>,
  val hasNextPage: Boolean = false,
  val categories: List<VideoCategory> = emptyList(),
  val styleType: String = "",
  val styleRatio: Float = 0f,
)

/**
 * 扩展设置项（兼容 Mangayomi `getSourcePreferences()`）
 */
data class VideoSourcePreferenceItem(
  val key: String,
  val title: String,
  val summary: String = "",
  val type: String = "edit", // edit | list | switch
  val defaultValue: String = "",
  val entries: List<String> = emptyList(),
  val entryValues: List<String> = emptyList(),
)

/**
 * 影视浏览列表模式
 */
enum class VideoFeedMode(val label: String) {
  POPULAR("热门"),
  LATEST("最新"),
}

/**
 * 播放器画面比例（对标热门现代移动端播放器：适应 / 铺满裁剪 / 16:9 / 4:3 / 拉伸）
 */
enum class VideoAspectMode(val label: String) {
  FIT("适应"),
  FILL("铺满"),
  ZOOM_16_9("16:9"),
  RATIO_4_3("4:3"),
  STRETCH("拉伸"),
}

/**
 * 导入仓库/扩展后的结果摘要
 */
data class VideoImportSummary(
  val label: String,
  val addedCount: Int,
  val updatedCount: Int,
  val unsupportedDartCount: Int = 0,
  val unsupportedJarCount: Int = 0,
  val nsfwCount: Int = 0,
)

/**
 * TVBox `Spider.action(...)` 交互弹窗表单字段（兼容 `input` / `edit` / `multiInput` / `multiInputX`）
 */
data class TvBoxActionInputField(
  val id: String,
  val name: String,
  val tip: String = "",
  val value: String = "",
  val selectData: String = "",
)

/**
 * TVBox `Spider.action(...)` 菜单选项（如「选择网盘」「切换线路」「清除 Cookie」）
 */
data class TvBoxActionOption(
  val name: String,
  val action: String,
)

/**
 * TVBox 交互式配置弹窗状态（覆盖饭太硬 / 欧歌 / 玩偶 / 夸克 / UC / 阿里等网盘配置与登录协议）
 */
data class TvBoxActionDialogState(
  val sourceId: String,
  val sourceName: String,
  val actionId: String = "",
  /** `input` | `edit` | `multiInput` | `multiInputX` | `menu` | `msg` | `webview` | `help` */
  val type: String = "msg",
  val title: String = "",
  val msg: String = "",
  val tip: String = "",
  val value: String = "",
  val imageUrl: String = "",
  val qrcodeText: String = "",
  val webUrl: String = "",
  val buttonMode: Int = 0,
  val inputs: List<TvBoxActionInputField> = emptyList(),
  val options: List<TvBoxActionOption> = emptyList(),
  val rawPayload: String = "",
)

/**
 * 执行一次 `Spider.action(...)` 后的结构化反馈
 */
data class TvBoxActionResult(
  val message: String? = null,
  val dialog: TvBoxActionDialogState? = null,
  val handledSilently: Boolean = false,
  val shouldRefresh: Boolean = false,
)
