package com.sujuan.archive.data.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.ChapterContent
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.ComicPage
import com.sujuan.archive.data.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.UUID
import java.util.zip.ZipFile

/**
 * 本地电子书与漫画导入器。
 * 支持：
 * - `.txt` 小说（自动检测 UTF-8 / GB18030 编码，智能正则分章）
 * - `.epub` 电子书（解析 container.xml -> OPF spine 章节与封面提取）
 * - `.cbz` / `.zip` 漫画归档（按自然数字顺序解压图片序列与封面）
 */
object LocalBookImporter {

  private val chapterRegex = Regex(
    pattern = "^\\s*(第[零一二三四五六七八九十百千万两0-9]{1,7}[章节回卷部篇集話话][^\\n]{0,36}|Chapter\\s+[0-9IVXLCDM]+[^\\n]{0,40}|序章[^\\n]{0,20}|楔子[^\\n]{0,20}|尾声[^\\n]{0,20}|番外[^\\n]{0,24})\\s*$",
    options = setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
  )

  private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

  suspend fun importFromUri(
    context: Context,
    uri: Uri,
    onProgress: (Float, String) -> Unit = { _, _ -> },
  ): BookItem = withContext(Dispatchers.IO) {
    val displayName = resolveDisplayName(context, uri)
    val ext = displayName.substringAfterLast('.', "").lowercase()
    val baseTitle = displayName.substringBeforeLast('.').ifBlank { "未命名档案" }

    val id = "local:${UUID.randomUUID().toString().take(8)}"
    val storageDir = File(context.filesDir, "local_books/${id.removePrefix("local:")}").apply { mkdirs() }
    val targetFile = File(storageDir, "source.${ext.ifBlank { "txt" }}")

    onProgress(0.2f, "正在复制文件：$displayName")
    context.contentResolver.openInputStream(uri)?.use { input ->
      targetFile.outputStream().use { output -> input.copyTo(output) }
    } ?: throw IllegalStateException("无法读取所选文件")

    when (ext) {
      "cbz", "zip" -> importComicArchive(id, baseTitle, targetFile, storageDir, onProgress)
      "epub" -> importEpub(id, baseTitle, targetFile, storageDir, onProgress)
      else -> importTxt(id, baseTitle, targetFile, onProgress)
    }
  }

  private fun importTxt(
    id: String,
    title: String,
    file: File,
    onProgress: (Float, String) -> Unit,
  ): BookItem {
    onProgress(0.55f, "正在识别编码与切分章节")
    val bytes = file.readBytes()
    val text = decodeSmartText(bytes)
    val chapters = splitTextIntoChapters(text)
    onProgress(1f, "导入完成")
    val wordsWan = if (text.length >= 10000) String.format("%.1f 万字", text.length / 10000f) else "${text.length} 字"
    return BookItem(
      id = id,
      title = title,
      author = "本地导入",
      mediaType = MediaType.NOVEL,
      status = "已完结",
      catalogCode = BookSourceEngine.generateCatalogCode(MediaType.NOVEL, id),
      category = "全部书籍",
      description = "本地 TXT 文档，共 ${chapters.size} 章，约 $wordsWan。",
      sourceId = "local:file",
      sourceName = "本地 TXT",
      isLocal = true,
      localFilePath = file.absolutePath,
      localFormat = "TXT",
      wordCount = wordsWan,
      totalChapters = chapters.size,
      addedAt = System.currentTimeMillis(),
      latestChapter = chapters.lastOrNull()?.first.orEmpty(),
    )
  }

  private fun importEpub(
    id: String,
    fallbackTitle: String,
    file: File,
    storageDir: File,
    onProgress: (Float, String) -> Unit,
  ): BookItem {
    onProgress(0.5f, "正在解析 EPUB 目录与封面")
    var title = fallbackTitle
    var author = "本地导入"
    var desc = ""
    var coverPath: String? = null
    var chapterCount = 0

    ZipFile(file).use { zip ->
      val opfPath = findOpfPath(zip)
      if (opfPath != null) {
        val opfEntry = zip.getEntry(opfPath)
        val opfDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val opfDoc = Jsoup.parse(zip.getInputStream(opfEntry).readBytes().toString(Charsets.UTF_8), "", Parser.xmlParser())
        opfDoc.selectFirst("dc|title, title")?.text()?.takeIf { it.isNotBlank() }?.let { title = it }
        opfDoc.selectFirst("dc|creator, creator")?.text()?.takeIf { it.isNotBlank() }?.let { author = it }
        opfDoc.selectFirst("dc|description, description")?.text()?.let { desc = Jsoup.parse(it).text() }

        val manifest = opfDoc.select("manifest > item").associateBy { it.attr("id") }
        chapterCount = opfDoc.select("spine > itemref").count()

        val coverId = opfDoc.selectFirst("meta[name=cover]")?.attr("content")
        val coverItem = coverId?.let { manifest[it] }
          ?: opfDoc.selectFirst("manifest > item[properties*=cover-image]")
          ?: opfDoc.select("manifest > item").firstOrNull {
            it.attr("media-type").startsWith("image/") && it.attr("href").contains("cover", true)
          }
        val coverHref = coverItem?.attr("href")
        if (!coverHref.isNullOrBlank()) {
          val entry = zip.getEntry("$opfDir$coverHref") ?: zip.getEntry(coverHref)
          if (entry != null) {
            val out = File(storageDir, "cover.${coverHref.substringAfterLast('.', "jpg")}")
            zip.getInputStream(entry).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            coverPath = out.absolutePath
          }
        }
      }
    }

    onProgress(1f, "导入完成")
    return BookItem(
      id = id,
      title = title,
      author = author,
      mediaType = MediaType.NOVEL,
      status = "EPUB",
      catalogCode = BookSourceEngine.generateCatalogCode(MediaType.NOVEL, id),
      category = "全部书籍",
      description = desc.ifBlank { "本地 EPUB 电子书，共 $chapterCount 节。" },
      coverFilePath = coverPath,
      sourceId = "local:file",
      sourceName = "本地 EPUB",
      isLocal = true,
      localFilePath = file.absolutePath,
      localFormat = "EPUB",
      totalChapters = chapterCount.coerceAtLeast(1),
      addedAt = System.currentTimeMillis(),
    )
  }

  private fun importComicArchive(
    id: String,
    title: String,
    file: File,
    storageDir: File,
    onProgress: (Float, String) -> Unit,
  ): BookItem {
    val pagesDir = File(storageDir, "pages").apply { mkdirs() }
    val extracted = mutableListOf<File>()
    ZipFile(file).use { zip ->
      val imgEntries = zip.entries().toList()
        .filter { !it.isDirectory }
        .filter { entry ->
          val name = entry.name.substringAfterLast('/')
          !name.startsWith(".") && name.substringAfterLast('.', "").lowercase() in imageExtensions
        }
        .sortedWith(compareBy { naturalSortKey(it.name) })

      val total = imgEntries.size.coerceAtLeast(1)
      imgEntries.forEachIndexed { idx, entry ->
        val ext = entry.name.substringAfterLast('.', "jpg").lowercase()
        val out = File(pagesDir, String.format("%04d.%s", idx, ext))
        zip.getInputStream(entry).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        extracted += out
        if (idx % 5 == 0 || idx == imgEntries.lastIndex) {
          onProgress(0.25f + 0.7f * (idx + 1f) / total, "正在解压漫画页 ${idx + 1}/$total")
        }
      }
    }
    onProgress(1f, "导入完成")
    return BookItem(
      id = id,
      title = title,
      author = "本地漫画",
      mediaType = MediaType.COMIC,
      status = "${extracted.size} 页",
      catalogCode = BookSourceEngine.generateCatalogCode(MediaType.COMIC, id),
      category = "全部书籍",
      description = "本地漫画归档（CBZ/ZIP），已解压 ${extracted.size} 张高清图页。",
      coverFilePath = extracted.firstOrNull()?.absolutePath,
      sourceId = "local:file",
      sourceName = "本地漫画",
      isLocal = true,
      localFilePath = pagesDir.absolutePath,
      localFormat = "CBZ",
      totalChapters = 1,
      addedAt = System.currentTimeMillis(),
      latestChapter = "全一卷 · ${extracted.size} 页",
    )
  }

  suspend fun loadLocalToc(book: BookItem): List<ChapterItem> = withContext(Dispatchers.IO) {
    val path = book.localFilePath ?: return@withContext emptyList()
    when (book.localFormat?.uppercase()) {
      "CBZ" -> {
        val dir = File(path)
        val count = dir.listFiles()?.count { it.isFile } ?: 0
        listOf(ChapterItem(index = 0, title = "全卷浏览", url = path, wordHint = "$count 页", isComic = true))
      }
      "EPUB" -> {
        val file = File(path)
        if (!file.exists()) return@withContext emptyList()
        ZipFile(file).use { zip ->
          val opfPath = findOpfPath(zip) ?: return@withContext emptyList()
          val opfDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
          val opfDoc = Jsoup.parse(zip.getInputStream(zip.getEntry(opfPath)).readBytes().toString(Charsets.UTF_8), "", Parser.xmlParser())
          val manifest = opfDoc.select("manifest > item").associate { it.attr("id") to it.attr("href") }
          opfDoc.select("spine > itemref").mapIndexedNotNull { idx, ref ->
            val href = manifest[ref.attr("idref")] ?: return@mapIndexedNotNull null
            val entryPath = "$opfDir$href"
            val entry = zip.getEntry(entryPath) ?: zip.getEntry(href) ?: return@mapIndexedNotNull null
            val html = zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
            val heading = Jsoup.parse(html).selectFirst("h1, h2, h3, title")?.text()?.trim()
              ?.takeIf { it.isNotBlank() } ?: "第 ${idx + 1} 节"
            ChapterItem(index = idx, title = heading, url = entry.name)
          }
        }
      }
      else -> {
        val file = File(path)
        if (!file.exists()) return@withContext emptyList()
        val text = decodeSmartText(file.readBytes())
        splitTextIntoChapters(text).mapIndexed { idx, (title, body) ->
          ChapterItem(index = idx, title = title, url = idx.toString(), wordHint = "${body.length} 字")
        }
      }
    }
  }

  suspend fun loadLocalChapter(book: BookItem, chapter: ChapterItem): ChapterContent = withContext(Dispatchers.IO) {
    val path = book.localFilePath ?: return@withContext ChapterContent(chapterTitle = chapter.title)
    when (book.localFormat?.uppercase()) {
      "CBZ" -> {
        val files = File(path).listFiles().orEmpty()
          .filter { it.isFile }
          .sortedBy { it.name }
        val pages = files.mapIndexed { idx, f -> ComicPage(index = idx, localPath = f.absolutePath) }
        ChapterContent(chapterTitle = chapter.title, comicPages = pages)
      }
      "EPUB" -> {
        val file = File(path)
        ZipFile(file).use { zip ->
          val entry = zip.getEntry(chapter.url) ?: return@withContext ChapterContent(chapterTitle = chapter.title)
          val doc = Jsoup.parse(zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8))
          doc.select("script, style").remove()
          val paras = doc.select("p, h1, h2, h3, blockquote")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { doc.text().split("\n").map { it.trim() }.filter { it.isNotEmpty() } }
          ChapterContent(chapterTitle = chapter.title, paragraphs = paras)
        }
      }
      else -> {
        val text = decodeSmartText(File(path).readBytes())
        val chapters = splitTextIntoChapters(text)
        val body = chapters.getOrNull(chapter.index)?.second.orEmpty()
        val paras = body.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        ChapterContent(chapterTitle = chapter.title, paragraphs = paras)
      }
    }
  }

  /**
   * 智能切分纯文本为章节列表（兼容中文章回体、英文章节体与无目录长文按 6000 字分段）
   */
  fun splitTextIntoChapters(raw: String): List<Pair<String, String>> {
    val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
    if (normalized.isEmpty()) return listOf("正文" to "")
    val matches = chapterRegex.findAll(normalized).toList()
    if (matches.size >= 2) {
      val result = mutableListOf<Pair<String, String>>()
      val preface = normalized.substring(0, matches.first().range.first).trim()
      if (preface.length > 80) {
        result += "前言" to preface
      }
      matches.forEachIndexed { idx, match ->
        val title = match.groupValues[1].trim()
        val start = match.range.last + 1
        val end = matches.getOrNull(idx + 1)?.range?.first ?: normalized.length
        val content = normalized.substring(start, end).trim()
        if (content.isNotEmpty()) {
          result += title to content
        }
      }
      if (result.isNotEmpty()) return result
    }

    // 无明显章回标题时按段落均匀切分（每章约 5500 字）
    val chunks = mutableListOf<Pair<String, String>>()
    val sb = StringBuilder()
    var chapterNo = 1
    for (line in normalized.split("\n")) {
      if (sb.length + line.length > 5500 && sb.isNotEmpty()) {
        chunks += "第 $chapterNo 节" to sb.toString().trim()
        sb.clear()
        chapterNo++
      }
      sb.append(line).append('\n')
    }
    if (sb.isNotEmpty()) {
      chunks += (if (chunks.isEmpty()) "全文" else "第 $chapterNo 节") to sb.toString().trim()
    }
    return chunks
  }

  fun decodeSmartText(bytes: ByteArray): String {
    // 尝试严格 UTF-8 解码，失败则回退 GB18030（覆盖绝大多数中文老 TXT）
    val utf8 = runCatching {
      Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
        .removePrefix("\uFEFF")
    }.getOrNull()
    if (utf8 != null) return utf8
    val gb = runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
    return String(bytes, gb)
  }

  private fun findOpfPath(zip: ZipFile): String? {
    val container = zip.getEntry("META-INF/container.xml")
    if (container != null) {
      val doc = Jsoup.parse(zip.getInputStream(container).readBytes().toString(Charsets.UTF_8), "", Parser.xmlParser())
      doc.selectFirst("rootfile")?.attr("full-path")?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return zip.entries().toList().firstOrNull { it.name.endsWith(".opf", true) }?.name
  }

  private fun resolveDisplayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
      }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "未命名书籍.txt"
  }

  private fun naturalSortKey(name: String): String {
    return Regex("\\d+").replace(name.lowercase()) { m -> m.value.padStart(8, '0') }
  }
}
