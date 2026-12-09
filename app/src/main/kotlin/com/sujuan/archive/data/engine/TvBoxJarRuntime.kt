package com.sujuan.archive.data.engine

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.github.catvod.Proxy
import com.github.catvod.crawler.Spider
import com.sujuan.archive.MainActivity
import com.sujuan.archive.data.model.TvBoxActionDialogState
import com.sujuan.archive.data.model.TvBoxActionInputField
import com.sujuan.archive.data.model.TvBoxActionOption
import com.sujuan.archive.data.model.TvBoxActionResult
import com.sujuan.archive.data.model.VideoCategory
import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoStreamCandidate
import com.sujuan.archive.data.model.VideoSubtitleTrack
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * TVBox Spider 首页返回结果（真实分类列表 + 首页推荐视频墙 + 站点默认卡片样式）
 */
data class TvBoxHomeResult(
  val categories: List<VideoCategory>,
  val items: List<VideoItem>,
  val styleType: String = "",
  val styleRatio: Float = 0f,
)

/**
 * TVBox Spider 分类/文件夹分页结果
 */
data class TvBoxCategoryPageResult(
  val items: List<VideoItem>,
  val hasMore: Boolean,
  val styleType: String = "",
  val styleRatio: Float = 0f,
)

/**
 * TVBox / FongMi 兼容 Spider JAR 运行时 + 本地 HTTP 代理服务（`/proxy`）+ WebView 流嗅探器。
 *
 * 工作流完全对齐参考 APK（OK影视 / FongMi TVBox）：
 * 1. 下载并按 MD5 缓存配置中的 `spider` JAR（支持 `url;md5;xxxx` 与伪装图片前缀定位 `PK\x03\x04` 裁剪出纯 ZIP）；
 * 2. 在 `codeCacheDir/tvbox_jars/` 中以只读权限加载 `DexClassLoader`（严格适配 Android 14+ 只读 DEX 约束）；
 * 3. 调用 `com.github.catvod.spider.Init.init(appContext)` 并启动本地 `127.0.0.1` 代理服务供 Spider 代理封面/弹幕/流媒体；
 * 4. 实例化 `csp_*` Spider 子类，完整支持 `homeContent` / `categoryContent` / `detailContent` / `searchContent` / `playerContent`；
 * 5. 若 `playerContent` 返回 `parse=1` 或网页地址，自动通过隐藏 WebView 嗅探真实 `.m3u8` / `.mp4` / `.flv` / `.mpd` 视频流！
 */
class TvBoxJarRuntime(
  private val appContext: Context?,
  private val httpClient: OkHttpClient,
) {
  companion object {
    private val json = BookSourceEngine.lenientJson
    private const val TVBOX_UA = "okhttp/3.15"
    private const val GUARD_SCHEMA_VERSION = "v241_so_only"
    private val sniffMediaRegex = Regex(
      "\\.(m3u8|mp4|flv|mpd|mkv|ts|webm)(\\?|$)|/hls/|/m3u8|/playlist\\.m3u8|mime=video",
      RegexOption.IGNORE_CASE,
    )
    private val sniffIgnoreRegex = Regex(
      "\\.(png|jpg|jpeg|webp|gif|svg|css|js|woff2?|ttf|ico)(\\?|$)|doubleclick|googleads|analytics|beacon",
      RegexOption.IGNORE_CASE,
    )

    /** 检测 JAR 压缩包中是否真实包含原生 `.so` 动态库（纯 Java DEX 包永不触发原生闪退熔断） */
    fun hasNativeSharedLibs(jarFile: File): Boolean = runCatching {
      if (!jarFile.exists() || jarFile.length() < 64L) return false
      ZipFile(jarFile).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
          val name = entries.nextElement().name
          if (name.endsWith(".so", ignoreCase = true)) return true
        }
        false
      }
    }.getOrDefault(false)

    /** 将底层反射 / 类加载 / 网络异常转换为用户可读的中文诊断信息（不误拉黑同 JAR 其他站点） */
    fun friendlySpiderError(api: String, t: Throwable): String {
      val root = generateSequence(t) { it.cause }.lastOrNull() ?: t
      val clsName = root.javaClass.simpleName
      val msg = root.message.orEmpty()
      return when {
        root is NoClassDefFoundError || root is ClassNotFoundException -> when {
          msg.contains("quickjs", ignoreCase = true) ->
            "该站点（$api）依赖专用 JS 引擎（QuickJS），暂不支持，请切换其他站点"
          msg.contains("smbj", ignoreCase = true) || msg.contains("sardine", ignoreCase = true) ->
            "该站点（$api）需要局域网 SMB/WebDAV 扩展模块，请切换其他影视站点"
          else ->
            "该站点（$api）缺少可选依赖（${msg.substringAfterLast('/').substringAfterLast('.').take(40)}），请切换其他站点"
        }
        root is UnsatisfiedLinkError ->
          "该站点（$api）内置原生库不兼容当前设备架构，请切换其他站点"
        root is java.net.UnknownHostException ->
          "该站点域名无法解析（可能已失效或被网络拦截），请切换其他站点"
        root is java.net.SocketTimeoutException ->
          "该站点响应超时，请稍后重试或切换其他站点"
        msg.isNotBlank() ->
          "站点插件执行失败（$api）：${msg.take(120)}"
        else ->
          "站点插件执行失败（$api）：$clsName"
      }
    }

    /** 解析 TVBox `spider` 字段（支持 `url;md5;xxxx` 或纯 `url`） */
    fun parseSpiderSpec(spec: String): Pair<String, String?> {
      val trimmed = spec.trim()
      if (trimmed.isEmpty()) return "" to null
      val parts = trimmed.split(";")
      val url = parts.firstOrNull()?.trim().orEmpty()
      val md5Idx = parts.indexOfFirst { it.equals("md5", ignoreCase = true) }
      val md5 = if (md5Idx >= 0 && md5Idx + 1 < parts.size) parts[md5Idx + 1].trim().lowercase() else null
      return url to md5?.takeIf { it.length in 16..64 }
    }

    /** 从可能带 PNG/JPG 伪装头的二进制中查找 `PK\x03\x04` ZIP 魔数并提取纯 JAR 字节 */
    fun extractZipPayload(raw: ByteArray): ByteArray? {
      if (raw.size < 32) return null
      // 最多扫描前 512KB 查找 ZIP 魔数
      val limit = minOf(raw.size - 4, 512 * 1024)
      for (i in 0..limit) {
        if (raw[i] == 0x50.toByte() &&
          raw[i + 1] == 0x4B.toByte() &&
          raw[i + 2] == 0x03.toByte() &&
          raw[i + 3] == 0x04.toByte()
        ) {
          return if (i == 0) raw else raw.copyOfRange(i, raw.size)
        }
      }
      return null
    }

    fun md5Hex(bytes: ByteArray): String {
      val digest = MessageDigest.getInstance("MD5").digest(bytes)
      return digest.joinToString("") { "%02x".format(it) }
    }

    /** 将 TVBox `playerContent` 返回的 JSON 转换为 [VideoStreamCandidate] 列表 */
    fun parsePlayerResultJson(rawJson: String, fallbackQuality: String = "主线"): Pair<List<VideoStreamCandidate>, Boolean> {
      val trimmed = rawJson.trim()
      if (!trimmed.startsWith("{")) {
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
          listOf(VideoStreamCandidate(url = trimmed, originalUrl = trimmed, quality = fallbackQuality)) to false
        } else {
          emptyList<VideoStreamCandidate>() to false
        }
      }
      val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        ?: return emptyList<VideoStreamCandidate>() to false

      val parseFlag = root["parse"]?.jsonPrimitive?.intOrNull
        ?: root["parse"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        ?: 0
      val jxFlag = root["jx"]?.jsonPrimitive?.intOrNull ?: 0
      val headers = parseHeadersElement(root["header"] ?: root["headers"])
      val subs = parseSubtitlesElement(root["subs"] ?: root["subt"])

      val out = mutableListOf<VideoStreamCandidate>()
      when (val urlEl = root["url"]) {
        is JsonPrimitive -> {
          val u = urlEl.contentOrNull?.trim().orEmpty()
          if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("rtmp://")) {
            out += VideoStreamCandidate(url = u, originalUrl = u, quality = fallbackQuality, headers = headers, subtitles = subs)
          }
        }
        is JsonArray -> {
          // TVBox 标准多画质数组格式：["4K", "https://...", "1080P", "https://..."]
          val list = urlEl.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
          var i = 0
          while (i < list.size) {
            val a = list[i]
            val b = list.getOrNull(i + 1)
            if (b != null && (b.startsWith("http://") || b.startsWith("https://") || b.startsWith("rtmp://"))) {
              out += VideoStreamCandidate(
                url = b,
                originalUrl = b,
                quality = a.ifBlank { fallbackQuality },
                headers = headers,
                subtitles = subs,
              )
              i += 2
            } else if (a.startsWith("http://") || a.startsWith("https://") || a.startsWith("rtmp://")) {
              out += VideoStreamCandidate(
                url = a,
                originalUrl = a,
                quality = fallbackQuality,
                headers = headers,
                subtitles = subs,
              )
              i += 1
            } else {
              i += 1
            }
          }
        }
        else -> Unit
      }

      val needsSniff = parseFlag == 1 || jxFlag == 1
      return out to needsSniff
    }

    private fun parseHeadersElement(el: JsonElement?): Map<String, String> {
      if (el == null) return emptyMap()
      val obj = when (el) {
        is JsonObject -> el
        is JsonPrimitive -> {
          val s = el.contentOrNull?.trim().orEmpty()
          if (s.startsWith("{")) runCatching { json.parseToJsonElement(s).jsonObject }.getOrNull() else null
        }
        else -> null
      } ?: return emptyMap()
      val map = LinkedHashMap<String, String>()
      obj.forEach { (k, v) ->
        val rawVal = when (v) {
          is JsonPrimitive -> v.contentOrNull
          is JsonArray -> v.firstOrNull()?.jsonPrimitive?.contentOrNull
          else -> null
        }
        if (!rawVal.isNullOrBlank()) map[k] = rawVal
      }
      return map
    }

    private fun parseSubtitlesElement(el: JsonElement?): List<VideoSubtitleTrack> {
      if (el == null) return emptyList()
      return when (el) {
        is JsonPrimitive -> {
          val u = el.contentOrNull?.trim().orEmpty()
          if (u.startsWith("http")) listOf(VideoSubtitleTrack(file = u, label = "外挂字幕")) else emptyList()
        }
        is JsonArray -> el.mapNotNull { item ->
          val o = item as? JsonObject ?: return@mapNotNull null
          val u = o["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          if (!u.startsWith("http")) return@mapNotNull null
          val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "字幕" }
          VideoSubtitleTrack(file = u, label = name)
        }
        else -> emptyList()
      }
    }

    /** 将 TVBox `homeContent` / `categoryContent` / `searchContent` 的标准 JSON 转为分类、样式与影片/配置项列表 */
    fun parseVodListJson(rawJson: String, source: VideoSource): TvBoxHomeResult {
      val cleaned = VideoSourceEngine.sanitizeJsonControlCharsInStrings(rawJson)
      if (!cleaned.startsWith("{")) return TvBoxHomeResult(emptyList(), emptyList())
      val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
        ?: return TvBoxHomeResult(emptyList(), emptyList())

      val (rootStyleType, rootStyleRatio) = parseStyleElement(root["style"], root["circle"], root["land"], root["ratio"])

      val cats = (root["class"] as? JsonArray)?.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val tid = o["type_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val tname = SearchRelevance.sanitizeText(o["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (tid.isNotEmpty() && tname.isNotEmpty()) VideoCategory(tid, tname) else null
      }.orEmpty()

      val list = (root["list"] as? JsonArray)?.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        parseSingleVodObject(o, source, defaultStyleType = rootStyleType, defaultStyleRatio = rootStyleRatio)
      }.orEmpty()

      return TvBoxHomeResult(
        categories = cats,
        items = list,
        styleType = rootStyleType,
        styleRatio = rootStyleRatio,
      )
    }

    private fun parseStyleElement(
      styleEl: JsonElement?,
      circleEl: JsonElement? = null,
      landEl: JsonElement? = null,
      ratioEl: JsonElement? = null,
    ): Pair<String, Float> {
      val obj = styleEl as? JsonObject
      var type = obj?.get("type")?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
      var ratio = obj?.get("ratio")?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
        ?: ratioEl?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
        ?: 0f
      if (type.isEmpty()) {
        val circle = circleEl?.jsonPrimitive?.intOrNull ?: 0
        val land = landEl?.jsonPrimitive?.intOrNull ?: 0
        when {
          circle == 1 -> {
            type = "oval"
            if (ratio <= 0f) ratio = 1f
          }
          land == 1 -> {
            type = "rect"
            if (ratio <= 0f) ratio = 1.6f
          }
        }
      }
      return type to ratio
    }

    fun parseSingleVodObject(
      o: JsonObject,
      source: VideoSource,
      defaultStyleType: String = "",
      defaultStyleRatio: Float = 0f,
    ): VideoItem? {
      val vodId = o["vod_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val title = SearchRelevance.sanitizeText(o["vod_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val actionRaw = when (val aEl = o["action"]) {
        is JsonPrimitive -> aEl.contentOrNull?.trim().orEmpty()
        is JsonObject -> aEl.toString()
        else -> ""
      }
      val vodTag = o["vod_tag"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val resolvedAction = actionRaw.ifBlank { if (vodTag.equals("action", ignoreCase = true)) vodId else "" }
      val isActionItem = resolvedAction.isNotBlank() || vodTag.equals("action", ignoreCase = true)
      if (title.isEmpty() || (vodId.isEmpty() && !isActionItem)) return null

      val effectiveId = vodId.ifBlank { "act:${abs("$title|$resolvedAction".hashCode())}" }
      val picRaw = o["vod_pic"]?.jsonPrimitive?.contentOrNull?.trim()
      val pic = picRaw?.takeIf {
        it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("data:image/", true)
      }
      val remarks = SearchRelevance.sanitizeText(o["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val year = SearchRelevance.sanitizeText(o["vod_year"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val typeName = SearchRelevance.sanitizeText(o["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val director = SearchRelevance.sanitizeText(o["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val actor = SearchRelevance.sanitizeText(o["vod_actor"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val area = SearchRelevance.sanitizeText(o["vod_area"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val content = SearchRelevance.sanitizeText(o["vod_content"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val (itemStyleType, itemStyleRatio) = parseStyleElement(o["style"], o["circle"], o["land"], o["ratio"])
      val resolvedStyleType = itemStyleType.ifBlank { defaultStyleType }.ifBlank { source.styleType }
      val resolvedStyleRatio = when {
        itemStyleRatio > 0f -> itemStyleRatio
        defaultStyleRatio > 0f -> defaultStyleRatio
        else -> source.styleRatio
      }
      val desc = buildString {
        if (content.isNotBlank()) append(content)
        if (actor.isNotBlank()) {
          if (isNotEmpty()) append("\n")
          append("主演：$actor")
        }
      }
      return VideoItem(
        id = "${source.id}:$effectiveId",
        title = title,
        catalogCode = VideoSourceEngine.generateVideoCode("${source.id}|$effectiveId"),
        link = effectiveId,
        posterUrl = pic,
        posterReferer = source.baseUrl.takeIf { it.startsWith("http") },
        sourceId = source.id,
        sourceName = source.name,
        lang = source.displayLang,
        year = year.ifBlank { area },
        status = remarks.ifBlank { typeName.ifBlank { if (isActionItem) "配置" else "正片" } },
        qualityHint = remarks,
        director = director,
        genres = listOfNotNull(typeName.takeIf { it.isNotBlank() }, area.takeIf { it.isNotBlank() }),
        description = desc.ifBlank { "来自「${source.name}」" },
        action = resolvedAction,
        vodTag = vodTag,
        styleType = resolvedStyleType,
        styleRatio = resolvedStyleRatio,
      )
    }

    /**
     * 解析 TVBox `Spider.action(...)` 返回值或客户端声明式 Action JSON：
     * 兼容 OK影视 / 影视仓的 `msg`、`input`、`edit`、`multiInput`、`multiInputX`、`menu`、`webview`、`help` 与二维码提示。
     */
    fun parseActionResponse(raw: String?, source: VideoSource): TvBoxActionResult {
      val trimmed = raw?.trim().orEmpty()
      if (trimmed.isEmpty()) {
        return TvBoxActionResult(handledSilently = true, shouldRefresh = true)
      }
      if (!trimmed.startsWith("{")) {
        return if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
          TvBoxActionResult(
            dialog = TvBoxActionDialogState(
              sourceId = source.id,
              sourceName = source.name,
              type = "webview",
              title = source.name,
              webUrl = trimmed,
              rawPayload = trimmed,
            ),
          )
        } else {
          TvBoxActionResult(message = trimmed, shouldRefresh = true)
        }
      }

      val cleaned = VideoSourceEngine.sanitizeJsonControlCharsInStrings(trimmed)
      val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
        ?: return TvBoxActionResult(message = trimmed.take(180), shouldRefresh = true)

      val type = root["type"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val actionId = root["actionId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val title = root["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { source.name }
      val msg = root["msg"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val tip = root["tip"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val value = root["value"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val imageUrl = (root["imageUrl"] ?: root["img"] ?: root["pic"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val qrcodeText = root["qrcode"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val webUrl = root["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val buttonMode = root["button"]?.jsonPrimitive?.intOrNull ?: 0

      val inputs = (root["input"] as? JsonArray)?.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty() && name.isEmpty()) return@mapNotNull null
        TvBoxActionInputField(
          id = id.ifBlank { name },
          name = name.ifBlank { id },
          tip = obj["tip"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
          value = obj["value"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
          selectData = obj["selectData"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
        )
      }.orEmpty()

      val options = (root["option"] as? JsonArray)?.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val act = when (val aEl = obj["action"]) {
          is JsonPrimitive -> aEl.contentOrNull?.trim().orEmpty()
          is JsonObject -> aEl.toString()
          else -> ""
        }
        if (name.isEmpty() && act.isEmpty()) return@mapNotNull null
        TvBoxActionOption(name = name.ifBlank { act }, action = act.ifBlank { name })
      }.orEmpty()

      val lowerType = type.lowercase()
      val isInteractive = lowerType in setOf("input", "edit", "multiinput", "multiinputx", "menu", "webview", "help") ||
        inputs.isNotEmpty() ||
        options.isNotEmpty() ||
        imageUrl.isNotEmpty() ||
        qrcodeText.isNotEmpty() ||
        webUrl.startsWith("http", ignoreCase = true)

      if (isInteractive) {
        val resolvedType = when {
          lowerType.isNotEmpty() -> lowerType
          options.isNotEmpty() -> "menu"
          inputs.isNotEmpty() -> "multiinput"
          webUrl.startsWith("http", true) -> "webview"
          else -> "input"
        }
        return TvBoxActionResult(
          dialog = TvBoxActionDialogState(
            sourceId = source.id,
            sourceName = source.name,
            actionId = actionId,
            type = resolvedType,
            title = title,
            msg = msg,
            tip = tip,
            value = value,
            imageUrl = imageUrl,
            qrcodeText = qrcodeText,
            webUrl = webUrl,
            buttonMode = buttonMode,
            inputs = inputs,
            options = options,
            rawPayload = trimmed,
          ),
        )
      }

      if (msg.isNotEmpty()) {
        return TvBoxActionResult(message = msg, shouldRefresh = true)
      }
      return TvBoxActionResult(handledSilently = true, shouldRefresh = true)
    }

    /** 判断某条 `vod.action` 是否是直接需要在客户端弹表单/菜单的声明式 TVBox Action JSON */
    fun isDeclarativeClientAction(raw: String): Boolean {
      val trimmed = raw.trim()
      if (!trimmed.startsWith("{")) return false
      val cleaned = VideoSourceEngine.sanitizeJsonControlCharsInStrings(trimmed)
      val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull() ?: return false
      val type = root["type"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
      val hasActionId = !root["actionId"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
      return hasActionId && (
        type in setOf("input", "edit", "multiinput", "multiinputx", "menu", "webview", "help") ||
          root["option"] is JsonArray ||
          root["input"] is JsonArray
        )
    }
  }

  private val jarLoaders = ConcurrentHashMap<String, DexClassLoader>()
  private val spiders = ConcurrentHashMap<String, Spider>()
  private val spiderLock = Any()

  @Volatile
  private var recentJarKey: String? = null

  private val proxyServer = TvBoxLocalProxyServer { params -> invokeProxy(params) }

  private val crashGuardFile: File? = appContext?.let {
    File(File(it.filesDir, "archive_store").apply { mkdirs() }, "tvbox_crash_guard.flag")
  }
  private val badJarListFile: File? = appContext?.let {
    File(File(it.filesDir, "archive_store").apply { mkdirs() }, "tvbox_bad_jars.txt")
  }
  private val guardSchemaFile: File? = appContext?.let {
    File(File(it.filesDir, "archive_store").apply { mkdirs() }, "tvbox_guard_schema.txt")
  }
  private val blacklistedJarKeys = ConcurrentHashMap.newKeySet<String>()

  init {
    Spider.setSharedDns(VideoSourceEngine.resilientDns)
    Spider.setSharedClient(httpClient)
    // 升级迁移：清理旧版本因全局并发/切后台误拉黑纯 Java JAR 留下的历史黑名单，确保升级后全部站点立即恢复可用
    runCatching {
      val sf = guardSchemaFile
      val currentSchema = sf?.takeIf { it.exists() }?.readText()?.trim()
      if (sf != null && currentSchema != GUARD_SCHEMA_VERSION) {
        badJarListFile?.delete()
        crashGuardFile?.delete()
        sf.writeText(GUARD_SCHEMA_VERSION)
      } else {
        badJarListFile?.takeIf { it.exists() }?.readLines()
          ?.map { it.trim() }
          ?.filter { it.isNotEmpty() }
          ?.let { blacklistedJarKeys.addAll(it) }
      }
    }
  }

  /**
   * 启动自检：若上次加载某个 TVBox Spider JAR 时发生进程级原生闪退（如 C++ SIGABRT），
   * 则 `crashGuardFile` 不会来得及被删除；重启时立即熔断该问题插件包，彻底杜绝“启动即闪退死循环”！
   */
  fun consumePendingNativeCrashGuard(): String? {
    val f = crashGuardFile ?: return null
    if (!f.exists()) return null
    val crashedKey = runCatching { f.readText().trim() }.getOrNull().orEmpty()
    runCatching { f.delete() }
    if (crashedKey.isNotEmpty()) {
      blacklistedJarKeys.add(crashedKey)
      runCatching { badJarListFile?.writeText(blacklistedJarKeys.joinToString("\n")) }
      return crashedKey
    }
    return null
  }

  /** 用户主动重新导入或切换新配置时，可重置熔断记录重新尝试 */
  fun clearNativeCrashBlacklist() {
    blacklistedJarKeys.clear()
    runCatching { badJarListFile?.delete() }
    runCatching { crashGuardFile?.delete() }
  }

  private fun writeGuard(cacheKey: String) {
    runCatching { crashGuardFile?.writeText(cacheKey) }
  }

  private fun clearGuard() {
    runCatching { crashGuardFile?.delete() }
  }

  private fun ensureProxyStarted() {
    proxyServer.startIfNeeded()
  }

  /** 按 MD5 / URL 缓存并加载 TVBox Spider JAR 的 `DexClassLoader` */
  private fun loadClassLoader(jarSpec: String): DexClassLoader {
    val ctx = appContext ?: error("TVBox Spider 运行时需要在 Android 环境下运行")
    ensureProxyStarted()

    val (rawUrl, expectedMd5) = parseSpiderSpec(jarSpec)
    if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) {
      error("无效的 Spider JAR 地址")
    }
    val normUrl = VideoSourceEngine.normalizeNetworkUrl(rawUrl)
    val cacheKey = expectedMd5 ?: md5Hex(normUrl.toByteArray(Charsets.UTF_8))

    if (cacheKey in blacklistedJarKeys) {
      throw IllegalStateException("该接口的原生插件包此前在当前设备触发过系统级异常，已自动保护跳过；请切换其他接口或在源管理中重新导入")
    }

    jarLoaders[cacheKey]?.let {
      recentJarKey = cacheKey
      return it
    }

    synchronized(spiderLock) {
      jarLoaders[cacheKey]?.let {
        recentJarKey = cacheKey
        return it
      }

      val jarDir = File(ctx.codeCacheDir, "tvbox_jars").apply { mkdirs() }
      val dexOutDir = File(ctx.codeCacheDir, "tvbox_odex_$cacheKey").apply { mkdirs() }
      val jarFile = File(jarDir, "spider_$cacheKey.jar")

      val needDownload = !jarFile.exists() || jarFile.length() < 1024L ||
        (expectedMd5 != null && runCatching { md5Hex(jarFile.readBytes()) }.getOrNull() != expectedMd5 &&
          !File(jarDir, "spider_$cacheKey.ok").exists())

      if (needDownload) {
        val candidates = VideoSourceEngine.buildMirrorCandidates(normUrl)
        var downloaded: ByteArray? = null
        var lastErr: Throwable? = null
        for (u in candidates) {
          for (ua in listOf("okhttp/5.3.2", TVBOX_UA)) {
            try {
              val req = Request.Builder()
                .url(u)
                .header("User-Agent", ua)
                .build()
              httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                  val rawBytes = resp.body?.bytes()
                  if (rawBytes != null && rawBytes.size >= 512) {
                    val zipBytes = extractZipPayload(rawBytes)
                    if (zipBytes != null) {
                      downloaded = zipBytes
                    }
                  }
                }
              }
              if (downloaded != null) break
            } catch (t: Throwable) {
              lastErr = t
            }
          }
          if (downloaded != null) break
        }
        val finalBytes = downloaded ?: throw IllegalStateException("Spider JAR 下载失败：${lastErr?.message ?: "无有效 ZIP 数据"}")
        if (jarFile.exists()) {
          jarFile.setWritable(true)
          jarFile.delete()
        }
        jarFile.writeBytes(finalBytes)
        File(jarDir, "spider_$cacheKey.ok").writeText("1")
      }

      if (Build.VERSION.SDK_INT >= 34 || jarFile.canWrite()) {
        runCatching { jarFile.setReadOnly() }
      }

      // 仅对压缩包内真正包含 `.so` 原生库的 JAR 在 `Init.init` 阶段启用短暂原生崩溃保护；
      // 纯 Java DEX 包（如双龙主包/配置包）绝不触发原生闪退拉黑，彻底杜绝误杀 90+ 站点！
      val needsNativeGuard = hasNativeSharedLibs(jarFile)
      if (needsNativeGuard) {
        writeGuard(cacheKey)
      }
      try {
        val loader = DexClassLoader(
          jarFile.absolutePath,
          dexOutDir.absolutePath,
          ctx.applicationInfo.nativeLibraryDir,
          ctx.classLoader,
        )

        // 严格传入 Application 实例给 com.github.catvod.spider.Init.init(Context)（反汇编确认内部会强转 Application）
        val appObj: Context = (ctx.applicationContext as? Application) ?: ctx.applicationContext
        try {
          val initCls = loader.loadClass("com.github.catvod.spider.Init")
          val initMethod = initCls.getMethod("init", Context::class.java)
          initMethod.invoke(null, appObj)
        } catch (t: Throwable) {
          val rootMsg = (t.cause ?: t).message ?: (t.cause ?: t).javaClass.simpleName
          // 仅记录不直接中断无 Init 或初始化温和失败的普通 JAR；若后续实例化失败将抛出明确错误
          com.github.catvod.crawler.SpiderDebug.log("Init.init warning: $rootMsg")
        }

        jarLoaders[cacheKey] = loader
        recentJarKey = cacheKey
        syncForegroundActivityToLoader(jarSpec)
        return loader
      } finally {
        if (needsNativeGuard) {
          clearGuard()
        }
      }
    }
  }

  /** 获取并初始化指定站点的 [Spider] 实例 */
  private fun getOrCreateSpider(source: VideoSource): Spider {
    val ctx = appContext ?: error("缺少 Android Context")
    spiders[source.id]?.let { return it }

    val loader = loadClassLoader(source.spiderJarUrl)
    val api = source.apiUrl.trim()
    val className = when {
      api.startsWith("csp_") -> "com.github.catvod.spider.${api.removePrefix("csp_")}"
      api.contains('.') -> api
      else -> "com.github.catvod.spider.$api"
    }

    synchronized(spiderLock) {
      spiders[source.id]?.let { return it }

      var instance: Spider? = null
      var firstErr: Throwable? = null
      // 策略 1：优先尝试直接加载并实例化指定 Spider 类
      try {
        val cls = loader.loadClass(className)
        instance = cls.getDeclaredConstructor().newInstance() as? Spider
      } catch (t: Throwable) {
        firstErr = t.cause ?: t
      }

      // 策略 2：若直接加载失败，回退尝试调用 Init.getSpider(key)
      if (instance == null) {
        try {
          val initCls = loader.loadClass("com.github.catvod.spider.Init")
          val m = initCls.getMethod("getSpider", String::class.java)
          instance = (m.invoke(null, api.removePrefix("csp_")) as? Spider)
            ?: (m.invoke(null, source.siteKey) as? Spider)
        } catch (t: Throwable) {
          if (firstErr == null) firstErr = t.cause ?: t
        }
      }

      val spider = instance ?: throw IllegalStateException(
        firstErr?.let { friendlySpiderError(api, it) } ?: "站点插件初始化失败 ($api)：未找到实现",
      )
      spider.siteKey = source.siteKey.ifBlank { source.id }
      val appObj: Context = (ctx.applicationContext as? Application) ?: ctx.applicationContext
      val ext = source.spiderExt
      try {
        if (ext.isNotEmpty()) {
          spider.init(appObj, ext)
        } else {
          spider.init(appObj)
        }
      } catch (t: Throwable) {
        // 部分 Spider 仅重写了单参 init(Context)，此处温柔回退
        try {
          spider.init(appObj)
        } catch (_: Throwable) {
          com.github.catvod.crawler.SpiderDebug.log("spider.init fallback warning ($api): ${t.message}")
        }
      }

      spiders[source.id] = spider
      return spider
    }
  }

  /** 本地 HTTP 代理回调：内置 `do=ck` 健康探测，并按 `do` / `siteKey` 智能跨多 JAR 路由分发 */
  fun invokeProxy(params: Map<String, String>): Array<Any>? {
    val doKey = params["do"].orEmpty().trim()
    val siteKey = params["siteKey"].orEmpty().trim()

    // 0. 标准 TVBox 端口存活探针 `/proxy?do=ck` 永远秒回 200 "ok"
    if (doKey.equals("ck", ignoreCase = true)) {
      return arrayOf(200, "text/plain; charset=utf-8", ByteArrayInputStream("ok".toByteArray(Charsets.UTF_8)))
    }

    // 1. 若指定了 siteKey，先找对应已初始化 Spider
    if (siteKey.isNotBlank()) {
      spiders.values.firstOrNull { it.siteKey == siteKey }?.let { sp ->
        val res = runCatching { sp.proxy(params) }.getOrNull()
        if (isMeaningfulProxyResult(res)) return res
      }
    }

    // 2. 尝试匹配所有已加载 JAR 的 Proxy.proxy(Map) / Init.proxyInvoke(Map) / Config.PushInfo(Map)
    val orderedLoaders = buildList {
      recentJarKey?.let { jarLoaders[it] }?.let { add(it) }
      jarLoaders.values.forEach { if (!contains(it)) add(it) }
    }
    var fallbackRes: Array<Any>? = null

    if (doKey.equals("pushinfo", ignoreCase = true)) {
      for (loader in orderedLoaders) {
        val pushRes = runCatching {
          val cfgCls = loader.loadClass("com.github.catvod.spider.Config")
          val m = cfgCls.getMethod("PushInfo", Map::class.java)
          @Suppress("UNCHECKED_CAST")
          m.invoke(null, params) as? Array<Any>
        }.getOrNull()
        if (isMeaningfulProxyResult(pushRes)) return pushRes
      }
    }

    for (loader in orderedLoaders) {
      val res = runCatching {
        val proxyCls = loader.loadClass("com.github.catvod.spider.Proxy")
        val m = proxyCls.getMethod("proxy", Map::class.java)
        @Suppress("UNCHECKED_CAST")
        m.invoke(null, params) as? Array<Any>
      }.getOrNull()
      if (isMeaningfulProxyResult(res)) return res
      if (fallbackRes == null && res != null) fallbackRes = res

      val res2 = runCatching {
        val initCls = loader.loadClass("com.github.catvod.spider.Init")
        val m = initCls.getMethod("proxyInvoke", Map::class.java)
        @Suppress("UNCHECKED_CAST")
        m.invoke(null, params) as? Array<Any>
      }.getOrNull()
      if (isMeaningfulProxyResult(res2)) return res2
      if (fallbackRes == null && res2 != null) fallbackRes = res2
    }

    // 3. 按 doKey 兜底查找已初始化 Spider
    if (doKey.isNotBlank()) {
      spiders.values.forEach { sp ->
        if (sp.javaClass.simpleName.contains(doKey, ignoreCase = true) || sp.siteKey.equals(doKey, true)) {
          val res = runCatching { sp.proxy(params) }.getOrNull()
          if (isMeaningfulProxyResult(res)) return res
        }
      }
    }
    return fallbackRes
  }

  private fun isMeaningfulProxyResult(res: Array<Any>?): Boolean {
    if (res == null || res.size < 3) return false
    val code = (res[0] as? Number)?.toInt() ?: return false
    return code != 404 && code > 0
  }

  /** 预先确保 `/sdcard/TVBox` 外部配置目录已就绪（有写权限时生效，方便网盘插件落盘 Cookie） */
  private fun ensureExternalTvBoxDirReady() {
    runCatching {
      @Suppress("DEPRECATION")
      val extRoot = android.os.Environment.getExternalStorageDirectory()
      if (extRoot != null) {
        val tvBoxDir = File(extRoot, "TVBox")
        if (!tvBoxDir.exists()) tvBoxDir.mkdirs()
      }
    }
  }

  suspend fun fetchHomeAndCategories(source: VideoSource): TvBoxHomeResult = withContext(Dispatchers.IO) {
    val spider = getOrCreateSpider(source)
    val homeRaw = try {
      spider.homeContent(true).orEmpty()
    } catch (t: Throwable) {
      throw IllegalStateException(friendlySpiderError(source.apiUrl, t), t)
    }
    val parsed = parseVodListJson(homeRaw, source)
    if (parsed.items.isNotEmpty()) return@withContext parsed

    val homeVideoRaw = runCatching { spider.homeVideoContent() }.getOrNull().orEmpty()
    val parsedVideo = parseVodListJson(homeVideoRaw, source)
    if (parsedVideo.items.isNotEmpty()) {
      return@withContext TvBoxHomeResult(
        categories = parsed.categories.ifEmpty { parsedVideo.categories },
        items = parsedVideo.items,
        styleType = parsedVideo.styleType.ifBlank { parsed.styleType },
        styleRatio = if (parsedVideo.styleRatio > 0f) parsedVideo.styleRatio else parsed.styleRatio,
      )
    }

    // 若首页无默认 list 但有分类，自动拉取首个分类第 1 页，确保一打开就出满屏海报！
    val firstCat = parsed.categories.firstOrNull()
    if (firstCat != null) {
      val catRaw = try {
        spider.categoryContent(firstCat.id, "1", true, HashMap()).orEmpty()
      } catch (t: Throwable) {
        throw IllegalStateException(friendlySpiderError(source.apiUrl, t), t)
      }
      val catParsed = parseVodListJson(catRaw, source)
      return@withContext TvBoxHomeResult(
        categories = parsed.categories,
        items = catParsed.items,
        styleType = catParsed.styleType.ifBlank { parsed.styleType },
        styleRatio = if (catParsed.styleRatio > 0f) catParsed.styleRatio else parsed.styleRatio,
      )
    }
    parsed
  }

  suspend fun fetchCategoryPage(
    source: VideoSource,
    categoryId: String,
    page: Int,
  ): TvBoxCategoryPageResult = withContext(Dispatchers.IO) {
    val spider = getOrCreateSpider(source)
    val raw = try {
      spider.categoryContent(categoryId, page.coerceAtLeast(1).toString(), true, HashMap()).orEmpty()
    } catch (t: Throwable) {
      throw IllegalStateException(friendlySpiderError(source.apiUrl, t), t)
    }
    val parsed = parseVodListJson(raw, source)
    val cleaned = VideoSourceEngine.sanitizeJsonControlCharsInStrings(raw)
    val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
    val pageCount = root?.get("pagecount")?.jsonPrimitive?.intOrNull
    val hasMore = if (pageCount != null && pageCount > 0) page < pageCount else parsed.items.size >= 10
    TvBoxCategoryPageResult(
      items = parsed.items,
      hasMore = hasMore,
      styleType = parsed.styleType,
      styleRatio = parsed.styleRatio,
    )
  }

  /**
   * 执行 TVBox 配置动作（对齐 OK影视 `SiteViewModel.action(siteKey, action)`）：
   * - 支持客户端声明式表单/菜单 Action JSON（先弹窗采集用户选择/输入，再回调 `spider.action(submittedJson)`）；
   * - 支持插件原生弹窗（如饭太硬「我的云盘｜我配置」/ 双龙配置中心通过 `Init.getActivity()` 弹出的网盘与扫码授权窗口）；
   * - 预先保障本地 9978 局域网代理与 `/sdcard/TVBox` 目录就绪，避免扫码后 Cookie 无法落盘或推送连接失败。
   */
  suspend fun executeAction(
    source: VideoSource,
    actionPayload: String,
    isCallback: Boolean = false,
  ): TvBoxActionResult = withContext(Dispatchers.IO) {
    val trimmed = actionPayload.trim()
    if (trimmed.isEmpty()) return@withContext TvBoxActionResult(message = "无效的配置指令")

    ensureProxyStarted()
    ensureExternalTvBoxDirReady()

    if (!isCallback && isDeclarativeClientAction(trimmed)) {
      return@withContext parseActionResponse(trimmed, source)
    }

    val spider = getOrCreateSpider(source)
    // 尽力将当前前台 Activity 同步给插件的 Init（兼容部分依赖 Init.setActivity 的 Spider）
    syncForegroundActivityToLoader(source.spiderJarUrl)

    val rawResp = try {
      spider.action(trimmed)
    } catch (t: Throwable) {
      return@withContext TvBoxActionResult(
        message = friendlySpiderError(source.apiUrl, t),
      )
    }
    parseActionResponse(rawResp, source)
  }

  private fun syncForegroundActivityToLoader(jarSpec: String) {
    val act = MainActivity.currentActivity() ?: return
    val (_, expectedMd5) = parseSpiderSpec(jarSpec)
    val normUrl = VideoSourceEngine.normalizeNetworkUrl(parseSpiderSpec(jarSpec).first)
    val cacheKey = expectedMd5 ?: md5Hex(normUrl.toByteArray(Charsets.UTF_8))
    val loader = jarLoaders[cacheKey] ?: return
    runCatching {
      val initCls = loader.loadClass("com.github.catvod.spider.Init")
      runCatching {
        initCls.getMethod("setActivity", android.app.Activity::class.java).invoke(null, act)
      }
    }
  }

  suspend fun fetchDetail(
    item: VideoItem,
    source: VideoSource,
  ): Pair<VideoItem, List<VideoEpisode>> = withContext(Dispatchers.IO) {
    ensureProxyStarted()
    ensureExternalTvBoxDirReady()
    val spider = getOrCreateSpider(source)
    syncForegroundActivityToLoader(source.spiderJarUrl)
    // 单 Activity 防护：部分配置站（如 csp_Config）的 detailContent 会调用 Init.getActivity().finish() 关闭详情页，
    // 在单 Activity 架构下应直接转调 spider.action(link) 触发配置弹窗而不销毁 MainActivity！
    val apiLower = source.apiUrl.trim().lowercase()
    if (apiLower == "csp_config" || apiLower.endsWith(".config")) {
      runCatching { spider.action(item.link) }
      return@withContext item to emptyList()
    }
    val raw = try {
      spider.detailContent(listOf(item.link)).orEmpty()
    } catch (t: Throwable) {
      throw IllegalStateException(friendlySpiderError(source.apiUrl, t), t)
    }
    val cleaned = VideoSourceEngine.sanitizeJsonControlCharsInStrings(raw)
    val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
      ?: return@withContext item to emptyList()
    val firstObj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject
      ?: return@withContext item to emptyList()

    val parsed = parseSingleVodObject(firstObj, source)
    val playFrom = firstObj["vod_play_from"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val playUrl = firstObj["vod_play_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val episodes = parseTvBoxPlayEpisodes(playFrom, playUrl)

    val merged = item.copy(
      title = parsed?.title?.takeIf { it.isNotBlank() } ?: item.title,
      posterUrl = parsed?.posterUrl ?: item.posterUrl,
      year = parsed?.year?.takeIf { it.isNotBlank() } ?: item.year,
      status = parsed?.status?.takeIf { it.isNotBlank() } ?: item.status,
      director = parsed?.director?.takeIf { it.isNotBlank() } ?: item.director,
      genres = parsed?.genres?.takeIf { it.isNotEmpty() } ?: item.genres,
      description = parsed?.description?.takeIf { it.isNotBlank() } ?: item.description,
      totalEpisodes = episodes.size,
    )
    merged to episodes
  }

  suspend fun search(
    query: String,
    source: VideoSource,
    page: Int = 1,
  ): List<VideoItem> = withContext(Dispatchers.IO) {
    if (!source.searchable) return@withContext emptyList()
    val spider = getOrCreateSpider(source)
    val raw = if (page > 1) {
      runCatching { spider.searchContent(query, false, page.toString()) }
        .getOrElse { spider.searchContent(query, false) }
    } else {
      spider.searchContent(query, false)
    }.orEmpty()
    parseVodListJson(raw, source).items
  }

  suspend fun resolvePlayerStreams(
    episode: VideoEpisode,
    source: VideoSource,
  ): List<VideoStreamCandidate> = withContext(Dispatchers.IO) {
    val spider = getOrCreateSpider(source)
    syncForegroundActivityToLoader(source.spiderJarUrl)
    val flag = episode.group.ifBlank { "主线路" }
    val raw = spider.playerContent(flag, episode.url, emptyList()).orEmpty()
    val (streams, needsSniff) = parsePlayerResultJson(raw, fallbackQuality = flag)

    val usableDirect = streams.filter { st ->
      val u = st.url.lowercase()
      !needsSniff || sniffMediaRegex.containsMatchIn(u) || u.startsWith("http://127.0.0.1")
    }
    if (usableDirect.isNotEmpty() && !needsSniff) {
      return@withContext usableDirect
    }

    // 若返回 parse=1 网页播放地址，自动启动隐藏 WebView 嗅探真实视频流（.m3u8 / .mp4 / .flv / .mpd）
    val sniffTarget = streams.firstOrNull()?.url
      ?: episode.url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    if (sniffTarget != null && appContext != null) {
      val baseHeaders = streams.firstOrNull()?.headers.orEmpty()
      val sniffed = sniffMediaUrlViaWebView(appContext, sniffTarget, baseHeaders)
      if (sniffed != null) {
        return@withContext listOf(sniffed) + streams.filterNot { it.url == sniffed.url }
      }
    }
    streams
  }

  /** 解析 TVBox `vod_play_from` + `vod_play_url`（保留原始线路 flag 与流 id 供 `playerContent` 解析） */
  private fun parseTvBoxPlayEpisodes(playFrom: String, playUrl: String): List<VideoEpisode> {
    if (playUrl.isBlank()) return emptyList()
    val groups = playFrom.split("\$\$\$").map { it.trim() }
    val urlBlocks = playUrl.split("\$\$\$")
    val out = mutableListOf<VideoEpisode>()
    var idx = 0
    urlBlocks.forEachIndexed { gIdx, block ->
      val groupName = groups.getOrNull(gIdx)?.takeIf { it.isNotBlank() } ?: "线路 ${gIdx + 1}"
      block.split("#").forEach { entry ->
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return@forEach
        val sep = trimmed.indexOf('$')
        val epName = if (sep > 0) trimmed.substring(0, sep).trim() else "第 ${idx + 1} 集"
        val epId = if (sep > 0) trimmed.substring(sep + 1).trim() else trimmed
        if (epId.isNotEmpty()) {
          val isDirectMedia = epId.startsWith("http://", true) || epId.startsWith("https://", true)
          val looksDirectFile = isDirectMedia && sniffMediaRegex.containsMatchIn(epId)
          out += VideoEpisode(
            index = idx++,
            name = epName.ifBlank { "第 $idx 集" },
            url = epId,
            group = groupName,
            // 仅当明确是直链媒体流才直接标记 directStreamUrl，否则交由 Spider.playerContent 解析
            directStreamUrl = if (looksDirectFile) epId else null,
          )
        }
      }
    }
    return out
  }

  /** 隐藏 WebView 视频流嗅探器（当 Spider 返回 `parse=1` 网页播放链接时自动捕获真实 `.m3u8/.mp4` 流） */
  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun sniffMediaUrlViaWebView(
    context: Context,
    pageUrl: String,
    extraHeaders: Map<String, String>,
    timeoutMs: Long = 10_000L,
  ): VideoStreamCandidate? {
    val deferred = CompletableDeferred<VideoStreamCandidate?>()
    val mainHandler = Handler(Looper.getMainLooper())
    var webViewRef: WebView? = null

    mainHandler.post {
      try {
        val wv = WebView(context.applicationContext)
        webViewRef = wv
        wv.settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          mediaPlaybackRequiresUserGesture = false
          mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
          userAgentString = extraHeaders["User-Agent"] ?: BookSourceEngine.DEFAULT_USER_AGENT
        }
        wv.webViewClient = object : WebViewClient() {
          override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val reqUrl = request?.url?.toString().orEmpty()
            if (reqUrl.startsWith("http") &&
              !sniffIgnoreRegex.containsMatchIn(reqUrl) &&
              sniffMediaRegex.containsMatchIn(reqUrl) &&
              !deferred.isCompleted
            ) {
              val hdrs = LinkedHashMap<String, String>()
              request?.requestHeaders?.forEach { (k, v) -> if (v.isNotBlank()) hdrs[k] = v }
              if (!hdrs.containsKey("Referer")) hdrs["Referer"] = pageUrl
              deferred.complete(VideoStreamCandidate(url = reqUrl, originalUrl = reqUrl, quality = "嗅探直链", headers = hdrs))
            }
            return super.shouldInterceptRequest(view, request)
          }
        }
        if (extraHeaders.isNotEmpty()) wv.loadUrl(pageUrl, extraHeaders) else wv.loadUrl(pageUrl)
      } catch (_: Throwable) {
        if (!deferred.isCompleted) deferred.complete(null)
      }
    }

    val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
    mainHandler.post {
      runCatching {
        webViewRef?.stopLoading()
        webViewRef?.destroy()
      }
      webViewRef = null
    }
    return result
  }

  fun clearAll() {
    synchronized(spiderLock) {
      spiders.values.forEach { runCatching { it.destroy() } }
      spiders.clear()
      jarLoaders.clear()
    }
  }
}

/**
 * 完整本地 HTTP/1.1 代理服务（监听 `0.0.0.0`，默认 9978 端口，被占用自动分配空闲端口）。
 * 专供 TVBox Spider 的 `http://127.0.0.1:<port>/proxy?...` 与局域网手机扫码推送页
 * `http://<lanIp>:<port>/proxy?do=pushinfo` / `?do=push&operate=web` 使用：
 * - 绑定所有网卡（`0.0.0.0`），确保微信/另一台手机扫码推送网盘 Cookie 可直连；
 * - 完整支持 `GET`、`POST`（`application/x-www-form-urlencoded` & JSON 请求体解析）、`HEAD` 与 `OPTIONS` CORS 预检；
 * - 内置 `do=ck` 健康探测秒回 `200 ok`，确保所有插件启动端口探测 100% 命中。
 */
internal class TvBoxLocalProxyServer(
  private val preferredPort: Int = 9978,
  private val handler: (Map<String, String>) -> Array<Any>?,
) {
  companion object {
    private const val MAX_POST_BODY_BYTES = 2 * 1024 * 1024
  }

  @Volatile
  private var serverSocket: ServerSocket? = null
  private val pool = Executors.newCachedThreadPool()

  fun boundPort(): Int = serverSocket?.localPort ?: -1

  @Synchronized
  fun startIfNeeded() {
    if (serverSocket != null && serverSocket?.isClosed == false) return
    val ss = runCatching {
      ServerSocket(preferredPort, 64)
    }.getOrElse {
      runCatching { ServerSocket(0, 64) }.getOrNull()
    } ?: return
    serverSocket = ss
    if (preferredPort == 9978) {
      Proxy.set(ss.localPort)
    }
    Thread({
      while (!ss.isClosed) {
        val client = runCatching { ss.accept() }.getOrNull() ?: break
        pool.execute { handleClient(client) }
      }
    }, "TvBoxProxyAccept").apply { isDaemon = true; start() }
  }

  @Synchronized
  fun stop() {
    runCatching { serverSocket?.close() }
    serverSocket = null
  }

  private fun handleClient(socket: Socket) {
    socket.use { sock ->
      runCatching {
        sock.soTimeout = 20_000
        val input = BufferedInputStream(sock.getInputStream())
        val output = sock.getOutputStream()
        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0].trim().uppercase()
        val rawPath = parts[1]
        val params = LinkedHashMap<String, String>()
        params["method"] = method

        // 解析 URL 查询参数
        val qIdx = rawPath.indexOf('?')
        if (qIdx >= 0 && qIdx + 1 < rawPath.length) {
          parseFormPairs(rawPath.substring(qIdx + 1), params)
        }

        // 读取全部 HTTP 请求头，透传常用头并提取 Content-Length / Content-Type
        var contentLength = 0
        var contentType = ""
        while (true) {
          val line = readAsciiLine(input) ?: break
          if (line.isEmpty()) break
          val colon = line.indexOf(':')
          if (colon > 0) {
            val hk = line.substring(0, colon).trim().lowercase()
            val hv = line.substring(colon + 1).trim()
            when (hk) {
              "content-length" -> contentLength = hv.toIntOrNull()?.coerceIn(0, MAX_POST_BODY_BYTES) ?: 0
              "content-type" -> contentType = hv.lowercase()
            }
            if (hk in setOf("range", "referer", "user-agent", "cookie", "origin", "authorization", "host")) {
              params[hk] = hv
            }
          }
        }

        // 支持浏览器 CORS 预检（避免扫码推送网页 AJAX 提交被跨域策略拦截）
        if (method == "OPTIONS") {
          writeSimpleResponse(
            out = output,
            code = 200,
            mime = "text/plain; charset=utf-8",
            body = ByteArray(0),
            headers = mapOf(
              "Access-Control-Allow-Origin" to "*",
              "Access-Control-Allow-Methods" to "GET, POST, HEAD, OPTIONS",
              "Access-Control-Allow-Headers" to "*",
            ),
          )
          return
        }

        // 完整读取 POST/PUT 请求体并兼容解析表单参数与 JSON 载荷
        if (contentLength > 0 && (method == "POST" || method == "PUT")) {
          val bodyBytes = readFixedBytes(input, contentLength)
          if (bodyBytes.isNotEmpty()) {
            val bodyStr = String(bodyBytes, Charsets.UTF_8)
            params["postData"] = bodyStr
            params["body"] = bodyStr
            if (contentType.contains("application/x-www-form-urlencoded") ||
              (!contentType.contains("json") && bodyStr.contains('=') && !bodyStr.trimStart().startsWith("{"))
            ) {
              parseFormPairs(bodyStr, params)
            } else if (contentType.contains("json") || bodyStr.trimStart().startsWith("{")) {
              runCatching {
                val obj = BookSourceEngine.lenientJson.parseToJsonElement(bodyStr).jsonObject
                obj.forEach { (k, v) ->
                  val pv = (v as? JsonPrimitive)?.contentOrNull
                  if (pv != null && !params.containsKey(k)) {
                    params[k] = pv
                  }
                }
              }
            }
          }
        }

        // 内置标准 TVBox 端口探针：即使尚未加载任何 Spider 也确保 `/proxy?do=ck` 稳定返回 `200 ok`
        if (params["do"].equals("ck", ignoreCase = true)) {
          writeSimpleResponse(
            out = output,
            code = 200,
            mime = "text/plain; charset=utf-8",
            body = if (method == "HEAD") ByteArray(0) else "ok".toByteArray(Charsets.UTF_8),
            headers = emptyMap(),
          )
          return
        }

        val res = handler(params)
        if (res == null || res.size < 3) {
          writeSimpleResponse(output, 404, "text/plain; charset=utf-8", "Not Found".toByteArray(), emptyMap())
          return
        }
        val statusCode = (res[0] as? Number)?.toInt() ?: 200
        val mime = (res[1] as? String)?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
        val extraHeaders = LinkedHashMap<String, String>()
        if (res.size >= 4 && res[3] is Map<*, *>) {
          (res[3] as Map<*, *>).forEach { (k, v) ->
            if (k != null && v != null) extraHeaders[k.toString()] = v.toString()
          }
        }

        if (method == "HEAD") {
          (res[2] as? InputStream)?.let { runCatching { it.close() } }
          writeSimpleResponse(output, statusCode, mime, ByteArray(0), extraHeaders)
          return
        }

        val bodyObj: Any? = res[2]
        when (bodyObj) {
          is InputStream -> {
            writeStreamResponse(output, statusCode, mime, bodyObj, extraHeaders)
          }
          is ByteArray -> {
            writeSimpleResponse(output, statusCode, mime, bodyObj, extraHeaders)
          }
          is String -> {
            writeSimpleResponse(output, statusCode, mime, bodyObj.toByteArray(Charsets.UTF_8), extraHeaders)
          }
          null -> {
            writeSimpleResponse(output, statusCode, mime, ByteArray(0), extraHeaders)
          }
          else -> {
            writeSimpleResponse(output, statusCode, mime, bodyObj.toString().toByteArray(Charsets.UTF_8), extraHeaders)
          }
        }
      }
    }
  }

  private fun parseFormPairs(raw: String, out: MutableMap<String, String>) {
    raw.split("&").forEach { pair ->
      if (pair.isBlank()) return@forEach
      val eq = pair.indexOf('=')
      if (eq > 0) {
        val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
        val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
        out[k] = v
      }
    }
  }

  private fun readFixedBytes(input: InputStream, expectedLength: Int): ByteArray {
    val out = ByteArrayOutputStream(expectedLength.coerceAtMost(64 * 1024))
    val buf = ByteArray(8192)
    var remaining = expectedLength
    while (remaining > 0) {
      val n = input.read(buf, 0, minOf(buf.size, remaining))
      if (n <= 0) break
      out.write(buf, 0, n)
      remaining -= n
    }
    return out.toByteArray()
  }

  private fun readAsciiLine(input: InputStream): String? {
    val sb = StringBuilder(128)
    var prev = -1
    while (true) {
      val b = input.read()
      if (b == -1) return if (sb.isEmpty()) null else sb.toString()
      if (b == '\n'.code) {
        if (prev == '\r'.code && sb.isNotEmpty()) sb.setLength(sb.length - 1)
        return sb.toString()
      }
      sb.append(b.toChar())
      prev = b
    }
  }

  private fun statusReason(code: Int): String = when (code) {
    200 -> "OK"
    206 -> "Partial Content"
    301 -> "Moved Permanently"
    302 -> "Found"
    403 -> "Forbidden"
    404 -> "Not Found"
    else -> "Status"
  }

  private fun writeSimpleResponse(
    out: OutputStream,
    code: Int,
    mime: String,
    body: ByteArray,
    headers: Map<String, String>,
  ) {
    val sb = StringBuilder()
    sb.append("HTTP/1.1 ").append(code).append(' ').append(statusReason(code)).append("\r\n")
    sb.append("Content-Type: ").append(mime).append("\r\n")
    sb.append("Content-Length: ").append(body.size).append("\r\n")
    if (headers.keys.none { it.equals("Access-Control-Allow-Origin", ignoreCase = true) }) {
      sb.append("Access-Control-Allow-Origin: *\r\n")
    }
    sb.append("Connection: close\r\n")
    headers.forEach { (k, v) ->
      if (!k.equals("Content-Length", true) && !k.equals("Transfer-Encoding", true)) {
        sb.append(k).append(": ").append(v).append("\r\n")
      }
    }
    sb.append("\r\n")
    out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    if (body.isNotEmpty()) out.write(body)
    out.flush()
  }

  private fun writeStreamResponse(
    out: OutputStream,
    code: Int,
    mime: String,
    stream: InputStream,
    headers: Map<String, String>,
  ) {
    stream.use { ins ->
      val sb = StringBuilder()
      sb.append("HTTP/1.1 ").append(code).append(' ').append(statusReason(code)).append("\r\n")
      sb.append("Content-Type: ").append(mime).append("\r\n")
      if (headers.keys.none { it.equals("Access-Control-Allow-Origin", ignoreCase = true) }) {
        sb.append("Access-Control-Allow-Origin: *\r\n")
      }
      sb.append("Connection: close\r\n")
      headers.forEach { (k, v) ->
        if (!k.equals("Transfer-Encoding", true)) {
          sb.append(k).append(": ").append(v).append("\r\n")
        }
      }
      sb.append("\r\n")
      out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
      val buf = ByteArray(16 * 1024)
      while (true) {
        val n = ins.read(buf)
        if (n <= 0) break
        out.write(buf, 0, n)
      }
      out.flush()
    }
  }
}
