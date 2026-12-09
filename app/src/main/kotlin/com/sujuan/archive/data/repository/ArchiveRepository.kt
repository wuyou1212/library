package com.sujuan.archive.data.repository

import android.content.Context
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.SourceImportSummary
import com.sujuan.archive.data.model.SourceSubscription
import com.sujuan.archive.data.model.VideoImportSummary
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoRepoRecord
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.seed.ShowcaseCatalog
import com.sujuan.archive.data.seed.VideoShowcaseCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * 轻量本地 JSON 持久化仓库，负责管理：
 * - 个人书架（shelf_books.json）
 * - 本地导入馆藏（local_books.json）
 * - 阅读历史（history_books.json）
 * - 已安装 Legado 书源（book_sources.json）
 * - 应用与阅读器偏好设置（settings.json）
 * - 主流精品书源在线订阅列表（来自 assets/source_subscriptions.json）
 */
class ArchiveRepository(private val context: Context) {

  private val json = BookSourceEngine.lenientJson
  private val dataDir = File(context.filesDir, "archive_store").apply { mkdirs() }

  private val shelfFile = File(dataDir, "shelf_books.json")
  private val localFile = File(dataDir, "local_books.json")
  private val historyFile = File(dataDir, "history_books.json")
  private val sourcesFile = File(dataDir, "book_sources.json")
  private val settingsFile = File(dataDir, "settings.json")

  // 影视放映室持久化文件
  private val videoSourcesFile = File(dataDir, "video_sources.json")
  private val videoReposFile = File(dataDir, "video_repos.json")
  private val videoWatchlistFile = File(dataDir, "video_watchlist.json")
  private val videoHistoryFile = File(dataDir, "video_history.json")
  private val videoLocalFile = File(dataDir, "video_local.json")

  suspend fun loadShelfBooks(): List<BookItem> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(shelfFile, BookItem.serializer()).orEmpty()
    val cleaned = raw.filterNot { it.sourceId == "builtin:showcase" || it.sourceId == "local:demo" }
    if (cleaned.size != raw.size) saveShelfBooks(cleaned)
    cleaned
  }

  suspend fun saveShelfBooks(books: List<BookItem>) = withContext(Dispatchers.IO) {
    writeList(shelfFile, books, BookItem.serializer())
  }

  suspend fun loadLocalBooks(): List<BookItem> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(localFile, BookItem.serializer()).orEmpty()
    val cleaned = raw.filterNot { it.sourceId == "local:demo" || it.sourceId == "builtin:showcase" }
    if (cleaned.size != raw.size) saveLocalBooks(cleaned)
    cleaned
  }

  suspend fun saveLocalBooks(books: List<BookItem>) = withContext(Dispatchers.IO) {
    writeList(localFile, books, BookItem.serializer())
  }

  suspend fun loadHistoryBooks(): List<BookItem> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(historyFile, BookItem.serializer()).orEmpty()
    val cleaned = raw.filterNot { it.sourceId == "builtin:showcase" || it.sourceId == "local:demo" }
    if (cleaned.size != raw.size) saveHistoryBooks(cleaned)
    cleaned
  }

  suspend fun saveHistoryBooks(books: List<BookItem>) = withContext(Dispatchers.IO) {
    writeList(historyFile, books.take(50), BookItem.serializer())
  }

  suspend fun loadSettings(): ArchiveSettings = withContext(Dispatchers.IO) {
    if (!settingsFile.exists()) return@withContext ArchiveSettings()
    runCatching { json.decodeFromString(ArchiveSettings.serializer(), settingsFile.readText()) }
      .getOrDefault(ArchiveSettings())
  }

  suspend fun saveSettings(settings: ArchiveSettings) = withContext(Dispatchers.IO) {
    settingsFile.writeText(json.encodeToString(ArchiveSettings.serializer(), settings))
  }

  suspend fun loadBookSources(): List<LegadoBookSource> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(sourcesFile, LegadoBookSource.serializer()).orEmpty()
    val cleaned = raw.filterNot { src ->
      src.isBuiltinApi || src.bookSourceUrl.trim() in LEGACY_DEMO_BOOK_SOURCE_URLS
    }
    if (cleaned.size != raw.size) saveBookSources(cleaned)
    cleaned
  }

  suspend fun saveBookSources(sources: List<LegadoBookSource>) = withContext(Dispatchers.IO) {
    writeList(sourcesFile, sources, LegadoBookSource.serializer())
  }

  suspend fun loadBundledCuratedSources(): List<LegadoBookSource> = withContext(Dispatchers.IO) {
    runCatching {
      val raw = context.assets.open("curated_sources.json").bufferedReader().use { it.readText() }
      BookSourceEngine.parseLegadoSourcesJson(raw)
    }.getOrDefault(emptyList())
  }

  suspend fun loadSourceSubscriptions(): List<SourceSubscription> = withContext(Dispatchers.IO) {
    runCatching {
      val raw = context.assets.open("source_subscriptions.json").bufferedReader().use { it.readText() }
      json.decodeFromString(ListSerializer(SourceSubscription.serializer()), raw)
    }.getOrDefault(emptyList())
  }

  /**
   * 按 bookSourceUrl 去重合并书源，返回合并后的完整列表与统计结果。
   */
  fun mergeSources(
    existing: List<LegadoBookSource>,
    incoming: List<LegadoBookSource>,
    originLabel: String,
  ): Pair<List<LegadoBookSource>, SourceImportSummary> {
    val map = LinkedHashMap<String, LegadoBookSource>()
    existing.forEach { map[it.bookSourceUrl.trim()] = it }
    var added = 0
    var updated = 0
    var skipped = 0
    val now = System.currentTimeMillis()
    incoming.forEach { src ->
      val key = src.bookSourceUrl.trim()
      if (key.isEmpty() || src.bookSourceName.isBlank()) {
        skipped++
        return@forEach
      }
      val prev = map[key]
      if (prev == null) {
        map[key] = src.copy(
          bookSourceUrl = key,
          lastUpdateTime = if (src.lastUpdateTime > 0L) src.lastUpdateTime else now,
        )
        added++
      } else {
        // 保留内置适配器标记与用户排序
        map[key] = src.copy(
          bookSourceUrl = key,
          builtinAdapter = prev.builtinAdapter ?: src.builtinAdapter,
          lastUpdateTime = now,
        )
        updated++
      }
    }
    val summary = SourceImportSummary(
      totalParsed = incoming.size,
      addedCount = added,
      updatedCount = updated,
      skippedCount = skipped,
      originLabel = originLabel,
    )
    return map.values.toList() to summary
  }

  fun exportSourcesJson(sources: List<LegadoBookSource>): String {
    return json.encodeToString(ListSerializer(LegadoBookSource.serializer()), sources)
  }

  // region 影视放映室本地持久化

  suspend fun loadVideoSources(): List<VideoSource> = withContext(Dispatchers.IO) {
    val loaded = readListOrNull(videoSourcesFile, VideoSource.serializer()).orEmpty()
    val cleaned = loaded.filterNot {
      it.kind == VideoSourceKind.BUILTIN_OPEN ||
        it.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID ||
        it.id == VideoShowcaseCatalog.SOURCE_ARCHIVE_ORG_ID
    }
    if (cleaned.size != loaded.size) saveVideoSources(cleaned)
    cleaned
  }

  suspend fun saveVideoSources(sources: List<VideoSource>) = withContext(Dispatchers.IO) {
    writeList(videoSourcesFile, sources, VideoSource.serializer())
  }

  suspend fun loadVideoRepos(): List<VideoRepoRecord> = withContext(Dispatchers.IO) {
    readListOrNull(videoReposFile, VideoRepoRecord.serializer()).orEmpty()
  }

  suspend fun saveVideoRepos(repos: List<VideoRepoRecord>) = withContext(Dispatchers.IO) {
    writeList(videoReposFile, repos, VideoRepoRecord.serializer())
  }

  suspend fun loadVideoWatchlist(): List<VideoItem> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(videoWatchlistFile, VideoItem.serializer()).orEmpty()
    val cleaned = raw.filterNot {
      it.sourceId == VideoShowcaseCatalog.SOURCE_BLENDER_ID ||
        it.sourceId == VideoShowcaseCatalog.SOURCE_ARCHIVE_ORG_ID
    }
    if (cleaned.size != raw.size) saveVideoWatchlist(cleaned)
    cleaned
  }

  suspend fun saveVideoWatchlist(items: List<VideoItem>) = withContext(Dispatchers.IO) {
    writeList(videoWatchlistFile, items, VideoItem.serializer())
  }

  suspend fun loadVideoHistory(): List<VideoItem> = withContext(Dispatchers.IO) {
    val raw = readListOrNull(videoHistoryFile, VideoItem.serializer()).orEmpty()
    val cleaned = raw.filterNot {
      it.sourceId == VideoShowcaseCatalog.SOURCE_BLENDER_ID ||
        it.sourceId == VideoShowcaseCatalog.SOURCE_ARCHIVE_ORG_ID
    }
    if (cleaned.size != raw.size) saveVideoHistory(cleaned)
    cleaned
  }

  suspend fun saveVideoHistory(items: List<VideoItem>) = withContext(Dispatchers.IO) {
    writeList(videoHistoryFile, items.take(60), VideoItem.serializer())
  }

  suspend fun loadLocalVideos(): List<VideoItem> = withContext(Dispatchers.IO) {
    readListOrNull(videoLocalFile, VideoItem.serializer()).orEmpty()
  }

  suspend fun saveLocalVideos(items: List<VideoItem>) = withContext(Dispatchers.IO) {
    writeList(videoLocalFile, items, VideoItem.serializer())
  }

  fun mergeVideoSources(
    existing: List<VideoSource>,
    incoming: List<VideoSource>,
    label: String,
  ): Pair<List<VideoSource>, VideoImportSummary> {
    val map = LinkedHashMap<String, VideoSource>()
    existing.forEach { map[it.id] = it }
    var added = 0
    var updated = 0
    var dartCount = 0
    var nsfwCount = 0
    val now = System.currentTimeMillis()

    incoming.forEach { src ->
      if (src.kind == VideoSourceKind.MANGAYOMI_JS && src.sourceCodeLanguage != 1) dartCount++
      if (src.isNsfw) nsfwCount++
      val prev = map[src.id]
      if (prev == null) {
        map[src.id] = src.copy(addedAt = if (src.addedAt > 0L) src.addedAt else now, lastUpdatedAt = now)
        added++
      } else {
        map[src.id] = src.copy(
          enabled = prev.enabled,
          preferences = prev.preferences,
          hasCachedCode = src.hasCachedCode || (prev.hasCachedCode && prev.version == src.version),
          addedAt = prev.addedAt,
          lastUpdatedAt = now,
        )
        updated++
      }
    }
    val summary = VideoImportSummary(
      label = label,
      addedCount = added,
      updatedCount = updated,
      unsupportedDartCount = dartCount,
      nsfwCount = nsfwCount,
    )
    return map.values.toList() to summary
  }

  // endregion

  private fun <T> readListOrNull(file: File, serializer: kotlinx.serialization.KSerializer<T>): List<T>? {
    if (!file.exists()) return null
    return runCatching {
      json.decodeFromString(ListSerializer(serializer), file.readText())
    }.getOrNull()
  }

  private fun <T> writeList(file: File, items: List<T>, serializer: kotlinx.serialization.KSerializer<T>) {
    file.writeText(json.encodeToString(ListSerializer(serializer), items))
  }

  companion object {
    /** 旧版本曾预装的演示/模板书源，覆盖升级时自动清除 */
    private val LEGACY_DEMO_BOOK_SOURCE_URLS = setOf(
      "https://api.mangadex.org",
      "https://zh.wikisource.org",
      "https://gutendex.com",
      "https://openlibrary.org",
      "https://standardebooks.org",
      "https://xkcd.com",
      "https://example.com/template-novel",
      "https://example.com/template-comic",
    )
  }
}
