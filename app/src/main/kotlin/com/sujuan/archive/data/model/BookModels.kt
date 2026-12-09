package com.sujuan.archive.data.model

import kotlinx.serialization.Serializable

/**
 * 作品媒介类型：小说或漫画
 */
@Serializable
enum class MediaType(val label: String, val codePrefix: String) {
  NOVEL("小说", "NV"),
  COMIC("漫画", "CM"),
}

/**
 * 发现/书架/搜索的媒介筛选
 */
enum class MediaFilter(val label: String) {
  ALL("全部"),
  NOVEL("小说"),
  COMIC("漫画"),
}

/**
 * 统一作品模型（涵盖发现展示、全网书源搜索结果、个人书架与本地导入文件）
 */
@Serializable
data class BookItem(
  val id: String,
  val title: String,
  val author: String,
  val mediaType: MediaType = MediaType.NOVEL,
  val status: String = "连载中",
  val catalogCode: String = "NV-00001",
  val category: String = "总人气",
  val tags: List<String> = emptyList(),
  val description: String = "",
  val coverUrl: String? = null,
  /** 本地预装 drawable 资源名，例如 cover_nv_01 */
  val coverDrawableName: String? = null,
  /** 本地文件绝对路径（如从 EPUB/CBZ 解压出的封面） */
  val coverFilePath: String? = null,
  val coverReferer: String? = null,
  val sourceId: String = "builtin:showcase",
  val sourceName: String = "图书馆馆藏",
  val bookUrl: String = "",
  val tocUrl: String = "",
  val latestChapter: String = "",
  val wordCount: String = "",
  val isLocal: Boolean = false,
  val localFilePath: String? = null,
  val localFormat: String? = null,
  val shelfGroup: String = "未分类",
  val inShelf: Boolean = false,
  val addedAt: Long = 0L,
  val lastReadAt: Long = 0L,
  val lastReadChapterIndex: Int = 0,
  val lastReadChapterTitle: String = "",
  val totalChapters: Int = 0,
) {
  /** 副标题摘要：作者 · 状态 */
  fun metaLine(): String {
    val cleanAuthor = author.ifBlank { "佚名" }
    val cleanStatus = status.ifBlank { if (isLocal) "本地档案" else "连载中" }
    return "$cleanAuthor · $cleanStatus"
  }
}

/**
 * 章节条目
 */
@Serializable
data class ChapterItem(
  val index: Int,
  val title: String,
  val url: String = "",
  val volume: String = "",
  val wordHint: String = "",
  val isComic: Boolean = false,
)

/**
 * 漫画单页模型（支持网络图、本地解压图与离线矢量分镜示例页）
 */
@Serializable
data class ComicPage(
  val index: Int,
  val imageUrl: String? = null,
  val localPath: String? = null,
  val drawableName: String? = null,
  val referer: String? = null,
  /** 当为离线示例分镜页时携带场景标题与分格台词 */
  val demoCaption: String? = null,
  val demoPanels: List<String> = emptyList(),
)

/**
 * 章节正文结果（小说纯文本段落 或 漫画图片页序列）
 */
@Serializable
data class ChapterContent(
  val chapterTitle: String,
  val paragraphs: List<String> = emptyList(),
  val comicPages: List<ComicPage> = emptyList(),
  val nextChapterHint: String? = null,
  val isDemoContent: Boolean = false,
)

/**
 * 全局应用外观主题预设（4 套浅色 + 4 套深色，均为低饱和 /unslop 档案色阶）
 */
@Serializable
enum class ArchiveThemePreset(
  val label: String,
  val subtitle: String,
  val isDark: Boolean,
) {
  PAPER_MONO("素纸炭墨", "经典暖白 · 单色", false),
  WARM_LINEN("旧书宣纸", "温润古籍 · 胡桃墨", false),
  SAGE_STUDIO("青瓷松烟", "清雅青灰 · 松烟墨", false),
  MIST_SLATE("雾蓝晒图", "建筑冷纸 · 靛炭墨", false),
  CHARCOAL_INK("夜墨石墨", "经典深炭 · 单色", true),
  MIDNIGHT_PRUSSIAN("子夜靛蓝", "深夜书房 · 月白字", true),
  FOREST_NIGHT("墨松护眼", "低对比深绿 · 柔白", true),
  ESPRESSO_AMBER("胡桃暖夜", "深焙木质 · 羊皮白", true),
}

/**
 * 小说阅读纸色方案
 */
@Serializable
enum class ReaderPaperTheme(
  val label: String,
  val bgHex: Long,
  val textHex: Long,
  val secondaryHex: Long,
  val isDark: Boolean,
) {
  ARCHIVAL("素纸", 0xFFF6F5F0, 0xFF1A1A18, 0xFF6B6961, false),
  WARM("宣纸", 0xFFF2ECE0, 0xFF231F1A, 0xFF71695D, false),
  SAGE("青纸", 0xFFE8EEE7, 0xFF1B241E, 0xFF5A685E, false),
  MIST("冷灰", 0xFFECEEEB, 0xFF1B1D1B, 0xFF5D625E, false),
  INK("夜墨", 0xFF151514, 0xFFE6E4DC, 0xFF939086, true),
  NIGHT_BLUE("子夜", 0xFF0F141C, 0xFFDCE3EE, 0xFF7D8A9C, true),
}

/**
 * 漫画阅读方向模式
 */
@Serializable
enum class ComicReadingMode(val label: String) {
  VERTICAL_STRIP("条漫连续"),
  HORIZONTAL_LTR("左右翻页"),
  HORIZONTAL_RTL("日漫右翻"),
}

/**
 * 阅读、TTS 与全局外观设置（新增字段均有默认值，确保老版本 settings.json 无损升级）
 */
@Serializable
data class ArchiveSettings(
  val darkTheme: Boolean = false,
  val themePreset: ArchiveThemePreset? = null,
  val novelFontSizeSp: Float = 17.5f,
  val novelLineHeightMultiplier: Float = 1.82f,
  val novelHorizontalPaddingDp: Int = 24,
  val novelParagraphSpacingDp: Int = 14,
  val readerPaperTheme: ReaderPaperTheme = ReaderPaperTheme.ARCHIVAL,
  val comicReadingMode: ComicReadingMode = ComicReadingMode.VERTICAL_STRIP,
  val comicShowPageNumber: Boolean = true,
  val maxConcurrentSearchSources: Int = 5,
  /** v1.3.0 起全网搜索与换源的独立并发线程数（默认 16，可选 8 / 16 / 24，覆盖升级自动提速） */
  val searchConcurrency: Int = 16,
  val showShelfGridLines: Boolean = true,
  val ttsSpeechRate: Float = 1.15f,
  val ttsPitch: Float = 1.0f,
  val ttsAutoNextChapter: Boolean = true,
  /** v2.0.0 影视放映室偏好（均有默认值，确保旧版 settings.json 无损升级） */
  val showNsfwVideoSources: Boolean = false,
  val videoDefaultSpeed: Float = 1.0f,
  val videoAutoPlayNext: Boolean = true,
  /** v2.1.0 发现页与放映室上次选择的源持久化（均有默认值，保障覆盖升级无损） */
  val lastDiscoverSourceId: String = "",
  val lastDiscoverCategory: String = "",
  val lastDiscoverViewTab: String = "SHELF_3D",
  val lastVideoSourceId: String = "",
  /** v2.1.0 播放器片头片尾自动跳过秒数（0 表示关闭） */
  val videoSkipIntroSec: Int = 0,
  val videoSkipOutroSec: Int = 0,
  /** v2.2.0 换源高级设置（对标 Legado：校验作者 / 加载字数 / 加载详情页 / 加载目录） */
  val altCheckAuthor: Boolean = false,
  val altLoadWordCount: Boolean = false,
  val altLoadInfo: Boolean = false,
  val altLoadToc: Boolean = false,
  /** v2.4.0 独立持久化搜索历史与自定义影视配置 UA（均有默认值，保障旧版无损升级） */
  val bookSearchHistory: List<String> = emptyList(),
  val videoSearchHistory: List<String> = emptyList(),
  val customVideoUserAgent: String = "",
  /** v2.5.0 文库小说与漫画双频道独立记忆（互不干涉、互不清空） */
  val lastDiscoverChannel: String = "NOVEL",
  val lastDiscoverNovelSourceId: String = "",
  val lastDiscoverNovelCategory: String = "",
  val lastDiscoverComicSourceId: String = "",
  val lastDiscoverComicCategory: String = "",
) {
  val effectiveThemePreset: ArchiveThemePreset
    get() = themePreset ?: if (darkTheme) ArchiveThemePreset.CHARCOAL_INK else ArchiveThemePreset.PAPER_MONO
}

/**
 * 本地文件导入任务状态（复刻视频中「正在导入书籍」细进度条）
 */
data class LocalImportProgress(
  val isImporting: Boolean = false,
  val fileName: String = "",
  val message: String = "正在导入书籍",
  val progress: Float = 0f,
)

/**
 * 书架/本地视图模式
 */
enum class CatalogViewMode {
  GRID,
  LIST,
}

/**
 * 书架排序方式
 */
enum class BookSortOption(val label: String) {
  RECENT_READ("最近阅读"),
  RECENT_ADDED("加入时间"),
  TITLE_ASC("书名排序"),
  CATALOG_CODE("馆藏编号"),
}
