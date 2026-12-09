package com.sujuan.archive.data.model

import kotlinx.serialization.Serializable

/**
 * 完整兼容 Legado（开源阅读 3.0）标准 JSON 格式的书源模型。
 * 保留全部常用扩展字段，避免可视化编辑保存或导出时丢失字段。
 *
 * bookSourceType 规范：
 * - 0: 文本小说源
 * - 1: 有声音频源
 * - 2: 图片漫画源
 * - 3: 文件资源源
 */
@Serializable
data class LegadoBookSource(
  val bookSourceUrl: String,
  val bookSourceName: String,
  val bookSourceGroup: String? = null,
  val bookSourceType: Int = 0,
  val bookSourceComment: String? = null,
  val customOrder: Int = 0,
  val enabled: Boolean = true,
  val enabledExplore: Boolean = true,
  val enabledCookieJar: Boolean? = true,
  val concurrentRate: String? = null,
  val header: String? = null,
  val loginUrl: String? = null,
  val loginUi: String? = null,
  val loginCheckJs: String? = null,
  val coverDecodeJs: String? = null,
  val bookUrlPattern: String? = null,
  val variableComment: String? = null,
  val jsLib: String? = null,
  val searchUrl: String? = null,
  val exploreUrl: String? = null,
  val exploreScreen: String? = null,
  val lastUpdateTime: Long = 0L,
  val respondTime: Long = 0L,
  val weight: Int = 0,
  /** 非空时使用内置公开 API 适配器（mangadex / wikisource / gutendex / openlibrary / xkcd） */
  val builtinAdapter: String? = null,
  val ruleSearch: SearchRule? = null,
  val ruleExplore: ExploreRule? = null,
  val ruleBookInfo: BookInfoRule? = null,
  val ruleToc: TocRule? = null,
  val ruleContent: ContentRule? = null,
) {
  val mediaType: MediaType
    get() = if (bookSourceType == 2) MediaType.COMIC else MediaType.NOVEL

  val typeLabel: String
    get() = when (bookSourceType) {
      0 -> "文本"
      1 -> "音频"
      2 -> "图片"
      3 -> "文件"
      else -> "文本"
    }

  val displayGroup: String
    get() = bookSourceGroup?.takeIf { it.isNotBlank() } ?: if (bookSourceType == 2) "漫画" else "小说"

  val groupsList: List<String>
    get() = bookSourceGroup
      ?.split(",", "，", ";", "；")
      ?.map { it.trim() }
      ?.filter { it.isNotEmpty() }
      .orEmpty()

  val isBuiltinApi: Boolean
    get() = !builtinAdapter.isNullOrBlank()

  val supportsExplore: Boolean
    get() = enabledExplore && (isBuiltinApi || !exploreUrl.isNullOrBlank())
}

@Serializable
data class SearchRule(
  val checkKeyWord: String? = null,
  val bookList: String? = null,
  val name: String? = null,
  val author: String? = null,
  val intro: String? = null,
  val kind: String? = null,
  val lastChapter: String? = null,
  val updateTime: String? = null,
  val bookUrl: String? = null,
  val coverUrl: String? = null,
  val wordCount: String? = null,
)

@Serializable
data class ExploreRule(
  val bookList: String? = null,
  val name: String? = null,
  val author: String? = null,
  val intro: String? = null,
  val kind: String? = null,
  val lastChapter: String? = null,
  val updateTime: String? = null,
  val bookUrl: String? = null,
  val coverUrl: String? = null,
  val wordCount: String? = null,
)

@Serializable
data class BookInfoRule(
  val init: String? = null,
  val name: String? = null,
  val author: String? = null,
  val intro: String? = null,
  val kind: String? = null,
  val lastChapter: String? = null,
  val coverUrl: String? = null,
  val tocUrl: String? = null,
  val wordCount: String? = null,
  val canReName: String? = null,
  val downloadUrls: String? = null,
)

@Serializable
data class TocRule(
  val preUpdateJs: String? = null,
  val chapterList: String? = null,
  val chapterName: String? = null,
  val chapterUrl: String? = null,
  val formatJs: String? = null,
  val isVolume: String? = null,
  val isVip: String? = null,
  val isPay: String? = null,
  val updateTime: String? = null,
  val nextTocUrl: String? = null,
)

@Serializable
data class ContentRule(
  val content: String? = null,
  val title: String? = null,
  val nextContentUrl: String? = null,
  val webJs: String? = null,
  val sourceRegex: String? = null,
  val replaceRegex: String? = null,
  val imageStyle: String? = null,
  val imageDecode: String? = null,
  val payAction: String? = null,
)

/**
 * 发现页单个分类入口（兼容 Legado `style.layout_flexBasisPercent` 宽比例与空 URL 分组标题行）
 */
data class ExploreCategory(
  val title: String,
  val url: String,
  /** 1f 表示整行（如分组标题或独占按钮），0.5f 为双列，0.33f 为三列 */
  val basisPercent: Float = 0f,
  val isHeader: Boolean = url.isBlank(),
)

/**
 * 当第三方书源返回 401/403/429/503 或登录/安全验证页面时抛出的结构化异常，
 * 供 UI 弹出可见 WebView 窗口由用户亲自完成登录或人机验证。
 */
class SourceVerificationRequiredException(
  val targetUrl: String,
  val sourceName: String,
  val statusCode: Int,
  override val message: String,
) : IllegalStateException(message)

/**
 * 社区主流整理的精品书源在线订阅仓库条目
 */
@Serializable
data class SourceSubscription(
  val id: String,
  val name: String,
  val maintainer: String,
  val category: String,
  val mediaScope: String,
  val description: String,
  val url: String,
  val mirrorUrl: String? = null,
  val homepageUrl: String? = null,
  /** true 表示可直接网络拉取 JSON 批量导入；false 表示发布页门户（支持复制或浏览器打开） */
  val directJson: Boolean = true,
  val estimatedCount: String = "",
)

/**
 * 单条书源连通性与可读性校验状态
 */
enum class SourceHealthState {
  UNKNOWN,
  CHECKING,
  /** 全链路可用：可搜索并解析出章节目录，或已实测可正常拉取发现/目录 */
  OK,
  /** 仅返回搜索结果、发现可用或延迟较高 */
  SLOW,
  /** 需要登录账号或打开内置网页写入 Cookie / 完成安全验证后使用（并非死源） */
  NEEDS_AUTH,
  /** 失效：超时、报错或无有效结果 */
  FAILED,
}

data class SourceCheckResult(
  val sourceUrl: String,
  val state: SourceHealthState,
  val latencyMs: Long = 0L,
  val message: String = "",
  val verifiedToc: Boolean = false,
  /** 当 [state] 为 [SourceHealthState.NEEDS_AUTH] 时给出可直接打开的登录/验证 URL */
  val authUrl: String? = null,
)

/**
 * 单源分步调试日志条目（供书源编辑器 Debug 弹窗展示）
 */
data class SourceDebugStep(
  val stage: String,
  val success: Boolean,
  val summary: String,
  val detail: String = "",
)

/**
 * 批量导入结果汇总
 */
data class SourceImportSummary(
  val totalParsed: Int,
  val addedCount: Int,
  val updatedCount: Int,
  val skippedCount: Int,
  val originLabel: String,
)

/**
 * 搜索匹配模式
 */
enum class SearchMatchMode(val label: String) {
  SMART("智能相关"),
  EXACT_TITLE("精确书名"),
  AUTHOR_ONLY("仅搜作者"),
  RAW_ALL("全部原始"),
}

/**
 * 搜索结果排序方式
 */
enum class SearchSortMode(val label: String) {
  RELEVANCE("相关度"),
  SOURCE_COUNT("多源优先"),
  SOURCE_WEIGHT("书源权重"),
}

/**
 * 聚合后的搜索结果卡片（合并同名作品的多个书源）
 */
data class AggregatedSearchBook(
  val groupKey: String,
  val primary: BookItem,
  val variants: List<BookItem>,
  val relevanceScore: Int,
) {
  val sourceCount: Int get() = variants.size
}
