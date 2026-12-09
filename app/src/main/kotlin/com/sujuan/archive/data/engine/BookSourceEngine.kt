package com.sujuan.archive.data.engine

import android.content.Context
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.ChapterContent
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.ComicPage
import com.sujuan.archive.data.model.ExploreCategory
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.SourceCheckResult
import com.sujuan.archive.data.model.SourceDebugStep
import com.sujuan.archive.data.model.SourceHealthState
import com.sujuan.archive.data.model.SourceVerificationRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import org.seimicrawler.xpath.JXDocument
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * 聚合书源搜索事件
 */
sealed interface SearchEvent {
  data class SourceFinished(
    val sourceId: String,
    val sourceName: String,
    val items: List<BookItem>,
    val error: String? = null,
  ) : SearchEvent
}

/**
 * 线程安全域名隔离 CookieJar（支持会话保持与 WebView Cookie 互补）
 */
class ArchiveCookieJar : CookieJar {
  private val store = ConcurrentHashMap<String, ConcurrentHashMap<String, Cookie>>()

  override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
    if (cookies.isEmpty()) return
    val hostMap = store.computeIfAbsent(url.host.lowercase()) { ConcurrentHashMap() }
    val now = System.currentTimeMillis()
    for (cookie in cookies) {
      if (cookie.expiresAt < now) {
        hostMap.remove(cookie.name)
      } else {
        hostMap[cookie.name] = cookie
      }
    }
  }

  override fun loadForRequest(url: HttpUrl): List<Cookie> {
    val host = url.host.lowercase()
    val now = System.currentTimeMillis()
    val matched = mutableListOf<Cookie>()
    store.forEach { (domain, map) ->
      if (host == domain || host.endsWith(".$domain")) {
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
          val c = iter.next().value
          if (c.expiresAt < now) iter.remove()
          else if (c.matches(url)) matched += c
        }
      }
    }
    return matched
  }

  fun cookieHeaderFor(rawUrl: String): String {
    val host = runCatching { URI(rawUrl.substringBefore('#')).host?.lowercase() }.getOrNull() ?: return ""
    val pairs = mutableListOf<String>()
    store.forEach { (domain, map) ->
      if (host == domain || host.endsWith(".$domain")) {
        map.values.forEach { pairs += "${it.name}=${it.value}" }
      }
    }
    return pairs.joinToString("; ")
  }

  fun importCookieHeader(rawUrl: String, cookieHeader: String) {
    if (cookieHeader.isBlank()) return
    val httpUrl = rawUrl.toHttpUrlOrNull() ?: return
    val host = httpUrl.host.lowercase()
    val hostMap = store.computeIfAbsent(host) { ConcurrentHashMap() }
    val expires = System.currentTimeMillis() + 7L * 24L * 3600L * 1000L
    cookieHeader.split(";").forEach { part ->
      val trimmed = part.trim()
      val eq = trimmed.indexOf('=')
      if (eq > 0) {
        val name = trimmed.substring(0, eq).trim()
        val value = trimmed.substring(eq + 1).trim()
        if (name.isNotEmpty()) {
          val parsed = runCatching {
            Cookie.Builder()
              .hostOnlyDomain(host)
              .path("/")
              .name(name)
              .value(value)
              .expiresAt(expires)
              .build()
          }.getOrNull()
          if (parsed != null) hostMap[name] = parsed
        }
      }
    }
  }

  fun clearFor(rawUrl: String) {
    val host = runCatching { URI(rawUrl.substringBefore('#')).host?.lowercase() }.getOrNull() ?: return
    store.remove(host)
    store.keys.filter { it.endsWith(".$host") || host.endsWith(".$it") }.forEach { store.remove(it) }
  }
}

/**
 * 素卷文库核心书源引擎（v2）。
 *
 * 完整覆盖：
 * - 内置公开 API 适配器：MangaDex v5（漫画）、中文维基文库、古登堡 Gutendex、Open Library、XKCD 条漫
 * - Legado 3.0 通用规则解析：
 *   - `@js:` / `<js>...</js>`（Rhino 沙箱 + 1.8s 超时看门狗）
 *   - `@XPath:` / `//` / `./`（JsoupXpath）
 *   - `{{$.field}}` / `{{@css:...}}` / `{{js}}` 规则模板插值
 *   - `@put:{k:rule}` / `@get:{k}` 规则变量
 *   - CSS / `@css:` / `class.` / `tag.` / `id.` / `text.` / `children` / `[a:b]` 切片 / `!` 排除
 *   - `&&` 并集 / `||` 兜底 / `##regex##replace(###)` 正则替换
 *   - `CookieJar` 域名会话保持 & 无头 `WebView` SPA 自动渲染兜底
 *   - 302 搜索直达详情页自动识别
 *   - `ruleBookInfo.init` / `ruleToc` 倒序 `-` 与多页 `nextTocUrl` / `ruleContent` 多页 `nextContentUrl`
 *   - 智能 Vue `{{item.title}}` 模板清洗 + 智能目录/漫画图页启发式兜底
 *   - 发现页 `exploreUrl` 动态分类解析与抓取
 *   - 4 MB 单响应硬上限 + 连接池并发限流，彻底避免 255+ 书源并发 OOM 闪退
 */
class BookSourceEngine(
  private val appContext: Context? = null,
  private val cookieJar: ArchiveCookieJar = ArchiveCookieJar(),
  private val client: OkHttpClient = defaultHttpClient(cookieJar),
) {

  companion object {
    // 严格对齐 Legado 桌面 Chrome UA（避免 PC 规则书源站因 Mobile UA 返回 302 移动端结构或 WAF 403）
    const val DEFAULT_USER_AGENT =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private const val MAX_TEXT_BODY_BYTES = 2_500_000 // 单本详情/正文 2.5 MB 上限
    private const val MAX_BULK_SEARCH_BYTES = 1 * 1024 * 1024 // 批量并发搜索 1 MB 上限，防止 255 源 OOM
    private const val MAX_TOC_PAGES = 12
    private const val MAX_CONTENT_PAGES = 10

    private val jsBlockRegex = Regex("<js>([\\s\\S]*?)</js>", RegexOption.IGNORE_CASE)
    private val templateRegex = Regex("\\{\\{([\\s\\S]*?)\\}\\}")
    private val putRuleRegex = Regex("@put:\\{([\\s\\S]*?)\\}", RegexOption.IGNORE_CASE)
    private val getRuleRegex = Regex("@get:\\{([^\\}]+)\\}", RegexOption.IGNORE_CASE)
    private val regexGroupRef = Regex("\\$(?:\\{(\\d+)\\}|(\\d+))")
    private val bracketExRegex = Regex("^(.*)\\[!([0-9:,-]+)\\]$")
    private val sliceRegex = Regex("^(.*)\\[(-?\\d*):(-?\\d*)\\]$")
    private val singleBracketRegex = Regex("^(.*)\\[(-?\\d+)\\]$")
    private val trailingNumRegex = Regex("^(.*?)\\.(-?\\d+)$")
    private val cssClassSplitRegex = Regex("[.\\s]+")
    private val jsonFilterCmpRegex = Regex("^@\\.([A-Za-z0-9_$.\\[\\]'\"-]+)\\s*(==|!=|>=|<=|>|<|=~)\\s*(.+)$")
    private val chapterTitleHintRegex = Regex(
      "(第\\s*[零一二三四五六七八九十百千万两0-9]{1,6}\\s*[章节回卷话話集部篇]|Chapter\\s*[0-9]+|Ch\\.?\\s*[0-9]+|^[0-9]{1,4}[\\s._、話话章])",
      RegexOption.IGNORE_CASE,
    )

    val lenientJson = Json {
      ignoreUnknownKeys = true
      isLenient = true
      coerceInputValues = true
      prettyPrint = true
    }

    /** 严格 RFC 8259 JSON 解析器：用于区分标准 JSON 与单引号/无引号 JS 对象字面量（避免把 `'POST'` 误解析成带单引号字符串） */
    private val strictJson = Json {
      ignoreUnknownKeys = true
      isLenient = false
    }

    /**
     * IPv4 优先 + DoH 双保险 DNS：
     * 解决国内网络/部分 WiFi 下 IPv6 不可达或本地 DNS 污染导致明明网页能开却报 `failed to connect` 的误判。
     */
    private val ipv4FirstResilientDns: Dns = object : Dns {
      override fun lookup(hostname: String): List<InetAddress> {
        val resolved = VideoSourceEngine.resilientDns.lookup(hostname)
        if (resolved.size <= 1) return resolved
        return resolved.sortedBy { if (it is Inet4Address) 0 else 1 }
      }
    }

    /** 宽松 SSL TrustManager（对齐 Legado：兼容中小书站过期证书/缺少中间证书链，消除 `CertPathValidatorException` 误杀） */
    private val lenientTrustManager: X509TrustManager = object : X509TrustManager {
      override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
      override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private fun OkHttpClient.Builder.applyLenientTls(): OkHttpClient.Builder {
      runCatching {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(lenientTrustManager), SecureRandom())
        sslSocketFactory(sslContext.socketFactory, lenientTrustManager)
        hostnameVerifier { _, _ -> true }
        connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
      }
      return this
    }

    fun defaultHttpClient(cookieJar: ArchiveCookieJar = ArchiveCookieJar()): OkHttpClient {
      val dispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 8
      }
      return OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .cookieJar(cookieJar)
        .dns(ipv4FirstResilientDns)
        .applyLenientTls()
        .callTimeout(16, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()
    }

    /**
     * 解析 Legado JSON 文本（支持单个对象、标准数组、以及包装对象）
     */
    fun parseLegadoSourcesJson(raw: String): List<LegadoBookSource> {
      val cleaned = raw.trim().removePrefix("\uFEFF")
      if (cleaned.isEmpty()) return emptyList()
      val element = lenientJson.parseToJsonElement(cleaned)
      val list = when (element) {
        is JsonArray -> element.mapNotNull { decodeSingleSource(it) }
        is JsonObject -> {
          val nested = element["sources"] ?: element["data"] ?: element["bookSources"]
          if (nested is JsonArray) {
            nested.mapNotNull { decodeSingleSource(it) }
          } else {
            listOfNotNull(decodeSingleSource(element))
          }
        }
        else -> emptyList()
      }
      return list.filter { it.bookSourceUrl.isNotBlank() && it.bookSourceName.isNotBlank() }
    }

    private fun decodeSingleSource(element: JsonElement): LegadoBookSource? {
      return runCatching {
        lenientJson.decodeFromJsonElement(LegadoBookSource.serializer(), element)
      }.getOrNull()
    }

    fun generateCatalogCode(mediaType: MediaType, seed: String): String {
      val num = (abs(seed.hashCode()) % 89999) + 10000
      return "${mediaType.codePrefix}-$num"
    }

    /**
     * 将任意书源 URL / 章节 URL 清洗为严格符合 OkHttp RFC 7230 校验规则的 HTTP `Referer` 值。
     *
     * 社区 Legado 书源常在 `bookSourceUrl` 后附加 `#🎃`、`#备用` 等非 ASCII 片段用于去重；
     * 若直接传入 `addHeader("Referer", ...)` 会触发 `Headers.checkValue` 在主线程抛出 `IllegalArgumentException` 闪退。
     * - 剥离 Legado `,{"..."}` 选项后缀与 `#...` 片段（RFC 7231 §5.5.2 规定 Referer 不含 fragment）
     * - 对路径/查询中残留的非 ASCII 字符按 UTF-8 百分号编码
     * - 最终逐字符校验仅包含 `0x20..0x7E`，异常则返回 `null`
     */
    fun sanitizeReferer(raw: String?): String? {
      if (raw.isNullOrBlank()) return null
      val stripped = raw
        .substringBefore(",{")
        .substringBefore('#')
        .replace("\r", "")
        .replace("\n", "")
        .trim()
      if (!stripped.startsWith("http://", ignoreCase = true) &&
        !stripped.startsWith("https://", ignoreCase = true)
      ) {
        return null
      }
      val encoded = encodeNonAsciiUrlChars(stripped)
      return encoded.takeIf { it.isNotEmpty() && isValidOkHttpHeaderValue(it) }
    }

    /**
     * 清洗普通 HTTP Header 值（如书源自定义 `User-Agent`），移除换行/控制字符及非 ASCII 字符。
     */
    fun sanitizeHeaderValue(raw: String?): String? {
      if (raw.isNullOrBlank()) return null
      val cleaned = buildString(raw.length) {
        for (c in raw) {
          if (c == '\t' || c.code in 0x20..0x7E) append(c)
        }
      }.trim()
      return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun encodeNonAsciiUrlChars(url: String): String {
      var allSafe = true
      for (c in url) {
        if (c.code !in 0x21..0x7E) {
          allSafe = false
          break
        }
      }
      if (allSafe) return url
      val bytes = url.toByteArray(Charsets.UTF_8)
      val sb = StringBuilder(bytes.size + 16)
      for (b in bytes) {
        val v = b.toInt() and 0xFF
        if (v in 0x21..0x7E) {
          sb.append(v.toChar())
        } else {
          sb.append('%')
          sb.append("0123456789ABCDEF"[v ushr 4])
          sb.append("0123456789ABCDEF"[v and 0x0F])
        }
      }
      return sb.toString()
    }

    private fun isValidOkHttpHeaderValue(value: String): Boolean {
      for (c in value) {
        if (c != '\t' && c.code !in 0x20..0x7E) return false
      }
      return true
    }
  }

  private val gutendexTextCache = object : LinkedHashMap<String, List<Pair<String, String>>>(4, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Pair<String, String>>>?): Boolean = size > 4
  }

  /** 会话级书源响应耗时记录（毫秒；Long.MAX_VALUE 表示近期超时/失败），用于把快源优先调度到前面 */
  private val sessionLatencyMs = ConcurrentHashMap<String, Long>()

  /**
   * 将用户在可见 WebView 中手动登录或完成安全验证后产生的 Cookie 同步到 OkHttp CookieJar。
   */
  fun syncWebViewCookies(vararg urls: String): Boolean {
    if (appContext == null) return false
    var syncedAny = false
    runCatching { android.webkit.CookieManager.getInstance().flush() }
    urls.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().forEach { u ->
      val header = WebViewFetcher.getCookieHeader(u)
      if (!header.isNullOrBlank()) {
        cookieJar.importCookieHeader(u, header)
        syncedAny = true
      }
    }
    return syncedAny
  }

  fun clearCookiesFor(url: String) {
    cookieJar.clearFor(url)
  }

  private fun createHostBridge(
    source: LegadoBookSource,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    vars: MutableMap<String, String> = mutableMapOf(),
    isBulk: Boolean = false,
  ): LegadoJsRuntime.HostBridge =
    object : LegadoJsRuntime.HostBridge {
      override fun httpGet(url: String, headers: Map<String, String>): LegadoJsRuntime.HttpResult {
        val merged = parseHeaderMap(source.header) + headers
        val resolved = splitLegadoUrlOption(resolveUrl(source.bookSourceUrl, url)).first
        return executeGetResultSync(
          url = resolved,
          headers = merged,
          useCookie = source.enabledCookieJar != false,
          maxBytes = if (isBulk) MAX_BULK_SEARCH_BYTES else MAX_TEXT_BODY_BYTES,
        )
      }

      override fun httpPost(url: String, body: String, headers: Map<String, String>): LegadoJsRuntime.HttpResult {
        val merged = parseHeaderMap(source.header) + headers
        val resolved = splitLegadoUrlOption(resolveUrl(source.bookSourceUrl, url)).first
        return executePostResultSync(
          url = resolved,
          resolvedBody = body,
          headers = merged,
          charsetName = "UTF-8",
          useCookie = source.enabledCookieJar != false,
          maxBytes = if (isBulk) MAX_BULK_SEARCH_BYTES else MAX_TEXT_BODY_BYTES,
        )
      }

      override fun httpRequestLegado(rawUrl: String): LegadoJsRuntime.HttpResult {
        val (urlOnly, optSuffix) = splitLegadoUrlOption(rawUrl.trim())
        var method = "GET"
        var postBody = ""
        var charset = "UTF-8"
        val mergedHeaders = LinkedHashMap(parseHeaderMap(source.header))
        if (optSuffix.isNotEmpty()) {
          val parsedOpt = parseLegadoUrlOptionJson(optSuffix.removePrefix(","))
          parsedOpt?.let { obj ->
            obj["method"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { method = it }
            extractOptionBody(obj["body"])?.let { postBody = it }
            obj["charset"]?.jsonPrimitive?.contentOrNull?.let { charset = it }
            extractOptionHeaders(obj["headers"]).forEach { (k, v) -> mergedHeaders[k] = v }
          }
        }
        val resolved = resolveUrl(source.bookSourceUrl, urlOnly)
        val useCookie = source.enabledCookieJar != false
        val limit = if (isBulk) MAX_BULK_SEARCH_BYTES else MAX_TEXT_BODY_BYTES
        return if (method == "POST") {
          executePostResultSync(resolved, postBody, mergedHeaders, charset, useCookie, limit)
        } else {
          executeGetResultSync(resolved, mergedHeaders, useCookie, limit, charset)
        }
      }

      override fun webViewGet(html: String?, url: String?, js: String?): String {
        if (isBulk || appContext == null) return html.orEmpty()
        val target = url?.takeIf { it.startsWith("http") } ?: return html.orEmpty()
        return runCatching {
          kotlinx.coroutines.runBlocking {
            WebViewFetcher.fetchRenderedHtml(appContext, target, parseHeaderMap(source.header), js)?.first.orEmpty()
          }
        }.getOrDefault("")
      }

      override fun getCookie(url: String): String {
        val c1 = cookieJar.cookieHeaderFor(url)
        val c2 = if (appContext != null) WebViewFetcher.getCookieHeader(url).orEmpty() else ""
        return listOf(c1, c2).filter { it.isNotBlank() }.distinct().joinToString("; ")
      }

      override fun setCookie(url: String, cookie: String) {
        cookieJar.importCookieHeader(url, cookie)
      }

      override fun removeCookie(url: String) = cookieJar.clearFor(url)

      override fun evalRuleString(content: String, rule: String, baseUrl: String): String {
        return evalUnifiedRule(
          initialValue = content,
          rawRule = rule,
          source = source,
          baseUrl = baseUrl,
          fullSrc = content,
          vars = vars,
          book = book,
          chapter = chapter,
          preserveLineBreaks = false,
          singleValue = true,
          isBulk = isBulk,
        )
      }

      override fun evalRuleList(content: String, rule: String, baseUrl: String): List<String> {
        val trimmed = content.trim()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[") || rule.trim().startsWith("$.") || rule.trim().startsWith("@json:")) {
          val el = runCatching { lenientJson.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
          evalJsonList(el, rule).map { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }
        } else {
          val doc = parseCleanHtml(content, baseUrl)
          val r = rule.trim()
          val atIdx = r.lastIndexOf('@')
          if (atIdx > 0 && !r.startsWith("@css:") && !r.startsWith("@XPath:", true)) {
            val sel = r.substring(0, atIdx)
            val attr = r.substring(atIdx + 1)
            selectElements(doc, sel).map { extractAttr(listOf(it), attr, baseUrl, preserveLineBreaks = false, singleValue = true) }
              .filter { it.isNotBlank() }
          } else {
            selectElements(doc, r).map { it.outerHtml() }
          }
        }
      }

      override fun evalRuleElements(content: String, rule: String, baseUrl: String): List<Element> {
        val doc = parseCleanHtml(content, baseUrl)
        return selectElements(doc, rule)
      }
    }

  /**
   * 高速固定工作池并发全网多源聚合搜索（默认 16 并发，支持 2..24 线程调节；
   * 真正可取消底层 OkHttp Socket、批量禁用无头 WebView、优先调度快源/可读源）。
   */
  fun searchAcrossSources(
    query: String,
    sources: List<LegadoBookSource>,
    mediaFilter: MediaFilter,
    maxConcurrency: Int = 16,
    perSourceTimeoutMs: Long = 6_000L,
    prioritySourceUrls: Set<String> = emptySet(),
    deprioritizeSourceUrls: Set<String> = emptySet(),
  ): Flow<SearchEvent> = channelFlow {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return@channelFlow

    val activeSources = sources
      .filter { it.enabled }
      .filter {
        when (mediaFilter) {
          MediaFilter.ALL -> it.bookSourceType == 0 || it.bookSourceType == 2
          MediaFilter.NOVEL -> it.bookSourceType == 0
          MediaFilter.COMIC -> it.bookSourceType == 2
        }
      }
      .sortedWith(
        compareBy<LegadoBookSource> { src ->
          val sess = sessionLatencyMs[src.bookSourceUrl]
          when {
            src.bookSourceUrl in prioritySourceUrls -> 0
            sess != null && sess < 5_000L -> 1
            src.isBuiltinApi -> 2
            src.bookSourceUrl in deprioritizeSourceUrls || sess == Long.MAX_VALUE -> 4
            else -> 3
          }
        }
          .thenBy { sessionLatencyMs[it.bookSourceUrl] ?: if (it.respondTime in 1L..30_000L) it.respondTime else 5_000L }
          .thenByDescending { it.weight }
          .thenBy { it.customOrder },
      )

    if (activeSources.isEmpty()) return@channelFlow

    val queue = Channel<LegadoBookSource>(Channel.UNLIMITED)
    activeSources.forEach { queue.trySend(it) }
    queue.close()

    val workerCount = maxConcurrency.coerceIn(2, 24).coerceAtMost(activeSources.size)
    coroutineScope {
      repeat(workerCount) {
        launch(Dispatchers.IO) {
          for (source in queue) {
            val t0 = System.currentTimeMillis()
            val result = withTimeoutOrNull(perSourceTimeoutMs) {
              try {
                Result.success(searchSingleSource(source, trimmed, isBulk = true))
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: OutOfMemoryError) {
                Result.failure(IllegalStateException("页面过大已跳过"))
              } catch (t: Throwable) {
                Result.failure(t)
              }
            }
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            when {
              result == null -> {
                sessionLatencyMs[source.bookSourceUrl] = Long.MAX_VALUE
                send(SearchEvent.SourceFinished(source.bookSourceUrl, source.bookSourceName, emptyList(), "超时"))
              }
              result.isSuccess -> {
                val items = result.getOrThrow()
                sessionLatencyMs[source.bookSourceUrl] = if (items.isNotEmpty()) elapsed else (elapsed + 1200L)
                send(SearchEvent.SourceFinished(source.bookSourceUrl, source.bookSourceName, items))
              }
              else -> {
                sessionLatencyMs[source.bookSourceUrl] = Long.MAX_VALUE
                send(
                  SearchEvent.SourceFinished(
                    source.bookSourceUrl,
                    source.bookSourceName,
                    emptyList(),
                    result.exceptionOrNull()?.message?.take(60) ?: "解析失败",
                  ),
                )
              }
            }
          }
        }
      }
    }
  }

  /**
   * 远程拉取书源 JSON（主链失败自动回退镜像）
   */
  suspend fun fetchSourcesFromUrl(primaryUrl: String, mirrorUrl: String? = null): Pair<List<LegadoBookSource>, String> =
    withContext(Dispatchers.IO) {
      val urls = listOfNotNull(
        primaryUrl.trim().takeIf { it.isNotEmpty() },
        mirrorUrl?.trim()?.takeIf { it.isNotEmpty() },
      )
      var lastError: Throwable? = null
      for (target in urls) {
        try {
          val text = executeGetText(target, mapOf("Accept" to "application/json, text/plain, */*"), useCookie = false, maxBytes = 6 * 1024 * 1024)
          val parsed = parseLegadoSourcesJson(text)
          if (parsed.isNotEmpty()) return@withContext parsed to target
        } catch (t: Throwable) {
          lastError = t
        }
      }
      throw IllegalStateException("未能解析出有效 Legado JSON 书源：${lastError?.message ?: "返回为空"}")
    }

  /**
   * 增强型三段式连通性校验（Cookie 同步 -> 搜索 -> 发现榜单兜底 -> 目录验证）：
   * - 精准区分「全链路可读」、「发现可读」、「需登录/网页验证(NEEDS_AUTH)」与真正「失效(FAILED)」
   * - 不再把仅需写入 Cookie/登录的优质源（如起点中文）或搜索限流但发现榜单可用的源误判为失效
   */
  suspend fun checkSource(source: LegadoBookSource, deepVerifyToc: Boolean = true): SourceCheckResult =
    withContext(Dispatchers.IO) {
      val start = System.currentTimeMillis()
      // 校验前先将可见 WebView 已写入的最新 Cookie 同步进引擎
      syncWebViewCookies(source.bookSourceUrl, source.loginUrl.orEmpty())

      val testKey = source.ruleSearch?.checkKeyWord?.takeIf { it.isNotBlank() }
        ?: if (source.mediaType == MediaType.COMIC) "海贼" else "诡秘"

      var authException: SourceVerificationRequiredException? = null
      var searchFailure: Throwable? = null
      var matchedItems: List<BookItem> = emptyList()
      var viaExplore = false

      val completed = withTimeoutOrNull(20_000L) {
        // 阶段 1：尝试搜索校验（多关键词回退，覆盖玄幻/古典/漫画等不同站型，减少“搜索返回 0 条”误杀）
        if (!source.searchUrl.isNullOrBlank() || source.isBuiltinApi) {
          val fallbackKeys = if (source.mediaType == MediaType.COMIC) {
            listOf(testKey, "海贼", "斗罗", "frieren").distinct()
          } else {
            listOf(testKey, "斗破", "修仙", "红楼梦").distinct()
          }
          for (kw in fallbackKeys.take(3)) {
            try {
              val items = searchSingleSource(source, kw, isBulk = !deepVerifyToc, detectVerify = true)
              if (items.isNotEmpty()) {
                matchedItems = items
                searchFailure = null
                break
              }
            } catch (ce: CancellationException) {
              throw ce
            } catch (ve: SourceVerificationRequiredException) {
              authException = ve
              break
            } catch (t: Throwable) {
              if (searchFailure == null) searchFailure = t
              // 网络层错误无需重复换关键词再超时两次
              if (t is IOException) break
            }
          }
        }

        // 阶段 2：若搜索未命中或需验证，但该书源支持发现页，自动探测首个可点击发现分类（避免将起点中文等发现可用源判死）
        if (matchedItems.isEmpty() && source.supportsExplore) {
          val firstCat = runCatching { parseExploreCategories(source) }
            .getOrDefault(emptyList())
            .firstOrNull { !it.isHeader && it.url.isNotBlank() }
          if (firstCat != null) {
            try {
              val expItems = fetchExploreBooks(source, firstCat, page = 1)
              if (expItems.isNotEmpty()) {
                matchedItems = expItems
                viaExplore = true
                authException = null
              }
            } catch (ce: CancellationException) {
              throw ce
            } catch (ve: SourceVerificationRequiredException) {
              if (authException == null) authException = ve
            } catch (_: Throwable) {
            }
          }
        }

        // 阶段 3：若拿到书目，按需探测详情/目录
        val tocCount = if (matchedItems.isNotEmpty() && deepVerifyToc) {
          val best = if (viaExplore) matchedItems.first()
          else matchedItems.firstOrNull { SearchRelevance.scoreBook(it, testKey) > 0 } ?: matchedItems.first()
          try {
            fetchBookDetailAndToc(best, source).second.size
          } catch (ve: SourceVerificationRequiredException) {
            if (authException == null) authException = ve
            -2
          } catch (_: Throwable) {
            0
          }
        } else if (matchedItems.isNotEmpty()) {
          -1
        } else {
          0
        }
        tocCount
      }

      val elapsed = System.currentTimeMillis() - start
      if (completed == null) {
        return@withContext SourceCheckResult(source.bookSourceUrl, SourceHealthState.FAILED, elapsed, "请求超时")
      }
      if (matchedItems.isNotEmpty()) {
        val count = matchedItems.size
        val prefix = if (viaExplore) "发现" else "搜"
        return@withContext when {
          completed > 0 && elapsed <= 6500L ->
            SourceCheckResult(source.bookSourceUrl, SourceHealthState.OK, elapsed, "可读 · $prefix$count / 目录${completed}章", true)
          completed > 0 ->
            SourceCheckResult(source.bookSourceUrl, SourceHealthState.SLOW, elapsed, "较慢可读 · ${completed}章", true)
          completed == -2 ->
            SourceCheckResult(
              sourceUrl = source.bookSourceUrl,
              state = SourceHealthState.NEEDS_AUTH,
              latencyMs = elapsed,
              message = "目录需登录/验证",
              verifiedToc = false,
              authUrl = authException?.targetUrl ?: source.loginUrl ?: source.bookSourceUrl,
            )
          viaExplore ->
            SourceCheckResult(source.bookSourceUrl, SourceHealthState.OK, elapsed, "发现可读 · ${count}本", true)
          completed == 0 ->
            SourceCheckResult(source.bookSourceUrl, SourceHealthState.SLOW, elapsed, "搜${count}条 · 目录待测", false)
          else ->
            SourceCheckResult(source.bookSourceUrl, SourceHealthState.OK, elapsed, "搜到 ${count} 条", false)
        }
      }

      val ve = authException
      if (ve != null) {
        val hint = source.bookSourceComment?.trim()?.lineSequence()?.firstOrNull()?.take(34)
          ?.takeIf { it.isNotBlank() } ?: ve.message.take(38)
        return@withContext SourceCheckResult(
          sourceUrl = source.bookSourceUrl,
          state = SourceHealthState.NEEDS_AUTH,
          latencyMs = elapsed,
          message = "需网页验证 · $hint",
          verifiedToc = false,
          authUrl = ve.targetUrl,
        )
      }

      // 若书源声明了 loginUrl 且注释明确说明需先写入 Cookie/登录，则标为 NEEDS_AUTH 而非红字失效
      val comment = source.bookSourceComment.orEmpty()
      val commentHintsAuth = comment.contains("cookie", true) ||
        comment.contains("登录") ||
        comment.contains("验证") ||
        comment.contains("浏览器")
      if (!source.loginUrl.isNullOrBlank() && commentHintsAuth) {
        return@withContext SourceCheckResult(
          sourceUrl = source.bookSourceUrl,
          state = SourceHealthState.NEEDS_AUTH,
          latencyMs = elapsed,
          message = "需先打开网页写入 Cookie / 登录",
          verifiedToc = false,
          authUrl = source.loginUrl,
        )
      }

      // 若搜索/发现均因连接重置、TLS 指纹或人机拦截失败，但在单源深度测速下尝试探测站点主页连通性，
      // 防止如笔趣阁等 WebView 可正常打开阅读的站点被冤判为红字“失效”导致误删
      if (deepVerifyToc && appContext != null && source.bookSourceUrl.startsWith("http", ignoreCase = true) && searchFailure is IOException) {
        val rendered = runCatching {
          withTimeoutOrNull(8_000L) {
            val hdrs = parseHeaderMap(source.header)
            WebViewFetcher.fetchRenderedHtml(appContext, source.bookSourceUrl, hdrs)
          }
        }.getOrNull()
        val html = rendered?.first.orEmpty()
        if (html.length > 600 && !html.contains("ERR_NAME_NOT_RESOLVED", true) && !html.contains("ERR_CONNECTION_REFUSED", true)) {
          return@withContext SourceCheckResult(
            sourceUrl = source.bookSourceUrl,
            state = SourceHealthState.NEEDS_AUTH,
            latencyMs = System.currentTimeMillis() - start,
            message = "网页可正常访问 · 请点「网页」同步会话后重试",
            verifiedToc = false,
            authUrl = source.loginUrl?.takeIf { it.startsWith("http") } ?: source.bookSourceUrl,
          )
        }
      }

      val errMsg = searchFailure?.message?.take(42) ?: "搜索返回 0 条"
      SourceCheckResult(source.bookSourceUrl, SourceHealthState.FAILED, elapsed, errMsg)
    }

  suspend fun checkSourcesBatch(
    sources: List<LegadoBookSource>,
    deepVerifyToc: Boolean = true,
    onProgress: (SourceCheckResult) -> Unit,
  ) = withContext(Dispatchers.IO) {
    if (sources.isEmpty()) return@withContext
    val queue = Channel<LegadoBookSource>(Channel.UNLIMITED)
    sources.forEach { queue.trySend(it) }
    queue.close()
    // 批量校验节流至 6 并发，防止 4000+ 书源瞬时打满系统连接池造成假性 Connection reset / failed to connect
    val workerCount = 6.coerceAtMost(sources.size)
    coroutineScope {
      repeat(workerCount) {
        launch(Dispatchers.IO) {
          for (source in queue) {
            val res = checkSource(source, deepVerifyToc)
            onProgress(res)
          }
        }
      }
    }
  }

  /**
   * 书源编辑器实时分步调试器（搜索 -> 详情 -> 目录 -> 首章正文/图页）
   */
  suspend fun debugSource(
    source: LegadoBookSource,
    keyword: String,
    onStep: (SourceDebugStep) -> Unit,
  ) = withContext(Dispatchers.IO) {
    val key = keyword.trim().ifBlank { source.ruleSearch?.checkKeyWord?.ifBlank { "诡秘" } ?: "诡秘" }
    val t0 = System.currentTimeMillis()
    onStep(SourceDebugStep("准备", true, "开始调试「${source.bookSourceName}」，关键词：$key"))

    val searchItems = try {
      val list = searchSingleSource(source, key)
      val ms = System.currentTimeMillis() - t0
      if (list.isEmpty()) {
        onStep(SourceDebugStep("搜索", false, "耗时 ${ms}ms · 返回 0 条结果", "请检查 searchUrl 与 ruleSearch.bookList / name 规则"))
        return@withContext
      }
      val preview = list.take(3).joinToString("\n") { "· ${it.title} / ${it.author}\n  ${it.bookUrl}" }
      onStep(SourceDebugStep("搜索", true, "耗时 ${ms}ms · 解析 ${list.size} 条结果", preview))
      list
    } catch (t: Throwable) {
      onStep(SourceDebugStep("搜索", false, "搜索异常：${t.message ?: t.javaClass.simpleName}"))
      return@withContext
    }

    val target = searchItems.firstOrNull { SearchRelevance.scoreBook(it, key) > 0 } ?: searchItems.first()
    val t1 = System.currentTimeMillis()
    val (detailBook, chapters) = try {
      val pair = fetchBookDetailAndToc(target, source)
      val ms = System.currentTimeMillis() - t1
      val info = buildString {
        appendLine("书名：${pair.first.title}")
        appendLine("作者：${pair.first.author}")
        appendLine("封面：${pair.first.coverUrl ?: "无"}")
        appendLine("目录 URL：${pair.first.tocUrl.ifBlank { pair.first.bookUrl }}")
        append("简介：${pair.first.description.take(100)}")
      }
      onStep(SourceDebugStep("详情", true, "耗时 ${ms}ms · 元数据已解析", info))
      if (pair.second.isEmpty()) {
        val jsErr = LegadoJsRuntime.consumeLastError()
        val extraHint = buildString {
          append("请检查 ruleBookInfo.tocUrl 与 ruleToc.chapterList / chapterName / chapterUrl")
          if (!jsErr.isNullOrBlank()) append("\n最近 JS 异常：$jsErr")
        }
        onStep(SourceDebugStep("目录", false, "返回 0 个章节", extraHint))
        return@withContext
      }
      val chPreview = pair.second.take(4).joinToString("\n") { "${it.index + 1}. ${it.title} -> ${it.url.take(60)}" }
      onStep(SourceDebugStep("目录", true, "共 ${pair.second.size} 章/话", chPreview))
      pair
    } catch (t: Throwable) {
      onStep(SourceDebugStep("详情/目录", false, "解析异常：${t.message ?: t.javaClass.simpleName}"))
      return@withContext
    }

    val firstChapter = chapters.first()
    val t2 = System.currentTimeMillis()
    try {
      val content = fetchChapterContent(detailBook, firstChapter, source)
      val ms = System.currentTimeMillis() - t2
      if (source.mediaType == MediaType.COMIC) {
        if (content.comicPages.isEmpty()) {
          onStep(SourceDebugStep("正文(图)", false, "耗时 ${ms}ms · 提取到 0 张漫画图片", "请检查 ruleContent.content"))
        } else {
          val urls = content.comicPages.take(4).joinToString("\n") { it.imageUrl ?: it.localPath.orEmpty() }
          onStep(SourceDebugStep("正文(图)", true, "耗时 ${ms}ms · 共 ${content.comicPages.size} 张图页", urls))
        }
      } else {
        val text = content.paragraphs.joinToString("\n")
        if (text.isBlank()) {
          onStep(SourceDebugStep("正文", false, "耗时 ${ms}ms · 正文为空", "请检查 ruleContent.content"))
        } else {
          onStep(SourceDebugStep("正文", true, "耗时 ${ms}ms · 共 ${text.length} 字 / ${content.paragraphs.size} 段", text.take(260)))
        }
      }
    } catch (t: Throwable) {
      onStep(SourceDebugStep("正文", false, "正文异常：${t.message ?: t.javaClass.simpleName}"))
    }
  }

  // region 发现页（Explore）分类解析与抓取

  fun parseExploreCategories(source: LegadoBookSource): List<ExploreCategory> {
    when (source.builtinAdapter) {
      "mangadex" -> return listOf(
        ExploreCategory("漫画榜单", "", basisPercent = 1f, isHeader = true),
        ExploreCategory("热门追更", "popular", basisPercent = 0.5f),
        ExploreCategory("中文最新", "zh_latest", basisPercent = 0.5f),
        ExploreCategory("高分口碑", "top_rated", basisPercent = 0.5f),
        ExploreCategory("已完结漫画", "completed", basisPercent = 0.5f),
      )
      "wikisource" -> return listOf(
        ExploreCategory("中文典籍", "", basisPercent = 1f, isHeader = true),
        ExploreCategory("古典小说", "小说", basisPercent = 0.33f),
        ExploreCategory("志怪传奇", "聊斋", basisPercent = 0.33f),
        ExploreCategory("近代文学", "鲁迅", basisPercent = 0.33f),
        ExploreCategory("史传典籍", "史记", basisPercent = 0.33f),
        ExploreCategory("诗词文集", "唐诗", basisPercent = 0.33f),
      )
      "gutendex" -> return listOf(
        ExploreCategory("公版文学", "", basisPercent = 1f, isHeader = true),
        ExploreCategory("世界热门", "popular", basisPercent = 0.5f),
        ExploreCategory("中文公版", "zh", basisPercent = 0.5f),
        ExploreCategory("科幻奇幻", "science fiction", basisPercent = 0.5f),
        ExploreCategory("推理悬疑", "detective", basisPercent = 0.5f),
      )
      "xkcd" -> return listOf(
        ExploreCategory("最新连载", "latest", basisPercent = 0.5f),
      )
    }

    var raw = source.exploreUrl?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()

    // 支持 @js: / <js> 动态生成发现分类
    if (raw.startsWith("@js:", true) || raw.contains("<js>", true)) {
      val script = when {
        raw.startsWith("@js:", true) -> raw.substring(4)
        else -> jsBlockRegex.find(raw)?.groupValues?.get(1).orEmpty()
      }
      raw = LegadoJsRuntime.eval(script, source, raw, source.bookSourceUrl, host = createHostBridge(source)).trim()
    }
    if (raw.isEmpty()) return emptyList()

    // 格式 1：Legado JSON 数组 [{"title":"玄幻","url":"https://...","style":{"layout_flexBasisPercent":0.25}}]
    if (raw.startsWith("[")) {
      val parsed = runCatching {
        lenientJson.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
          val obj = el.jsonObject
          val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          if (title.isEmpty()) return@mapNotNull null
          val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          val rawBasis = obj["style"]?.jsonObject?.get("layout_flexBasisPercent")?.jsonPrimitive?.floatOrNull
            ?: 0f
          val isHeader = url.isEmpty()
          val basis = when {
            isHeader -> 1f
            rawBasis > 0f -> rawBasis.coerceIn(0.18f, 1f)
            else -> 0f
          }
          ExploreCategory(title = title, url = url, basisPercent = basis, isHeader = isHeader)
        }
      }.getOrDefault(emptyList())
      if (parsed.isNotEmpty()) return parsed
    }

    // 格式 2：经典 `标题::URL`（按换行或 && 分隔；空 URL 如 `热门分类::` 识别为分组标题行）
    return raw.split(Regex("\\r?\\n|&&"))
      .map { it.trim() }
      .filter { it.contains("::") }
      .mapNotNull { line ->
        val idx = line.indexOf("::")
        val title = line.substring(0, idx).trim()
        val url = line.substring(idx + 2).trim()
        if (title.isEmpty()) return@mapNotNull null
        val isHeader = url.isEmpty()
        ExploreCategory(
          title = title,
          url = url,
          basisPercent = if (isHeader) 1f else 0f,
          isHeader = isHeader,
        )
      }
  }

  suspend fun fetchExploreBooks(
    source: LegadoBookSource,
    category: ExploreCategory,
    page: Int = 1,
  ): List<BookItem> = withContext(Dispatchers.IO) {
    when (source.builtinAdapter) {
      "mangadex" -> fetchMangaDexExplore(source, category.url, page)
      "wikisource" -> searchWikisource(source, category.url)
      "gutendex" -> fetchGutendexExplore(source, category.url, page)
      "xkcd" -> searchXkcd(source, "")
      else -> fetchLegadoExplore(source, category, page)
    }
  }

  private suspend fun fetchMangaDexExplore(source: LegadoBookSource, key: String, page: Int): List<BookItem> {
    val offset = ((page - 1).coerceAtLeast(0)) * 14
    val base = "https://api.mangadex.org/manga?limit=14&offset=$offset&includes[]=cover_art&includes[]=author&contentRating[]=safe&contentRating[]=suggestive"
    val url = when (key) {
      "zh_latest" -> "$base&availableTranslatedLanguage[]=zh&availableTranslatedLanguage[]=zh-hk&order[latestUploadedChapter]=desc"
      "top_rated" -> "$base&order[rating]=desc&hasAvailableChapters=true"
      "completed" -> "$base&status[]=completed&order[followedCount]=desc"
      else -> "$base&order[followedCount]=desc&hasAvailableChapters=true"
    }
    return parseMangaDexListUrl(source, url)
  }

  private suspend fun fetchGutendexExplore(source: LegadoBookSource, key: String, page: Int): List<BookItem> {
    val url = when (key) {
      "popular" -> "https://gutendex.com/books?page=$page"
      "zh" -> "https://gutendex.com/books?languages=zh&page=$page"
      else -> "https://gutendex.com/books?topic=${URLEncoder.encode(key, "UTF-8")}&page=$page"
    }
    return parseGutendexListUrl(source, url)
  }

  private suspend fun fetchLegadoExplore(
    source: LegadoBookSource,
    category: ExploreCategory,
    page: Int,
  ): List<BookItem> {
    if (category.url.isBlank() || category.isHeader) return emptyList()
    val exp = source.ruleExplore
    val fallback = source.ruleSearch
    val listRule = exp?.bookList?.takeIf { it.isNotBlank() }
      ?: fallback?.bookList?.takeIf { it.isNotBlank() }
      ?: return emptyList()

    val (body, finalUrl) = executeLegadoRequest(
      rawUrl = category.url,
      source = source,
      baseHeaders = parseHeaderMap(source.header),
      page = page,
      allowWebView = true,
      detectVerification = true,
    )
    val parsed = parseBookListResponse(
      body = body,
      finalUrl = finalUrl,
      source = source,
      listRule = listRule,
      nameRule = exp?.name ?: fallback?.name,
      authorRule = exp?.author ?: fallback?.author,
      introRule = exp?.intro ?: fallback?.intro,
      kindRule = exp?.kind ?: fallback?.kind,
      lastChapterRule = exp?.lastChapter ?: fallback?.lastChapter,
      bookUrlRule = exp?.bookUrl ?: fallback?.bookUrl,
      coverUrlRule = exp?.coverUrl ?: fallback?.coverUrl,
      wordCountRule = exp?.wordCount ?: fallback?.wordCount,
      categoryLabel = category.title,
    )
    if (parsed.isEmpty()) {
      detectVerificationReason(200, body)?.let { reason ->
        throw SourceVerificationRequiredException(
          targetUrl = source.loginUrl?.takeIf { it.startsWith("http") } ?: finalUrl,
          sourceName = source.bookSourceName,
          statusCode = 200,
          message = reason,
        )
      }
    }
    return parsed
  }

  // endregion

  suspend fun searchSingleSource(
    source: LegadoBookSource,
    query: String,
    isBulk: Boolean = false,
    detectVerify: Boolean = !isBulk,
  ): List<BookItem> =
    withContext(Dispatchers.IO) {
      when (source.builtinAdapter) {
        "mangadex" -> searchMangaDex(source, query)
        "wikisource" -> searchWikisource(source, query)
        "gutendex" -> searchGutendex(source, query)
        "openlibrary" -> searchOpenLibrary(source, query)
        "xkcd" -> searchXkcd(source, query)
        else -> searchLegadoGeneric(source, query, isBulk = isBulk, detectVerify = detectVerify)
      }
    }

  suspend fun fetchBookDetailAndToc(
    book: BookItem,
    source: LegadoBookSource,
  ): Pair<BookItem, List<ChapterItem>> = withContext(Dispatchers.IO) {
    when (source.builtinAdapter) {
      "mangadex" -> fetchMangaDexToc(book)
      "wikisource" -> fetchWikisourceToc(book)
      "gutendex" -> fetchGutendexToc(book)
      "openlibrary" -> fetchOpenLibraryToc(book)
      "xkcd" -> fetchXkcdToc(book)
      else -> fetchLegadoDetailAndToc(book, source)
    }
  }

  suspend fun fetchChapterContent(
    book: BookItem,
    chapter: ChapterItem,
    source: LegadoBookSource,
  ): ChapterContent = withContext(Dispatchers.IO) {
    when (source.builtinAdapter) {
      "mangadex" -> fetchMangaDexChapter(chapter)
      "wikisource" -> fetchWikisourceChapter(chapter)
      "gutendex" -> fetchGutendexChapter(book, chapter)
      "openlibrary" -> ChapterContent(
        chapterTitle = chapter.title,
        paragraphs = listOf(
          book.description.ifBlank { "该条目来自 Open Library 馆藏目录。" },
          "原始馆藏链接：${book.bookUrl}",
          "提示：Open Library 仅提供开放图书元数据，请点击「换源」切换全文书源。",
        ),
      )
      "xkcd" -> fetchXkcdChapter(chapter)
      else -> fetchLegadoChapterContent(book, chapter, source)
    }
  }

  // region 内置公开 API 适配器

  private suspend fun searchMangaDex(source: LegadoBookSource, query: String): List<BookItem> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url =
      "https://api.mangadex.org/manga?title=$encoded&limit=16&includes[]=cover_art&includes[]=author&contentRating[]=safe&contentRating[]=suggestive&order[relevance]=desc"
    return parseMangaDexListUrl(source, url)
  }

  private suspend fun parseMangaDexListUrl(source: LegadoBookSource, url: String): List<BookItem> {
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val root = lenientJson.parseToJsonElement(body).jsonObject
    val data = root["data"]?.jsonArray ?: return emptyList()
    return data.mapNotNull { el ->
      val obj = el.jsonObject
      val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val attrs = obj["attributes"]?.jsonObject ?: return@mapNotNull null
      val titleObj = attrs["title"]?.jsonObject
      val altTitles = attrs["altTitles"]?.jsonArray.orEmpty()
      val zhTitle = altTitles.firstNotNullOfOrNull { alt ->
        val m = alt.jsonObject
        m["zh"]?.jsonPrimitive?.contentOrNull ?: m["zh-hk"]?.jsonPrimitive?.contentOrNull
      }
      val primaryTitle = zhTitle
        ?: titleObj?.get("zh")?.jsonPrimitive?.contentOrNull
        ?: titleObj?.get("ja-ro")?.jsonPrimitive?.contentOrNull
        ?: titleObj?.get("en")?.jsonPrimitive?.contentOrNull
        ?: titleObj?.values?.firstOrNull()?.jsonPrimitive?.contentOrNull
        ?: return@mapNotNull null

      val descObj = attrs["description"]?.jsonObject
      val desc = descObj?.get("zh")?.jsonPrimitive?.contentOrNull
        ?: descObj?.get("zh-hk")?.jsonPrimitive?.contentOrNull
        ?: descObj?.get("en")?.jsonPrimitive?.contentOrNull
        ?: descObj?.values?.firstOrNull()?.jsonPrimitive?.contentOrNull
        ?: ""

      val status = when (attrs["status"]?.jsonPrimitive?.contentOrNull.orEmpty()) {
        "completed" -> "已完结"
        "hiatus" -> "休刊中"
        else -> "连载中"
      }

      val rels = obj["relationships"]?.jsonArray.orEmpty()
      val author = rels.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "author" }
        ?.jsonObject?.get("attributes")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        ?: "MangaDex"
      val coverFile = rels.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "cover_art" }
        ?.jsonObject?.get("attributes")?.jsonObject?.get("fileName")?.jsonPrimitive?.contentOrNull
      val coverUrl = coverFile?.let { "https://uploads.mangadex.org/covers/$id/$it.512.jpg" }
      val tags = attrs["tags"]?.jsonArray.orEmpty().take(3).mapNotNull { tagEl ->
        tagEl.jsonObject["attributes"]?.jsonObject?.get("name")?.jsonObject?.get("en")?.jsonPrimitive?.contentOrNull
      }

      BookItem(
        id = "mangadex:$id",
        title = primaryTitle.trim(),
        author = author,
        mediaType = MediaType.COMIC,
        status = status,
        catalogCode = generateCatalogCode(MediaType.COMIC, id),
        category = "全网漫画",
        tags = tags,
        description = desc.trim(),
        coverUrl = coverUrl,
        coverReferer = "https://mangadex.org/",
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        bookUrl = "https://mangadex.org/title/$id",
        tocUrl = id,
        latestChapter = attrs["lastChapter"]?.jsonPrimitive?.contentOrNull?.let { "第 $it 话" }.orEmpty(),
      )
    }
  }

  private suspend fun fetchMangaDexToc(book: BookItem): Pair<BookItem, List<ChapterItem>> {
    val mangaId = book.tocUrl.ifBlank { book.bookUrl.substringAfterLast("/") }
    val zhFeed =
      "https://api.mangadex.org/manga/$mangaId/feed?limit=96&translatedLanguage[]=zh&translatedLanguage[]=zh-hk&order[chapter]=asc&includeEmptyPages=0"
    var chapters = parseMangaDexFeed(zhFeed)
    if (chapters.isEmpty()) {
      val fallbackFeed =
        "https://api.mangadex.org/manga/$mangaId/feed?limit=96&translatedLanguage[]=en&translatedLanguage[]=ja&order[chapter]=asc&includeEmptyPages=0"
      chapters = parseMangaDexFeed(fallbackFeed)
    }
    return book.copy(
      totalChapters = chapters.size,
      latestChapter = chapters.lastOrNull()?.title ?: book.latestChapter,
    ) to chapters
  }

  private suspend fun parseMangaDexFeed(feedUrl: String): List<ChapterItem> {
    val body = executeGetText(feedUrl, mapOf("Accept" to "application/json"), useCookie = false)
    val data = lenientJson.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<ChapterItem>()
    data.forEach { el ->
      val obj = el.jsonObject
      val chapId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
      val attrs = obj["attributes"]?.jsonObject ?: return@forEach
      val pages = attrs["pages"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
      if (pages <= 0) return@forEach
      val chNum = attrs["chapter"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val lang = attrs["translatedLanguage"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val titlePart = attrs["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
      val dedupKey = if (chNum.isNotBlank()) "$lang:$chNum" else chapId
      if (!seen.add(dedupKey)) return@forEach
      val label = buildString {
        if (chNum.isNotBlank()) append("第 $chNum 话") else append("单话")
        if (titlePart != null) append(" · $titlePart")
        if (lang.isNotBlank() && !lang.startsWith("zh")) append(" [$lang]")
      }
      result += ChapterItem(index = result.size, title = label, url = chapId, wordHint = "$pages 页", isComic = true)
    }
    return result
  }

  private suspend fun fetchMangaDexChapter(chapter: ChapterItem): ChapterContent {
    val url = "https://api.mangadex.org/at-home/server/${chapter.url}"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val root = lenientJson.parseToJsonElement(body).jsonObject
    val baseUrl = root["baseUrl"]?.jsonPrimitive?.contentOrNull
      ?: throw IllegalStateException("MangaDex 图床地址为空")
    val chObj = root["chapter"]?.jsonObject ?: throw IllegalStateException("章节数据为空")
    val hash = chObj["hash"]?.jsonPrimitive?.contentOrNull ?: ""
    val useSaver = chObj["dataSaver"]?.jsonArray?.isNotEmpty() == true
    val files = (if (useSaver) chObj["dataSaver"] else chObj["data"])?.jsonArray
      ?: return ChapterContent(chapterTitle = chapter.title)
    val folder = if (useSaver) "data-saver" else "data"
    val pages = files.mapIndexedNotNull { idx, item ->
      val file = item.jsonPrimitive.contentOrNull ?: return@mapIndexedNotNull null
      ComicPage(index = idx, imageUrl = "$baseUrl/$folder/$hash/$file", referer = "https://mangadex.org/")
    }
    return ChapterContent(chapterTitle = chapter.title, comicPages = pages)
  }

  private suspend fun searchWikisource(source: LegadoBookSource, query: String): List<BookItem> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url =
      "https://zh.wikisource.org/w/api.php?action=query&list=search&srnamespace=0&srlimit=12&srsearch=$encoded&format=json"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val items = lenientJson.parseToJsonElement(body)
      .jsonObject["query"]?.jsonObject?.get("search")?.jsonArray ?: return emptyList()
    return items.mapNotNull { el ->
      val obj = el.jsonObject
      val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val rootTitle = title.substringBefore("/")
      val snippet = Jsoup.parse(obj["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()).text()
      val pageId = obj["pageid"]?.jsonPrimitive?.contentOrNull ?: rootTitle
      BookItem(
        id = "wikisource:$rootTitle",
        title = rootTitle,
        author = "维基文库公版",
        mediaType = MediaType.NOVEL,
        status = "公版全本",
        catalogCode = generateCatalogCode(MediaType.NOVEL, pageId),
        category = "公版典籍",
        tags = listOf("公版", "中文"),
        description = snippet,
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        bookUrl = "https://zh.wikisource.org/wiki/${URLEncoder.encode(rootTitle, "UTF-8")}",
        tocUrl = rootTitle,
      )
    }.distinctBy { it.title }
  }

  private suspend fun fetchWikisourceToc(book: BookItem): Pair<BookItem, List<ChapterItem>> {
    val prefix = URLEncoder.encode("${book.tocUrl.ifBlank { book.title }}/", "UTF-8")
    val url =
      "https://zh.wikisource.org/w/api.php?action=query&list=allpages&apnamespace=0&apprefix=$prefix&aplimit=80&format=json"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val pages = lenientJson.parseToJsonElement(body)
      .jsonObject["query"]?.jsonObject?.get("allpages")?.jsonArray.orEmpty()
    val chapters = if (pages.isNotEmpty()) {
      pages.mapIndexedNotNull { idx, el ->
        val fullTitle = el.jsonObject["title"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
        ChapterItem(index = idx, title = fullTitle.substringAfter("/", fullTitle), url = fullTitle)
      }
    } else {
      listOf(ChapterItem(index = 0, title = "正文全文", url = book.tocUrl.ifBlank { book.title }))
    }
    return book.copy(totalChapters = chapters.size) to chapters
  }

  private suspend fun fetchWikisourceChapter(chapter: ChapterItem): ChapterContent {
    val encoded = URLEncoder.encode(chapter.url, "UTF-8")
    val url = "https://zh.wikisource.org/w/api.php?action=parse&page=$encoded&prop=text&format=json"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val html = lenientJson.parseToJsonElement(body)
      .jsonObject["parse"]?.jsonObject?.get("text")?.jsonObject?.get("*")?.jsonPrimitive?.contentOrNull ?: ""
    val doc = Jsoup.parse(html)
    doc.select("table, .ws-noexport, .mw-editsection, style, script, .header").remove()
    val paras = doc.select("p, dd, li").map { it.text().trim() }.filter { it.isNotEmpty() }
      .ifEmpty { doc.text().split("\n").map { it.trim() }.filter { it.isNotEmpty() } }
    return ChapterContent(chapterTitle = chapter.title, paragraphs = paras)
  }

  private suspend fun searchGutendex(source: LegadoBookSource, query: String): List<BookItem> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    return parseGutendexListUrl(source, "https://gutendex.com/books?search=$encoded")
  }

  private suspend fun parseGutendexListUrl(source: LegadoBookSource, url: String): List<BookItem> {
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val results = lenientJson.parseToJsonElement(body).jsonObject["results"]?.jsonArray ?: return emptyList()
    return results.take(14).mapNotNull { el ->
      val obj = el.jsonObject
      val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val author = obj["authors"]?.jsonArray?.firstOrNull()
        ?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: "Public Domain"
      val formats = obj["formats"]?.jsonObject
      val cover = formats?.get("image/jpeg")?.jsonPrimitive?.contentOrNull
      val textUrl = formats?.entries?.firstOrNull { (k, _) ->
        k.startsWith("text/plain") && k.contains("utf-8", ignoreCase = true)
      }?.value?.jsonPrimitive?.contentOrNull
        ?: formats?.entries?.firstOrNull { (k, _) -> k.startsWith("text/plain") }?.value?.jsonPrimitive?.contentOrNull
        ?: return@mapNotNull null
      val subjects = obj["subjects"]?.jsonArray.orEmpty().take(2).mapNotNull { it.jsonPrimitive.contentOrNull }
      BookItem(
        id = "gutenberg:$id",
        title = title.trim(),
        author = author.trim(),
        mediaType = MediaType.NOVEL,
        status = "公版完结",
        catalogCode = generateCatalogCode(MediaType.NOVEL, "pg$id"),
        category = "世界名著",
        tags = subjects,
        description = subjects.joinToString(" · ").ifBlank { "Project Gutenberg 公版电子书" },
        coverUrl = cover,
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        bookUrl = "https://www.gutenberg.org/ebooks/$id",
        tocUrl = textUrl,
      )
    }
  }

  private suspend fun fetchGutendexToc(book: BookItem): Pair<BookItem, List<ChapterItem>> {
    val raw = executeGetText(book.tocUrl, emptyMap(), useCookie = false)
    val split = LocalBookImporter.splitTextIntoChapters(raw)
    val chapters = split.mapIndexed { idx, pair ->
      ChapterItem(index = idx, title = pair.first, url = "${book.tocUrl}#chunk=$idx", wordHint = "${pair.second.length} 字")
    }
    synchronized(gutendexTextCache) { gutendexTextCache[book.tocUrl] = split }
    return book.copy(totalChapters = chapters.size) to chapters
  }

  private suspend fun fetchGutendexChapter(book: BookItem, chapter: ChapterItem): ChapterContent {
    val baseUrl = chapter.url.substringBefore("#chunk=").ifBlank { book.tocUrl }
    val chunks = synchronized(gutendexTextCache) { gutendexTextCache[baseUrl] } ?: run {
      val raw = executeGetText(baseUrl, emptyMap(), useCookie = false)
      LocalBookImporter.splitTextIntoChapters(raw).also {
        synchronized(gutendexTextCache) { gutendexTextCache[baseUrl] = it }
      }
    }
    val text = chunks.getOrNull(chapter.index)?.second.orEmpty()
    val paragraphs = text.split(Regex("\\r?\\n\\s*\\r?\\n|\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
    return ChapterContent(chapterTitle = chapter.title, paragraphs = paragraphs)
  }

  private suspend fun searchOpenLibrary(source: LegadoBookSource, query: String): List<BookItem> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url = "https://openlibrary.org/search.json?q=$encoded&limit=10"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val docs = lenientJson.parseToJsonElement(body).jsonObject["docs"]?.jsonArray ?: return emptyList()
    return docs.mapNotNull { el ->
      val obj = el.jsonObject
      val key = obj["key"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val author = obj["author_name"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: "未知作者"
      val coverId = obj["cover_i"]?.jsonPrimitive?.contentOrNull
      val year = obj["first_publish_year"]?.jsonPrimitive?.contentOrNull
      BookItem(
        id = "openlib:$key",
        title = title,
        author = author,
        mediaType = MediaType.NOVEL,
        status = year?.let { "${it}年出版" } ?: "馆藏条目",
        catalogCode = generateCatalogCode(MediaType.NOVEL, key),
        category = "开放目录",
        description = "Open Library 开放馆藏索引条目，首版年份：${year ?: "未知"}。",
        coverUrl = coverId?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" },
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        bookUrl = "https://openlibrary.org$key",
        tocUrl = key,
      )
    }
  }

  private fun fetchOpenLibraryToc(book: BookItem): Pair<BookItem, List<ChapterItem>> =
    book.copy(totalChapters = 1) to listOf(ChapterItem(index = 0, title = "馆藏摘要与索引信息", url = book.bookUrl))

  private suspend fun searchXkcd(source: LegadoBookSource, query: String): List<BookItem> {
    val num = query.trim().toIntOrNull()
    val url = if (num != null && num > 0) "https://xkcd.com/$num/info.0.json" else "https://xkcd.com/info.0.json"
    val body = executeGetText(url, mapOf("Accept" to "application/json"), useCookie = false)
    val obj = lenientJson.parseToJsonElement(body).jsonObject
    val latestNum = obj["num"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 2900
    val title = obj["safe_title"]?.jsonPrimitive?.contentOrNull ?: "XKCD #$latestNum"
    val img = obj["img"]?.jsonPrimitive?.contentOrNull
    val alt = obj["alt"]?.jsonPrimitive?.contentOrNull.orEmpty()
    return listOf(
      BookItem(
        id = "xkcd:series",
        title = if (num != null) "XKCD #$num · $title" else "XKCD 科学极客条漫",
        author = "Randall Munroe",
        mediaType = MediaType.COMIC,
        status = "连载至 #$latestNum",
        catalogCode = "CM-0$latestNum",
        category = "极客条漫",
        tags = listOf("科学", "幽默", "公开API"),
        description = alt,
        coverUrl = img,
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        bookUrl = "https://xkcd.com/$latestNum/",
        tocUrl = latestNum.toString(),
        latestChapter = "#$latestNum $title",
      ),
    )
  }

  private fun fetchXkcdToc(book: BookItem): Pair<BookItem, List<ChapterItem>> {
    val head = book.tocUrl.toIntOrNull() ?: 2900
    val chapters = (0 until 15).map { offset ->
      val n = (head - offset).coerceAtLeast(1)
      ChapterItem(index = offset, title = "第 #$n 话", url = "https://xkcd.com/$n/info.0.json", isComic = true)
    }
    return book.copy(totalChapters = chapters.size) to chapters
  }

  private suspend fun fetchXkcdChapter(chapter: ChapterItem): ChapterContent {
    val body = executeGetText(chapter.url, mapOf("Accept" to "application/json"), useCookie = false)
    val obj = lenientJson.parseToJsonElement(body).jsonObject
    val title = obj["safe_title"]?.jsonPrimitive?.contentOrNull ?: chapter.title
    val img = obj["img"]?.jsonPrimitive?.contentOrNull
    val alt = obj["alt"]?.jsonPrimitive?.contentOrNull
    val pages = if (img != null) listOf(ComicPage(index = 0, imageUrl = img, demoCaption = alt)) else emptyList()
    return ChapterContent(chapterTitle = "${chapter.title} · $title", comicPages = pages)
  }

  // endregion

  // region 通用 Legado 3.0 规则引擎（搜索 / 发现 / 详情 / 多页目录 / 多页正文 / 漫画多图）

  private suspend fun searchLegadoGeneric(
    source: LegadoBookSource,
    query: String,
    isBulk: Boolean = false,
    detectVerify: Boolean = !isBulk,
  ): List<BookItem> {
    val rawSearchUrl = source.searchUrl?.takeIf { it.isNotBlank() } ?: return emptyList()
    val rule = source.ruleSearch ?: return emptyList()
    val listRule = rule.bookList?.takeIf { it.isNotBlank() } ?: return emptyList()

    // ★ 关键防闪退：255+ 书源并发批量搜索/换源时绝对禁止启动无头 WebView（避免 Chromium 渲染进程爆内存闪退），
    // 仅在单源调试或非批量请求且书源显式要求 webView:true 时允许。
    val (responseBody, finalUrl) = executeLegadoRequest(
      rawUrl = rawSearchUrl,
      source = source,
      baseHeaders = parseHeaderMap(source.header),
      key = query,
      page = 1,
      allowWebView = !isBulk && rawSearchUrl.contains("webView", true),
      maxBytes = if (isBulk) MAX_BULK_SEARCH_BYTES else MAX_TEXT_BODY_BYTES,
      detectVerification = detectVerify,
      isBulk = isBulk,
    )

    val items = parseBookListResponse(
      body = responseBody,
      finalUrl = finalUrl,
      source = source,
      listRule = listRule,
      nameRule = rule.name,
      authorRule = rule.author,
      introRule = rule.intro,
      kindRule = rule.kind,
      lastChapterRule = rule.lastChapter,
      bookUrlRule = rule.bookUrl,
      coverUrlRule = rule.coverUrl,
      wordCountRule = rule.wordCount,
      categoryLabel = source.displayGroup,
      isBulk = isBulk,
    )
    if (items.isNotEmpty()) return items
    if (detectVerify) {
      detectVerificationReason(200, responseBody)?.let { reason ->
        throw SourceVerificationRequiredException(
          targetUrl = source.loginUrl?.takeIf { it.startsWith("http") } ?: finalUrl,
          sourceName = source.bookSourceName,
          statusCode = 200,
          message = reason,
        )
      }
    }

    // ★ 302 搜索直达详情页自动识别（笔趣阁/大量小说站精确命中书名时直接跳转详情页）
    val pattern = source.bookUrlPattern?.takeIf { it.isNotBlank() }
    val looksLikeDetail = (pattern != null && runCatching { Regex(pattern).containsMatchIn(finalUrl) }.getOrDefault(false)) ||
      (!finalUrl.contains("search", true) && !finalUrl.contains("query=", true) && source.ruleBookInfo != null)

    if (looksLikeDetail && !responseBody.trim().startsWith("{")) {
      val info = source.ruleBookInfo ?: return emptyList()
      val doc = parseCleanHtml(responseBody, finalUrl)
      val vars = mutableMapOf<String, String>()
      val name = SearchRelevance.sanitizeText(
        evalElementRuleWithJs(doc, info.name, source, finalUrl, responseBody, vars, singleValue = true),
      )
      if (name.isNotEmpty() && !SearchRelevance.isTemplatePlaceholder(name)) {
        val author = SearchRelevance.sanitizeAuthor(
          evalElementRuleWithJs(doc, info.author, source, finalUrl, responseBody, vars, singleValue = true),
        ).ifBlank { "未知作者" }
        val cover = resolveCleanImageUrl(
          finalUrl,
          evalElementRuleWithJs(doc, info.coverUrl, source, finalUrl, responseBody, vars, singleValue = true),
        )
        val intro = SearchRelevance.sanitizeRichText(
          evalElementRuleWithJs(doc, info.intro, source, finalUrl, responseBody, vars, preserveLineBreaks = true, singleValue = false, isBulk = isBulk),
        )
        return listOf(
          BookItem(
            id = "${source.bookSourceUrl}:$finalUrl:$name",
            title = name,
            author = author,
            mediaType = source.mediaType,
            status = SearchRelevance.sanitizeTag(
              evalElementRuleWithJs(doc, info.kind, source, finalUrl, responseBody, vars, singleValue = true),
            ).take(16).ifBlank { "连载中" },
            catalogCode = generateCatalogCode(source.mediaType, "$name|$finalUrl"),
            category = source.displayGroup,
            description = intro,
            coverUrl = cover,
            coverReferer = sanitizeReferer(source.bookSourceUrl),
            sourceId = source.bookSourceUrl,
            sourceName = source.bookSourceName,
            bookUrl = finalUrl,
            tocUrl = resolveUrl(
              finalUrl,
              evalElementRuleWithJs(doc, info.tocUrl, source, finalUrl, responseBody, vars, singleValue = true),
            ),
            latestChapter = SearchRelevance.sanitizeText(
              evalElementRuleWithJs(doc, info.lastChapter, source, finalUrl, responseBody, vars, singleValue = true),
            ),
          ),
        )
      }
    }
    return emptyList()
  }

  private fun parseBookListResponse(
    body: String,
    finalUrl: String,
    source: LegadoBookSource,
    listRule: String,
    nameRule: String?,
    authorRule: String?,
    introRule: String?,
    kindRule: String?,
    lastChapterRule: String?,
    bookUrlRule: String?,
    coverUrlRule: String?,
    wordCountRule: String?,
    categoryLabel: String,
    isBulk: Boolean = false,
  ): List<BookItem> {
    var effectiveListRule = listRule.trim()
    val reverseList = effectiveListRule.startsWith("-")
    if (reverseList || effectiveListRule.startsWith("+")) {
      effectiveListRule = effectiveListRule.substring(1).trim()
    }

    val listVars = mutableMapOf<String, String>()
    val parsedList = parseListByStages(
      initialBody = body,
      baseUrl = finalUrl,
      rawListRule = effectiveListRule,
      source = source,
      vars = listVars,
      book = null,
      isBulk = isBulk,
    )

    val parsed: List<BookItem> = when (parsedList) {
      is ParsedList.JsonNodes -> parsedList.nodes.take(28).mapNotNull { node ->
        val vars = LinkedHashMap(listVars)
        val name = SearchRelevance.sanitizeText(
          evalJsonRuleWithJs(node, nameRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
        )
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapNotNull null
        val rawBookUrl = evalJsonRuleWithJs(node, bookUrlRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk)
        val bookUrl = resolveUrl(finalUrl, rawBookUrl).ifBlank { finalUrl }
        val rawCover = evalJsonRuleWithJs(node, coverUrlRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk)
        val coverUrl = resolveCleanImageUrl(finalUrl, rawCover)
        val author = SearchRelevance.sanitizeAuthor(
          evalJsonRuleWithJs(node, authorRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
        ).ifBlank { "未知作者" }
        val bookId = "${source.bookSourceUrl}:$bookUrl:$name"
        if (vars.isNotEmpty()) LegadoJsRuntime.getBookVars(bookId).putAll(vars)
        BookItem(
          id = bookId,
          title = name,
          author = author,
          mediaType = source.mediaType,
          status = SearchRelevance.sanitizeTag(
            evalJsonRuleWithJs(node, kindRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
          ).take(24).ifBlank { "连载中" },
          catalogCode = generateCatalogCode(source.mediaType, "$name|$bookUrl"),
          category = categoryLabel,
          description = SearchRelevance.sanitizeRichText(
            evalJsonRuleWithJs(node, introRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
          ),
          coverUrl = coverUrl,
          coverReferer = sanitizeReferer(source.bookSourceUrl),
          sourceId = source.bookSourceUrl,
          sourceName = source.bookSourceName,
          bookUrl = bookUrl,
          latestChapter = SearchRelevance.sanitizeText(
            evalJsonRuleWithJs(node, lastChapterRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
          ),
          wordCount = SearchRelevance.sanitizeText(
            evalJsonRuleWithJs(node, wordCountRule, source, finalUrl, parsedList.rawSrc, vars, isBulk = isBulk),
          ),
        )
      }
      is ParsedList.HtmlElements -> parsedList.elements.take(28).mapNotNull { el ->
        val vars = LinkedHashMap(listVars)
        val rawName = evalElementRuleWithJs(el, nameRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk)
        val name = SearchRelevance.sanitizeText(rawName)
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapNotNull null
        val rawBookUrl = evalElementRuleWithJs(el, bookUrlRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk)
        val bookUrl = resolveUrl(finalUrl, rawBookUrl).ifBlank { finalUrl }
        val rawCover = evalElementRuleWithJs(el, coverUrlRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk)
        val coverUrl = resolveCleanImageUrl(finalUrl, rawCover)
        val author = SearchRelevance.sanitizeAuthor(
          evalElementRuleWithJs(el, authorRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk),
        ).ifBlank { "未知作者" }
        val bookId = "${source.bookSourceUrl}:$bookUrl:$name"
        if (vars.isNotEmpty()) LegadoJsRuntime.getBookVars(bookId).putAll(vars)
        BookItem(
          id = bookId,
          title = name,
          author = author,
          mediaType = source.mediaType,
          status = SearchRelevance.sanitizeTag(
            evalElementRuleWithJs(el, kindRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk),
          ).take(24).ifBlank { "连载中" },
          catalogCode = generateCatalogCode(source.mediaType, "$name|$bookUrl"),
          category = categoryLabel,
          description = SearchRelevance.sanitizeRichText(
            evalElementRuleWithJs(el, introRule, source, finalUrl, parsedList.rawSrc, vars, preserveLineBreaks = true, singleValue = false, isBulk = isBulk),
          ),
          coverUrl = coverUrl,
          coverReferer = sanitizeReferer(source.bookSourceUrl),
          sourceId = source.bookSourceUrl,
          sourceName = source.bookSourceName,
          bookUrl = bookUrl,
          latestChapter = SearchRelevance.sanitizeText(
            evalElementRuleWithJs(el, lastChapterRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk),
          ),
          wordCount = SearchRelevance.sanitizeText(
            evalElementRuleWithJs(el, wordCountRule, source, finalUrl, parsedList.rawSrc, vars, singleValue = true, isBulk = isBulk),
          ),
        )
      }
      is ParsedList.RegexMatches -> parsedList.matches.take(28).mapNotNull { m ->
        val name = SearchRelevance.sanitizeText(expandRegexGroups(nameRule, m))
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapNotNull null
        val bookUrl = resolveUrl(finalUrl, expandRegexGroups(bookUrlRule, m)).ifBlank { finalUrl }
        val coverUrl = resolveCleanImageUrl(finalUrl, expandRegexGroups(coverUrlRule, m))
        val author = SearchRelevance.sanitizeAuthor(expandRegexGroups(authorRule, m)).ifBlank { "未知作者" }
        BookItem(
          id = "${source.bookSourceUrl}:$bookUrl:$name",
          title = name,
          author = author,
          mediaType = source.mediaType,
          status = SearchRelevance.sanitizeTag(expandRegexGroups(kindRule, m)).take(24).ifBlank { "连载中" },
          catalogCode = generateCatalogCode(source.mediaType, "$name|$bookUrl"),
          category = categoryLabel,
          description = SearchRelevance.sanitizeRichText(expandRegexGroups(introRule, m)),
          coverUrl = coverUrl,
          coverReferer = sanitizeReferer(source.bookSourceUrl),
          sourceId = source.bookSourceUrl,
          sourceName = source.bookSourceName,
          bookUrl = bookUrl,
          latestChapter = SearchRelevance.sanitizeText(expandRegexGroups(lastChapterRule, m)),
          wordCount = SearchRelevance.sanitizeText(expandRegexGroups(wordCountRule, m)),
        )
      }
    }
    return if (reverseList) parsed.asReversed() else parsed
  }

  private suspend fun fetchLegadoDetailAndToc(
    book: BookItem,
    source: LegadoBookSource,
  ): Pair<BookItem, List<ChapterItem>> {
    val safeBaseRef = sanitizeReferer(source.bookSourceUrl)
    val headers = parseHeaderMap(source.header) + (if (safeBaseRef != null) mapOf("Referer" to safeBaseRef) else emptyMap())
    // 继承搜索阶段存入的跨阶段变量（@put / java.put / book.putVariable）
    val vars = LinkedHashMap(LegadoJsRuntime.getBookVars(book.id))
    var (detailBody, detailUrl) = fetchDetailWith404Fallback(
      rawBookUrl = book.bookUrl,
      source = source,
      headers = headers,
      vars = vars,
      book = book,
    )

    // 若检测到未渲染 Vue/SPA 占位（如 {{item.title}}），自动用无头 WebView 渲染
    if (looksLikeUnrenderedSpa(detailBody) && appContext != null) {
      WebViewFetcher.fetchRenderedHtml(appContext, detailUrl, headers)?.let { (rendered, rUrl) ->
        detailBody = rendered
        detailUrl = rUrl
      }
    }

    var updated = book
    var tocTargetUrl = book.tocUrl.ifBlank { detailUrl }

    val infoRule = source.ruleBookInfo
    if (infoRule != null) {
      // ★ 完整支持 ruleBookInfo.init（含 HTML→JSON 或 JSON→JSON/HTML 的多段 <js>/@js 转换以及 `:regex` AllInOne）
      var effectiveBody = detailBody
      val initRule = infoRule.init?.trim().orEmpty()
      var initRegexMatch: MatchResult? = null
      if (initRule.isNotEmpty()) {
        if (initRule.startsWith(":")) {
          initRegexMatch = runCatching { Regex(initRule.substring(1), setOf(RegexOption.DOT_MATCHES_ALL)).find(detailBody) }.getOrNull()
        } else {
          val initOut = evalUnifiedRule(
            initialValue = detailBody,
            rawRule = initRule,
            source = source,
            baseUrl = detailUrl,
            fullSrc = detailBody,
            vars = vars,
            book = updated,
            preserveLineBreaks = false,
            singleValue = false,
            returnRawContainer = true,
          )
          if (initOut.isNotBlank()) effectiveBody = initOut
        }
      }

      val evalInfoField: (String?, Boolean) -> String = { rule, keepLines ->
        if (rule.isNullOrBlank()) ""
        else if (initRegexMatch != null && rule.contains("$") && !rule.trim().startsWith("$.") && !rule.contains("<js>", true) && !rule.contains("@js:", true)) {
          expandRegexGroups(rule, initRegexMatch)
        } else {
          evalUnifiedRule(
            initialValue = effectiveBody,
            rawRule = rule,
            source = source,
            baseUrl = detailUrl,
            fullSrc = detailBody,
            vars = vars,
            book = updated,
            preserveLineBreaks = keepLines,
            singleValue = !keepLines,
          )
        }
      }

      val n = SearchRelevance.sanitizeText(evalInfoField(infoRule.name, false))
      val a = SearchRelevance.sanitizeAuthor(evalInfoField(infoRule.author, false))
      val intro = SearchRelevance.sanitizeRichText(evalInfoField(infoRule.intro, true), preserveLineBreaks = true)
      val cover = resolveCleanImageUrl(detailUrl, evalInfoField(infoRule.coverUrl, false))
      val kind = SearchRelevance.sanitizeTag(evalInfoField(infoRule.kind, false))
      val wc = SearchRelevance.sanitizeText(evalInfoField(infoRule.wordCount, false))
      val lastCh = SearchRelevance.sanitizeText(evalInfoField(infoRule.lastChapter, false))
      updated = updated.copy(
        title = n.takeIf { it.isNotBlank() && !SearchRelevance.isTemplatePlaceholder(it) } ?: updated.title,
        author = a.takeIf { it.isNotBlank() } ?: updated.author,
        description = intro.ifBlank { SearchRelevance.sanitizeRichText(updated.description) },
        coverUrl = cover ?: updated.coverUrl,
        status = kind.take(24).ifBlank { updated.status },
        wordCount = wc.ifBlank { updated.wordCount },
        latestChapter = lastCh.ifBlank { updated.latestChapter },
      )
      val rawToc = evalInfoField(infoRule.tocUrl, false).trim()
      val toc = if (rawToc.startsWith("data:", true)) rawToc else resolveUrl(detailUrl, rawToc)
      if (toc.isNotBlank()) {
        updated = updated.copy(tocUrl = toc)
        tocTargetUrl = toc
      }
      if (vars.isNotEmpty()) LegadoJsRuntime.getBookVars(book.id).putAll(vars)
    } else if (updated.description.contains("<")) {
      updated = updated.copy(description = SearchRelevance.sanitizeRichText(updated.description))
    }

    val tocRule = source.ruleToc
    val allChapters = mutableListOf<ChapterItem>()
    val visitedTocUrls = LinkedHashSet<String>()
    var nextUrl: String? = tocTargetUrl
    var pageCount = 0
    var reverseOrder = false

    val rawListRule = tocRule?.chapterList?.trim().orEmpty()
    if (rawListRule.startsWith("-")) reverseOrder = true
    val cleanListRule = rawListRule.removePrefix("-").removePrefix("+").trim()

    while (!nextUrl.isNullOrBlank() && pageCount < MAX_TOC_PAGES && visitedTocUrls.add(nextUrl)) {
      var (tocBody, resolvedTocUrl) = when {
        nextUrl.startsWith("data:", true) -> decodeDataUri(nextUrl) to detailUrl
        pageCount == 0 && nextUrl == detailUrl -> detailBody to detailUrl
        else -> {
          try {
            val safeDetailRef = sanitizeReferer(detailUrl)
            val tocHeaders = if (safeDetailRef != null) headers + ("Referer" to safeDetailRef) else headers
            executeLegadoRequest(
              rawUrl = nextUrl,
              source = source,
              baseHeaders = tocHeaders,
              allowWebView = true,
              detectVerification = true,
              vars = vars,
              book = updated,
            )
          } catch (ve: SourceVerificationRequiredException) {
            throw ve
          } catch (t: Throwable) {
            // 若独立 tocUrl 返回 HTTP 404 或失败，而详情页已成功 200 OK，则自动回退在详情页内解析目录
            if (pageCount == 0 && detailBody.isNotBlank()) {
              detailBody to detailUrl
            } else {
              throw t
            }
          }
        }
      }

      if (pageCount == 0 && looksLikeUnrenderedSpa(tocBody) && appContext != null) {
        WebViewFetcher.fetchRenderedHtml(appContext, resolvedTocUrl, headers)?.let { (rendered, rUrl) ->
          tocBody = rendered
          resolvedTocUrl = rUrl
        }
      }

      // 支持 ruleToc.preUpdateJs
      if (!tocRule?.preUpdateJs.isNullOrBlank()) {
        val pre = LegadoJsRuntime.eval(
          script = tocRule.preUpdateJs,
          source = source,
          result = tocBody,
          baseUrl = resolvedTocUrl,
          src = tocBody,
          vars = vars,
          book = updated,
          host = createHostBridge(source, book = updated, vars = vars),
        )
        if (pre.isNotBlank()) tocBody = pre
      }

      val pageChapters = if (tocRule != null && cleanListRule.isNotEmpty()) {
        parseTocSinglePage(tocBody, resolvedTocUrl, source, cleanListRule, tocRule.chapterName, tocRule.chapterUrl, vars, updated)
      } else emptyList()

      allChapters += pageChapters

      // 若首页按规则返回 0 章，先尝试 WebView 渲染再试一次，最后尝试安全启发式目录提取
      if (pageCount == 0 && allChapters.isEmpty()) {
        if (!tocBody.trim().startsWith("{") && !tocBody.trim().startsWith("[")) {
          if (appContext != null && !looksLikeUnrenderedSpa(tocBody)) {
            if (tocBody.contains("__NEXT_DATA__") || tocBody.contains("__NUXT__") || tocBody.contains("vue") || tocBody.contains("axios")) {
              WebViewFetcher.fetchRenderedHtml(appContext, resolvedTocUrl, headers)?.let { (rendered, rUrl) ->
                if (tocRule != null && cleanListRule.isNotEmpty()) {
                  allChapters += parseTocSinglePage(rendered, rUrl, source, cleanListRule, tocRule.chapterName, tocRule.chapterUrl, vars, updated)
                }
                if (allChapters.isEmpty()) {
                  allChapters += heuristicExtractChapters(rendered, rUrl, source.mediaType == MediaType.COMIC)
                }
              }
            }
          }
          if (allChapters.isEmpty()) {
            allChapters += heuristicExtractChapters(tocBody, resolvedTocUrl, source.mediaType == MediaType.COMIC)
          }
          if (allChapters.isEmpty()) {
            detectVerificationReason(200, tocBody)?.let { reason ->
              throw SourceVerificationRequiredException(
                targetUrl = source.loginUrl?.takeIf { it.startsWith("http") } ?: resolvedTocUrl,
                sourceName = source.bookSourceName,
                statusCode = 200,
                message = reason,
              )
            }
          }
        }
        break
      }

      // 分页目录 nextTocUrl（支持链式 JS 与 JSON/HTML）
      val nextRule = tocRule?.nextTocUrl?.takeIf { it.isNotBlank() }
      nextUrl = if (nextRule != null) {
        val rawNext = evalUnifiedRule(
          initialValue = tocBody,
          rawRule = nextRule,
          source = source,
          baseUrl = resolvedTocUrl,
          fullSrc = tocBody,
          vars = vars,
          book = updated,
          singleValue = true,
        )
        // 若 nextTocUrl 返回数组或换行多页 URL，取下一条未访问 URL
        val candidates = rawNext.trim().let { r ->
          if (r.startsWith("[")) {
            runCatching { lenientJson.parseToJsonElement(r).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }
              .getOrDefault(listOf(r))
          } else r.split(Regex("\\r?\\n")).map { it.trim() }
        }.map { resolveUrl(resolvedTocUrl, it) }.filter { it.isNotBlank() && it != resolvedTocUrl && it !in visitedTocUrls }
        candidates.firstOrNull()
      } else null
      pageCount++
    }

    if (vars.isNotEmpty()) LegadoJsRuntime.getBookVars(book.id).putAll(vars)

    // 去重并重排序号
    val deduped = allChapters
      .distinctBy { if (it.url.isNotBlank()) it.url else "${it.index}:${it.title}" }
      .let { if (reverseOrder) it.asReversed() else it }
      .mapIndexed { idx, ch ->
        val formattedTitle = if (!tocRule?.formatJs.isNullOrBlank()) {
          LegadoJsRuntime.eval(
            script = tocRule.formatJs,
            source = source,
            result = ch.title,
            baseUrl = detailUrl,
            vars = vars,
            book = updated,
            chapter = ch,
            host = createHostBridge(source, book = updated, chapter = ch, vars = vars),
          ).ifBlank { ch.title }
        } else ch.title
        ch.copy(index = idx, title = formattedTitle)
      }

    return updated.copy(
      title = SearchRelevance.sanitizeText(updated.title).ifBlank { book.title },
      status = SearchRelevance.sanitizeTag(updated.status).ifBlank { "连载中" },
      description = SearchRelevance.sanitizeRichText(updated.description),
      totalChapters = deduped.size,
      latestChapter = deduped.lastOrNull()?.title ?: updated.latestChapter,
    ) to deduped
  }

  private fun decodeDataUri(uri: String): String {
    val comma = uri.indexOf(',')
    if (comma < 0) return ""
    val meta = uri.substring(0, comma)
    val data = uri.substring(comma + 1)
    return if (meta.contains(";base64", ignoreCase = true)) {
      runCatching { String(java.util.Base64.getMimeDecoder().decode(data.trim()), Charsets.UTF_8) }.getOrDefault("")
    } else {
      runCatching { java.net.URLDecoder.decode(data, "UTF-8") }.getOrDefault(data)
    }
  }

  /**
   * 详情页 HTTP 404 自动恢复：
   * 依次尝试 (1) 原始 URL；(2) 用书源主域替换搜索 API 子域；(3) 切换末尾斜杠 `/`；(4) `m.` ↔ `www.` 互换。
   */
  private suspend fun fetchDetailWith404Fallback(
    rawBookUrl: String,
    source: LegadoBookSource,
    headers: Map<String, String>,
    vars: MutableMap<String, String> = mutableMapOf(),
    book: BookItem? = null,
  ): Pair<String, String> {
    if (rawBookUrl.startsWith("data:", true)) {
      return decodeDataUri(rawBookUrl) to source.bookSourceUrl
    }
    return try {
      executeLegadoRequest(
        rawUrl = rawBookUrl,
        source = source,
        baseHeaders = headers,
        allowWebView = true,
        detectVerification = true,
        vars = vars,
        book = book,
      )
    } catch (ve: SourceVerificationRequiredException) {
      throw ve
    } catch (firstErr: Throwable) {
      val msg = firstErr.message.orEmpty()
      if (!msg.startsWith("HTTP 404")) throw firstErr

      val (urlOnly, optSuffix) = splitLegadoUrlOption(rawBookUrl.trim())
      val candidates = build404FallbackUrls(urlOnly, source.bookSourceUrl)
      for (cand in candidates.take(3)) {
        try {
          return executeLegadoRequest(
            rawUrl = cand + optSuffix,
            source = source,
            baseHeaders = headers,
            allowWebView = false,
            detectVerification = true,
            vars = vars,
            book = book,
          )
        } catch (ve: SourceVerificationRequiredException) {
          throw ve
        } catch (_: Throwable) {
          // 继续尝试下一个候选 URL
        }
      }
      val displayUrl = urlOnly.take(96)
      throw IllegalStateException("HTTP 404 · $displayUrl")
    }
  }

  internal fun build404FallbackUrls(bookUrl: String, sourceBaseUrl: String): List<String> {
    val result = LinkedHashSet<String>()
    val bUri = runCatching { URI(bookUrl) }.getOrNull() ?: return emptyList()
    val sUri = runCatching { URI(splitLegadoUrlOption(sourceBaseUrl.trim()).first.substringBefore('#')) }.getOrNull()
    val path = bUri.rawPath.orEmpty()
    val query = bUri.rawQuery?.let { "?$it" }.orEmpty()

    // 1. 搜索 API 子域与书源主域不一致时，改用书源主域拼接相同路径
    if (sUri != null && !sUri.host.isNullOrBlank() && !bUri.host.isNullOrBlank() &&
      !sUri.host.equals(bUri.host, ignoreCase = true)
    ) {
      val port = if (sUri.port > 0) ":${sUri.port}" else ""
      result += "${sUri.scheme ?: "https"}://${sUri.host}$port$path$query"
    }

    // 2. 切换末尾斜杠
    if (path.isNotEmpty() && path != "/") {
      val toggled = if (path.endsWith("/")) path.dropLast(1) else "$path/"
      val port = if (bUri.port > 0) ":${bUri.port}" else ""
      result += "${bUri.scheme ?: "https"}://${bUri.host}$port$toggled$query"
    }

    // 3. m. <-> www. 域名互换
    val host = bUri.host.orEmpty()
    val swappedHost = when {
      host.startsWith("m.", ignoreCase = true) -> "www." + host.substring(2)
      host.startsWith("www.", ignoreCase = true) -> "m." + host.substring(4)
      else -> null
    }
    if (swappedHost != null) {
      val port = if (bUri.port > 0) ":${bUri.port}" else ""
      result += "${bUri.scheme ?: "https"}://$swappedHost$port$path$query"
    }

    result.remove(bookUrl)
    return result.toList()
  }

  internal fun parseTocSinglePage(
    tocBody: String,
    resolvedTocUrl: String,
    source: LegadoBookSource,
    cleanListRule: String,
    nameRule: String?,
    urlRule: String?,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
  ): List<ChapterItem> {
    val isComic = source.mediaType == MediaType.COMIC
    val parsedList = parseListByStages(
      initialBody = tocBody,
      baseUrl = resolvedTocUrl,
      rawListRule = cleanListRule,
      source = source,
      vars = vars,
      book = book,
      isBulk = false,
    )

    return when (parsedList) {
      is ParsedList.JsonNodes -> parsedList.nodes.mapIndexedNotNull { idx, node ->
        val name = SearchRelevance.sanitizeText(
          evalJsonRuleWithJs(node, nameRule?.ifBlank { null } ?: "$.name||$.title||$.chapterName||$.text", source, resolvedTocUrl, parsedList.rawSrc, vars, book = book),
        )
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapIndexedNotNull null
        val rawUrl = evalJsonRuleWithJs(node, urlRule?.ifBlank { null } ?: "$.url||$.href||$.link", source, resolvedTocUrl, parsedList.rawSrc, vars, book = book)
        val url = if (rawUrl.startsWith("data:", true)) rawUrl else resolveUrl(resolvedTocUrl, rawUrl)
        ChapterItem(index = idx, title = name, url = url, isComic = isComic)
      }
      is ParsedList.HtmlElements -> parsedList.elements.mapIndexedNotNull { idx, el ->
        val name = SearchRelevance.sanitizeText(
          evalElementRuleWithJs(el, nameRule?.ifBlank { null } ?: "text", source, resolvedTocUrl, parsedList.rawSrc, vars, book = book, singleValue = true),
        )
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapIndexedNotNull null
        val rawUrl = evalElementRuleWithJs(el, urlRule?.ifBlank { null } ?: "href", source, resolvedTocUrl, parsedList.rawSrc, vars, book = book, singleValue = true)
        val url = if (rawUrl.startsWith("data:", true)) rawUrl else resolveUrl(resolvedTocUrl, rawUrl)
        ChapterItem(index = idx, title = name, url = url, isComic = isComic)
      }
      is ParsedList.RegexMatches -> parsedList.matches.mapIndexedNotNull { idx, m ->
        val name = SearchRelevance.sanitizeText(expandRegexGroups(nameRule?.ifBlank { null } ?: "$2", m))
        if (name.isEmpty() || SearchRelevance.isTemplatePlaceholder(name)) return@mapIndexedNotNull null
        val rawUrl = expandRegexGroups(urlRule?.ifBlank { null } ?: "$1", m)
        val url = if (rawUrl.startsWith("data:", true)) rawUrl else resolveUrl(resolvedTocUrl, rawUrl)
        ChapterItem(index = idx, title = name, url = url, isComic = isComic)
      }
    }
  }

  /**
   * 启发式目录兜底：当第三方书源因轻微改版导致 ruleToc 返回 0 章时，尝试识别常见目录容器中的章节链接。
   */
  private fun heuristicExtractChapters(html: String, baseUrl: String, isComic: Boolean): List<ChapterItem> {
    val doc = parseCleanHtml(html, baseUrl)
    val candidates = listOf(
      "#list dl dd a",
      "#chapterlist a",
      "#chapter-list a",
      ".chapter-list a",
      ".chapters a",
      ".catalog-list a",
      ".listmain dd a",
      ".episode-list a",
      "ul.chapter a",
      "ul#detail-list-select li a",
      "dl dd a",
    )
    for (sel in candidates) {
      val links = doc.select(sel).mapNotNull { a ->
        val text = SearchRelevance.sanitizeText(a.text())
        val href = resolveUrl(baseUrl, a.attr("href"))
        if (text.length in 1..60 && href.startsWith("http") && !href.endsWith("#") && !href.contains("javascript:")) {
          text to href
        } else null
      }.distinctBy { it.second }
      if (links.size >= 3) {
        val hintMatches = links.count { chapterTitleHintRegex.containsMatchIn(it.first) }
        if (hintMatches >= 2 || links.size >= 6) {
          return links.mapIndexed { idx, (t, u) -> ChapterItem(idx, t, u, isComic = isComic) }
        }
      }
    }
    return emptyList()
  }

  private suspend fun fetchLegadoChapterContent(
    book: BookItem,
    chapter: ChapterItem,
    source: LegadoBookSource,
  ): ChapterContent {
    val safeChapterRef = sanitizeReferer(book.bookUrl.ifBlank { source.bookSourceUrl })
    val headers = parseHeaderMap(source.header) + (if (safeChapterRef != null) mapOf("Referer" to safeChapterRef) else emptyMap())
    val ruleObj = source.ruleContent
    val contentRule = ruleObj?.content?.takeIf { it.isNotBlank() }
      ?: return ChapterContent(chapterTitle = chapter.title)
    val vars = LinkedHashMap(LegadoJsRuntime.getBookVars(book.id))

    val visited = LinkedHashSet<String>()
    var nextUrl: String? = chapter.url.ifBlank { book.bookUrl }
    var page = 0

    if (source.mediaType == MediaType.COMIC) {
      val allImages = mutableListOf<String>()
      while (!nextUrl.isNullOrBlank() && page < MAX_CONTENT_PAGES && visited.add(nextUrl)) {
        var (body, finalUrl) = if (nextUrl.startsWith("data:", true)) {
          decodeDataUri(nextUrl) to book.bookUrl
        } else {
          executeLegadoRequest(
            rawUrl = nextUrl,
            source = source,
            baseHeaders = headers,
            allowWebView = true,
            webJs = ruleObj.webJs,
            detectVerification = true,
            vars = vars,
            book = book,
            chapter = chapter,
          )
        }
        var imgs = extractComicImages(body, finalUrl, contentRule, source, vars, book, chapter)
        if (imgs.isEmpty() && appContext != null) {
          WebViewFetcher.fetchRenderedHtml(appContext, finalUrl, headers, ruleObj.webJs)?.let { (rendered, rUrl) ->
            body = rendered
            finalUrl = rUrl
            imgs = extractComicImages(rendered, rUrl, contentRule, source, vars, book, chapter)
          }
        }
        allImages += imgs
        nextUrl = extractNextUrl(body, finalUrl, ruleObj.nextContentUrl, source, vars, book, chapter)
        page++
      }
      val pages = allImages.distinct().mapIndexed { idx, rawImgUrl ->
        val (cleanImg, opt) = splitLegadoUrlOption(rawImgUrl)
        val refFromOpt = if (opt.isNotEmpty()) {
          parseLegadoUrlOptionJson(opt.removePrefix(","))?.get("headers")
            ?.let { extractOptionHeaders(it).entries.firstOrNull { e -> e.key.equals("Referer", true) }?.value }
        } else null
        ComicPage(index = idx, imageUrl = cleanImg, referer = sanitizeReferer(refFromOpt ?: chapter.url.ifBlank { source.bookSourceUrl }))
      }
      return ChapterContent(chapterTitle = chapter.title, comicPages = pages)
    }

    val allParagraphs = mutableListOf<String>()
    while (!nextUrl.isNullOrBlank() && page < MAX_CONTENT_PAGES && visited.add(nextUrl)) {
      var (body, finalUrl) = if (nextUrl.startsWith("data:", true)) {
        decodeDataUri(nextUrl) to book.bookUrl
      } else {
        executeLegadoRequest(
          rawUrl = nextUrl,
          source = source,
          baseHeaders = headers,
          allowWebView = true,
          webJs = ruleObj.webJs,
          detectVerification = true,
          vars = vars,
          book = book,
          chapter = chapter,
        )
      }
      if (looksLikeUnrenderedSpa(body) && appContext != null) {
        WebViewFetcher.fetchRenderedHtml(appContext, finalUrl, headers, ruleObj.webJs)?.let { (rendered, rUrl) ->
          body = rendered
          finalUrl = rUrl
        }
      }
      val trimmed = body.trim()
      var rawText = evalUnifiedRule(
        initialValue = body,
        rawRule = contentRule,
        source = source,
        baseUrl = finalUrl,
        fullSrc = body,
        vars = vars,
        book = book,
        chapter = chapter,
        preserveLineBreaks = true,
        singleValue = false,
      )

      // 启发式正文兜底
      if (rawText.isBlank() && !trimmed.startsWith("{") && !trimmed.startsWith("[")) {
        rawText = heuristicExtractNovelContent(body, finalUrl)
      }

      val richCleaned = SearchRelevance.sanitizeRichText(rawText, preserveLineBreaks = true)
      val cleaned = applyMultiLineRegex(richCleaned, ruleObj.replaceRegex)
      val paras = cleaned
        .replace("\u00A0", " ")
        .replace("\u3000", " ")
        .split(Regex("\\r?\\n"))
        .map { SearchRelevance.sanitizeText(it) }
        .filter { it.isNotEmpty() }
      allParagraphs += paras

      nextUrl = extractNextUrl(body, finalUrl, ruleObj.nextContentUrl, source, vars, book, chapter)
      page++
    }
    return ChapterContent(chapterTitle = chapter.title, paragraphs = allParagraphs)
  }

  private fun heuristicExtractNovelContent(html: String, baseUrl: String): String {
    val doc = parseCleanHtml(html, baseUrl)
    val selectors = listOf("#content", "#chaptercontent", "#BookText", ".read-content", ".chapter-content", "#txt", "article")
    for (sel in selectors) {
      val el = doc.selectFirst(sel) ?: continue
      val text = extractAttr(listOf(el), "html", baseUrl, preserveLineBreaks = true)
      if (text.trim().length > 80) return text
    }
    return ""
  }

  private fun extractNextUrl(
    body: String,
    finalUrl: String,
    nextRule: String?,
    source: LegadoBookSource,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
  ): String? {
    if (nextRule.isNullOrBlank()) return null
    val raw = evalUnifiedRule(
      initialValue = body,
      rawRule = nextRule,
      source = source,
      baseUrl = finalUrl,
      fullSrc = body,
      vars = vars,
      book = book,
      chapter = chapter,
      singleValue = true,
    )
    return resolveUrl(finalUrl, raw).takeIf { it.startsWith("http") && it != finalUrl }
  }

  private fun extractComicImages(
    body: String,
    baseUrl: String,
    rule: String,
    source: LegadoBookSource,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
  ): List<String> {
    // 若规则带多段 @js: / <js>，完整执行管线（很多漫画源用 JS 解密图片列表并返回 <img src="..."> 或 JSON 数组）
    val stages = splitRuleStages(rule.trim())
    if (stages.any { it is RuleStage.Js }) {
      val piped = evalUnifiedRule(
        initialValue = body,
        rawRule = rule,
        source = source,
        baseUrl = baseUrl,
        fullSrc = body,
        vars = vars,
        book = book,
        chapter = chapter,
        preserveLineBreaks = true,
        singleValue = false,
        returnRawContainer = true,
      )
      if (piped.isNotBlank()) {
        val fromJs = extractImageUrlsFromTextOrHtml(piped, baseUrl)
        if (fromJs.isNotEmpty()) return fromJs
      }
    }
    val baseRule = (stages.firstOrNull() as? RuleStage.Rule)?.expr.orEmpty()

    val trimmed = body.trim()
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
      val root = runCatching { lenientJson.parseToJsonElement(trimmed) }.getOrNull()
      if (root != null) {
        val list = evalJsonList(root, baseRule.ifBlank { rule })
        val urls = list.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let { u -> resolveUrl(baseUrl, u) } }
          .filter { isValidImageUrl(it) }
        if (urls.isNotEmpty()) return urls.distinct()
      }
    }

    val doc = parseCleanHtml(body, baseUrl)
    val candidates = mutableListOf<String>()
    val imgAttrs = listOf("data-original", "data-src", "data-lazy-src", "data-echo", "data-url", "v-lazy", "src")
    for (alt in baseRule.ifBlank { rule }.split("||")) {
      val part = alt.trim().removePrefix("@css:")
      if (part.startsWith("@XPath:", true) || part.startsWith("//")) {
        val xp = part.removePrefix("@XPath:").removePrefix("@xpath:").trim()
        val found = runCatching {
          JXDocument.create(doc).selN(xp).mapNotNull { node ->
            val str = if (node.isElement) {
              imgAttrs.firstNotNullOfOrNull { a -> node.asElement().attr(a).takeIf { it.isNotBlank() } }
            } else node.asString()
            str?.let { resolveUrl(baseUrl, it) }?.takeIf { isValidImageUrl(it) }
          }
        }.getOrDefault(emptyList())
        if (found.isNotEmpty()) {
          candidates += found
          break
        }
        continue
      }
      val atIdx = part.lastIndexOf('@')
      val selector = if (atIdx > 0) part.substring(0, atIdx) else part
      val attr = if (atIdx > 0) part.substring(atIdx + 1) else "src"
      val nodes = selectElements(doc, selector)
      val found = if (attr.equals("html", true) || attr.equals("all", true)) {
        nodes.flatMap { it.select("img") }.mapNotNull { img ->
          imgAttrs.firstNotNullOfOrNull { a -> img.attr(a).takeIf { it.isNotBlank() } }
        }
      } else {
        nodes.mapNotNull { el ->
          el.attr(attr).takeIf { it.isNotBlank() }
            ?: if (el.tagName().equals("img", true)) imgAttrs.firstNotNullOfOrNull { a -> el.attr(a).takeIf { it.isNotBlank() } } else null
        }
      }
      val resolved = found.map { resolveUrl(baseUrl, it) }.filter { isValidImageUrl(it) }
      if (resolved.isNotEmpty()) {
        candidates += resolved
        break
      }
    }

    // 兜底：从正文 img 或内联 script 中提取高置信度漫画图
    if (candidates.isEmpty()) {
      doc.select("img").forEach { img ->
        val src = imgAttrs.firstNotNullOfOrNull { a -> img.attr(a).takeIf { it.isNotBlank() } }
          ?.let { resolveUrl(baseUrl, it) }
        if (src != null && isValidImageUrl(src) && !looksLikeUiAsset(src)) {
          candidates += src
        }
      }
    }
    return candidates.distinct()
  }

  private fun extractImageUrlsFromTextOrHtml(text: String, baseUrl: String): List<String> {
    if (text.contains("<img", true)) {
      val doc = Jsoup.parse(text, baseUrl)
      val imgs = doc.select("img").mapNotNull { img ->
        listOf("data-original", "data-src", "src").firstNotNullOfOrNull { a -> img.attr(a).takeIf { it.isNotBlank() } }
          ?.let { resolveUrl(baseUrl, it) }
      }.filter { isValidImageUrl(it) }
      if (imgs.isNotEmpty()) return imgs.distinct()
    }
    return Regex("https?://[^\\s\"'<>]+?\\.(?:jpg|jpeg|png|webp|gif|avif)(?:\\?[^\\s\"'<>]*)?", RegexOption.IGNORE_CASE)
      .findAll(text)
      .map { it.value }
      .distinct()
      .toList()
  }

  private fun resolveCleanImageUrl(baseUrl: String, raw: String): String? {
    val resolved = resolveUrl(baseUrl, raw)
    if (resolved.isBlank()) return null
    val clean = splitLegadoUrlOption(resolved).first
    return clean.takeIf { isValidImageUrl(it) }
  }

  private fun isValidImageUrl(url: String): Boolean {
    if (url.isBlank()) return false
    if (!url.startsWith("http://") && !url.startsWith("https://")) return false
    if (url.contains("{{") || url.contains("}}")) return false
    return true
  }

  private fun looksLikeUiAsset(url: String): Boolean {
    val l = url.lowercase()
    return l.contains("/logo") || l.contains("favicon") || l.contains("avatar") ||
      l.contains("icon") || l.contains("loading.gif") || l.contains("qrcode") || l.endsWith(".svg")
  }

  private fun looksLikeUnrenderedSpa(html: String): Boolean {
    if (html.isBlank()) return false
    val trimmed = html.trim()
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) return false
    return html.contains("{{item.") || html.contains("{{ item.") ||
      html.contains("{{comic.") || html.contains("{{book.") ||
      (html.length < 1800 && (html.contains("id=\"app\"") || html.contains("id=\"root\"")))
  }

  private fun parseCleanHtml(html: String, baseUrl: String): Document {
    val doc = Jsoup.parse(html, baseUrl)
    // 仅移除未渲染前端模板与样式节点，保留 <script>/<noscript> 以便书源提取内联 JSON 或懒加载图片
    doc.select("template, style").remove()
    return doc
  }

  // endregion

  // region 规则求值核心（支持多段 <js>/@js 链式管线、:regex AllInOne、XPath、{{...}} 模板插值、@put/@get、CSS/Legado 简写、增强 JSONPath）

  internal sealed interface RuleStage {
    data class Rule(val expr: String) : RuleStage
    data class Js(val code: String) : RuleStage
  }

  private sealed interface ParsedList {
    data class JsonNodes(val nodes: List<JsonElement>, val rawSrc: String) : ParsedList
    data class HtmlElements(val elements: List<Element>, val rawSrc: String) : ParsedList
    data class RegexMatches(val matches: List<MatchResult>) : ParsedList
  }

  /**
   * 将任意 Legado 规则按从左到右的顺序拆分为 `Rule` / `Js` 链式阶段。
   * 关键修复：不再丢弃 `</js>` 之后紧接的 JSONPath / CSS / 正则 / 第二个 `<js>` 规则！
   */
  internal fun splitRuleStages(raw: String): List<RuleStage> {
    val text = raw.trim()
    if (text.isEmpty()) return emptyList()
    val stages = mutableListOf<RuleStage>()
    var cursor = 0
    val lower = text.lowercase()

    while (cursor < text.length) {
      val openJs = lower.indexOf("<js>", cursor)
      val atJs = lower.indexOf("@js:", cursor)

      val nextIsTag = openJs >= 0 && (atJs < 0 || openJs <= atJs)
      val nextIsAt = atJs >= 0 && !nextIsTag

      if (nextIsTag) {
        val before = text.substring(cursor, openJs).trim()
        if (before.isNotEmpty()) stages += RuleStage.Rule(before)
        val closeJs = lower.indexOf("</js>", openJs + 4)
        if (closeJs >= 0) {
          val code = text.substring(openJs + 4, closeJs).trim()
          if (code.isNotEmpty()) stages += RuleStage.Js(code)
          cursor = closeJs + 5
        } else {
          val code = text.substring(openJs + 4).trim()
          if (code.isNotEmpty()) stages += RuleStage.Js(code)
          cursor = text.length
        }
      } else if (nextIsAt) {
        val before = text.substring(cursor, atJs).trim()
        if (before.isNotEmpty()) stages += RuleStage.Rule(before)
        val code = text.substring(atJs + 4).trim()
        if (code.isNotEmpty()) stages += RuleStage.Js(code)
        cursor = text.length
      } else {
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) stages += RuleStage.Rule(tail)
        break
      }
    }
    return stages
  }

  /** 展开 Legado `:regex` AllInOne 列表项中的 `$0`..`$9` 分组引用，并支持末尾 `##regex##rep(###)` */
  internal fun expandRegexGroups(rule: String?, match: MatchResult): String {
    if (rule.isNullOrBlank()) return ""
    val (body, regexSuffix) = splitRegexSuffix(rule.trim())
    val expanded = regexGroupRef.replace(body) { ref ->
      val idx = (ref.groupValues[1].ifEmpty { ref.groupValues[2] }).toIntOrNull() ?: return@replace ref.value
      match.groupValues.getOrNull(idx).orEmpty()
    }
    return applyRegexRule(expanded, regexSuffix).trim()
  }

  private fun looksLikeJson(text: String): Boolean {
    val t = text.trimStart()
    return t.startsWith("{") || t.startsWith("[")
  }

  private fun isExplicitJsonRule(expr: String): Boolean {
    val t = expr.trimStart()
    return t.startsWith("@json:", true) || t.startsWith("$.") || t.startsWith("$[") || t == "$"
  }

  private fun isExplicitHtmlRule(expr: String): Boolean {
    val t = expr.trimStart()
    return t.startsWith("@css:", true) ||
      t.startsWith("@XPath:", true) ||
      t.startsWith("//") ||
      t.startsWith("./") ||
      t.startsWith("@@")
  }

  private fun parseJsonRelaxed(text: String): JsonElement? {
    val trimmed = text.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
    runCatching { strictJson.parseToJsonElement(trimmed) }.getOrNull()?.let { return it }
    val normalized = LegadoJsRuntime.jsObjectLiteralToJson(trimmed)
    if (normalized != null) {
      runCatching { strictJson.parseToJsonElement(normalized) }.getOrNull()?.let { return it }
    }
    return runCatching { lenientJson.parseToJsonElement(trimmed) }.getOrNull()
  }

  private fun <T> interleaveLists(lists: List<List<T>>): List<T> {
    if (lists.isEmpty()) return emptyList()
    if (lists.size == 1) return lists.first()
    val max = lists.maxOfOrNull { it.size } ?: 0
    val out = ArrayList<T>(lists.sumOf { it.size })
    for (i in 0 until max) {
      for (l in lists) {
        if (i < l.size) out += l[i]
      }
    }
    return out
  }

  /** 按顶层分隔符切分规则，自动忽略 `[...]`、`(...)`、`{...}` 与引号内部字符 */
  private fun splitTopLevel(input: String, delimiter: String): List<String> {
    if (!input.contains(delimiter)) return listOf(input)
    val out = mutableListOf<String>()
    var bracketDepth = 0
    var parenDepth = 0
    var braceDepth = 0
    var quote: Char? = null
    var start = 0
    var i = 0
    val dLen = delimiter.length
    while (i < input.length) {
      val c = input[i]
      if (quote != null) {
        if (c == '\\' && i + 1 < input.length) {
          i += 2
          continue
        }
        if (c == quote) quote = null
        i++
        continue
      }
      when (c) {
        '\'', '"' -> quote = c
        '[' -> bracketDepth++
        ']' -> if (bracketDepth > 0) bracketDepth--
        '(' -> parenDepth++
        ')' -> if (parenDepth > 0) parenDepth--
        '{' -> braceDepth++
        '}' -> if (braceDepth > 0) braceDepth--
        else -> {
          if (bracketDepth == 0 && parenDepth == 0 && braceDepth == 0 &&
            input.regionMatches(i, delimiter, 0, dLen)
          ) {
            out += input.substring(start, i)
            i += dLen
            start = i
            continue
          }
        }
      }
      i++
    }
    out += input.substring(start)
    return out
  }

  /**
   * 统一多段规则求值器：
   * 按顺序流式执行所有 `Rule` 与 `Js` 阶段；每阶段根据当前数据形态自动切换 JSONPath / HTML / XPath / 正则，
   * 支持 `HTML -> <js> -> JSON -> $.path` 及 `JSON -> <js> -> HTML -> a@href` 等任意跨格式串联。
   */
  internal fun evalUnifiedRule(
    initialValue: String,
    rawRule: String?,
    source: LegadoBookSource,
    baseUrl: String,
    fullSrc: String,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    preserveLineBreaks: Boolean = false,
    singleValue: Boolean = false,
    isBulk: Boolean = false,
    returnRawContainer: Boolean = false,
  ): String {
    if (rawRule.isNullOrBlank()) return ""
    val stages = splitRuleStages(rawRule)
    if (stages.isEmpty()) return ""
    var cur = initialValue

    for ((idx, stage) in stages.withIndex()) {
      val hasNext = idx < stages.lastIndex
      val wantRaw = returnRawContainer || hasNext
      cur = when (stage) {
        is RuleStage.Js -> LegadoJsRuntime.eval(
          script = stage.code,
          source = source,
          result = cur,
          baseUrl = baseUrl,
          src = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          isBulk = isBulk,
          host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
        )
        is RuleStage.Rule -> evalSingleRuleStageOnString(
          current = cur,
          rawExpr = stage.expr,
          source = source,
          baseUrl = baseUrl,
          fullSrc = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          preserveLineBreaks = preserveLineBreaks,
          singleValue = singleValue && !wantRaw,
          isBulk = isBulk,
          wantRaw = wantRaw,
        )
      }
    }
    return cur
  }

  private fun evalSingleRuleStageOnString(
    current: String,
    rawExpr: String,
    source: LegadoBookSource,
    baseUrl: String,
    fullSrc: String,
    vars: MutableMap<String, String>,
    book: BookItem?,
    chapter: ChapterItem?,
    preserveLineBreaks: Boolean,
    singleValue: Boolean,
    isBulk: Boolean,
    wantRaw: Boolean,
  ): String {
    var working = applyPutAndGet(rawExpr.trim(), vars) { subRule ->
      evalSingleRuleStageOnString(
        current = current,
        rawExpr = subRule,
        source = source,
        baseUrl = baseUrl,
        fullSrc = fullSrc,
        vars = vars,
        book = book,
        chapter = chapter,
        preserveLineBreaks = false,
        singleValue = true,
        isBulk = isBulk,
        wantRaw = false,
      )
    }
    if (working.isEmpty()) return current

    if (working.contains("{{")) {
      val (tplBody, trailingRx) = splitTrailingRegexOutsideTemplate(working)
      val interpolated = templateRegex.replace(tplBody) { m ->
        evalTemplateInner(
          current = current,
          inner = m.groupValues[1].trim(),
          source = source,
          baseUrl = baseUrl,
          fullSrc = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          isBulk = isBulk,
        )
      }
      return applyRegexRule(interpolated, trailingRx)
    }

    if (working.startsWith("##")) {
      return applyRegexRule(current, working)
    }
    if (working.startsWith(":")) {
      val match = runCatching { Regex(working.substring(1), setOf(RegexOption.DOT_MATCHES_ALL)).find(current) }.getOrNull()
        ?: return ""
      return match.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: match.value
    }

    val useJson = isExplicitJsonRule(working) || (looksLikeJson(current) && !isExplicitHtmlRule(working))
    if (useJson) {
      val node = parseJsonRelaxed(current) ?: return ""
      return evalJsonValue(
        root = node,
        rawRule = working,
        preserveLineBreaks = preserveLineBreaks,
        returnRawContainer = wantRaw,
      )
    }

    val doc = parseCleanHtml(current, baseUrl)
    return evalElementRule(
      root = doc,
      rawRule = working,
      baseUrl = baseUrl,
      preserveLineBreaks = preserveLineBreaks,
      singleValue = singleValue,
      preserveRawHtml = wantRaw,
      returnOuterHtml = wantRaw,
    )
  }

  private fun evalTemplateInner(
    current: String,
    inner: String,
    source: LegadoBookSource,
    baseUrl: String,
    fullSrc: String,
    vars: MutableMap<String, String>,
    book: BookItem?,
    chapter: ChapterItem?,
    isBulk: Boolean,
    cachedElement: Element? = null,
    cachedJson: JsonElement? = null,
  ): String {
    if (inner.isEmpty()) return ""
    if (inner == "baseUrl") return baseUrl
    if (inner == "result") return current
    if (inner.startsWith("@get:", true)) {
      val key = inner.removePrefix("@get:").removePrefix("@GET:").trim().trim('{', '}')
      return vars[key].orEmpty()
    }
    if (inner.startsWith("@js:", true)) {
      return LegadoJsRuntime.eval(
        script = inner.substring(4),
        source = source,
        result = current,
        baseUrl = baseUrl,
        src = fullSrc,
        vars = vars,
        book = book,
        chapter = chapter,
        isBulk = isBulk,
        host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
      )
    }
    if (inner.startsWith("@@")) {
      val el = cachedElement ?: parseCleanHtml(current, baseUrl)
      return evalElementRule(el, inner.substring(2), baseUrl, preserveLineBreaks = false, singleValue = true)
    }
    if (inner.startsWith("@XPath:", true) || inner.startsWith("//") || inner.startsWith("./")) {
      val el = cachedElement ?: parseCleanHtml(current, baseUrl)
      return evalElementRule(el, inner, baseUrl, preserveLineBreaks = false, singleValue = true)
    }
    if (isExplicitJsonRule(inner)) {
      val node = cachedJson ?: parseJsonRelaxed(current) ?: return ""
      return evalJsonValue(node, inner)
    }
    if (inner.startsWith("java.") || inner.startsWith("book.") || inner.startsWith("source.") ||
      inner.startsWith("chapter.") || inner.startsWith("cookie.") || inner.startsWith("cache.") ||
      inner.contains("(")
    ) {
      return LegadoJsRuntime.eval(
        script = inner,
        source = source,
        result = current,
        baseUrl = baseUrl,
        src = fullSrc,
        vars = vars,
        book = book,
        chapter = chapter,
        isBulk = isBulk,
        host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
      )
    }
    if (cachedJson != null) {
      return evalJsonValue(cachedJson, "$.$inner").ifBlank { vars[inner].orEmpty() }
    }
    if (cachedElement != null) {
      val viaEl = evalElementRule(cachedElement, inner, baseUrl, preserveLineBreaks = false, singleValue = true)
      return viaEl.ifBlank { vars[inner].orEmpty() }
    }
    if (looksLikeJson(current)) {
      val node = parseJsonRelaxed(current)
      if (node != null) {
        val v = evalJsonValue(node, "$.$inner")
        if (v.isNotBlank()) return v
      }
    }
    return vars[inner] ?: evalElementRule(parseCleanHtml(current, baseUrl), inner, baseUrl, preserveLineBreaks = false, singleValue = true)
  }

  private fun splitTrailingRegexOutsideTemplate(expr: String): Pair<String, String?> {
    var depth = 0
    var i = 0
    while (i < expr.length - 1) {
      if (expr[i] == '{' && expr[i + 1] == '{') {
        depth++
        i += 2
        continue
      }
      if (expr[i] == '}' && expr[i + 1] == '}' && depth > 0) {
        depth--
        i += 2
        continue
      }
      if (depth == 0 && expr[i] == '#' && expr[i + 1] == '#') {
        return expr.substring(0, i) to expr.substring(i)
      }
      i++
    }
    return expr to null
  }

  private fun applyPutAndGet(
    raw: String,
    vars: MutableMap<String, String>,
    evaluator: (String) -> String,
  ): String {
    var out = raw
    if (out.contains("@put:", ignoreCase = true)) {
      out = putRuleRegex.replace(out) { m ->
        parsePutMap(m.groupValues[1]).forEach { (k, r) ->
          vars[k] = evaluator(r)
        }
        ""
      }.trim()
    }
    if (out.contains("@get:", ignoreCase = true)) {
      out = getRuleRegex.replace(out) { m -> vars[m.groupValues[1].trim()].orEmpty() }
    }
    return out
  }

  /**
   * 列表规则多段管线解析：
   * 支持前置 `<js>...</js>` 转换后再接 `$.data.list` / CSS / XPath / `:regex` AllInOne，
   * 以及末尾 `@js:` 直接返回原生 JS 数组或 HTML 字符串。
   */
  private fun parseListByStages(
    initialBody: String,
    baseUrl: String,
    rawListRule: String,
    source: LegadoBookSource,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
    isBulk: Boolean = false,
  ): ParsedList {
    val stages = splitRuleStages(rawListRule)
    if (stages.isEmpty()) return ParsedList.HtmlElements(emptyList(), initialBody)

    var cur = initialBody
    for (i in 0 until stages.lastIndex) {
      cur = when (val st = stages[i]) {
        is RuleStage.Js -> LegadoJsRuntime.eval(
          script = st.code,
          source = source,
          result = cur,
          baseUrl = baseUrl,
          src = initialBody,
          vars = vars,
          book = book,
          isBulk = isBulk,
          host = createHostBridge(source, book = book, vars = vars, isBulk = isBulk),
        )
        is RuleStage.Rule -> evalSingleRuleStageOnString(
          current = cur,
          rawExpr = st.expr,
          source = source,
          baseUrl = baseUrl,
          fullSrc = initialBody,
          vars = vars,
          book = book,
          chapter = null,
          preserveLineBreaks = false,
          singleValue = false,
          isBulk = isBulk,
          wantRaw = true,
        )
      }
    }

    return when (val last = stages.last()) {
      is RuleStage.Js -> {
        val out = LegadoJsRuntime.eval(
          script = last.code,
          source = source,
          result = cur,
          baseUrl = baseUrl,
          src = initialBody,
          vars = vars,
          book = book,
          isBulk = isBulk,
          host = createHostBridge(source, book = book, vars = vars, isBulk = isBulk),
        )
        wrapRawListOutput(out, baseUrl)
      }
      is RuleStage.Rule -> {
        var expr = applyPutAndGet(last.expr.trim(), vars) { sub ->
          evalSingleRuleStageOnString(
            current = cur,
            rawExpr = sub,
            source = source,
            baseUrl = baseUrl,
            fullSrc = initialBody,
            vars = vars,
            book = book,
            chapter = null,
            preserveLineBreaks = false,
            singleValue = true,
            isBulk = isBulk,
            wantRaw = false,
          )
        }
        val innerReverse = expr.startsWith("-")
        if (innerReverse || expr.startsWith("+")) expr = expr.substring(1).trim()
        if (expr.isEmpty()) return wrapRawListOutput(cur, baseUrl)

        val result: ParsedList = when {
          expr.startsWith(":") -> {
            val pattern = expr.substring(1)
            val matches = runCatching {
              Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).findAll(cur).toList()
            }.getOrDefault(emptyList())
            ParsedList.RegexMatches(matches)
          }
          isExplicitJsonRule(expr) || (looksLikeJson(cur) && !isExplicitHtmlRule(expr)) -> {
            val root = parseJsonRelaxed(cur)
            if (root != null) {
              val nodes = evalJsonList(root, expr)
              ParsedList.JsonNodes(nodes, cur)
            } else {
              ParsedList.JsonNodes(emptyList(), cur)
            }
          }
          else -> {
            val doc = parseCleanHtml(cur, baseUrl)
            ParsedList.HtmlElements(selectElements(doc, expr), cur)
          }
        }
        if (!innerReverse) result else when (result) {
          is ParsedList.JsonNodes -> result.copy(nodes = result.nodes.asReversed())
          is ParsedList.HtmlElements -> result.copy(elements = result.elements.asReversed())
          is ParsedList.RegexMatches -> result.copy(matches = result.matches.asReversed())
        }
      }
    }
  }

  private fun wrapRawListOutput(out: String, baseUrl: String): ParsedList {
    val trimmed = out.trim()
    if (trimmed.isEmpty()) return ParsedList.HtmlElements(emptyList(), out)
    if (looksLikeJson(trimmed)) {
      val root = parseJsonRelaxed(trimmed)
      if (root is JsonArray) return ParsedList.JsonNodes(root.toList(), out)
      if (root is JsonObject) {
        val arrayChild = listOf("list", "data", "chapters", "items", "books", "rows")
          .firstNotNullOfOrNull { k -> root[k] as? JsonArray }
        return ParsedList.JsonNodes(arrayChild?.toList() ?: listOf(root), out)
      }
    }
    if (trimmed.contains("<")) {
      val doc = parseCleanHtml(trimmed, baseUrl)
      return ParsedList.HtmlElements(doc.body().children().toList(), out)
    }
    return ParsedList.HtmlElements(emptyList(), out)
  }

  private fun evalElementRuleWithJs(
    root: Element,
    rawRule: String?,
    source: LegadoBookSource,
    baseUrl: String,
    fullSrc: String,
    vars: MutableMap<String, String>,
    preserveLineBreaks: Boolean = false,
    singleValue: Boolean = false,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    isBulk: Boolean = false,
  ): String {
    if (rawRule.isNullOrBlank()) return ""
    val stages = splitRuleStages(rawRule)
    if (stages.isEmpty()) return ""

    // 快速首段：直接在已解析的 Element 上求值，避免批量搜索时重复 Jsoup.parse(outerHtml)
    val first = stages.first()
    var startIdx = 1
    var cur: String = when (first) {
      is RuleStage.Js -> {
        startIdx = 0
        root.outerHtml()
      }
      is RuleStage.Rule -> {
        val hasMore = stages.size > 1
        val working = applyPutAndGet(first.expr.trim(), vars) { sub ->
          evalElementRule(root, sub, baseUrl, preserveLineBreaks = false, singleValue = true)
        }
        when {
          working.isEmpty() -> root.outerHtml()
          working.contains("{{") -> {
            val (tplBody, trailingRx) = splitTrailingRegexOutsideTemplate(working)
            val interp = templateRegex.replace(tplBody) { m ->
              evalTemplateInner(
                current = root.outerHtml(),
                inner = m.groupValues[1].trim(),
                source = source,
                baseUrl = baseUrl,
                fullSrc = fullSrc,
                vars = vars,
                book = book,
                chapter = chapter,
                isBulk = isBulk,
                cachedElement = root,
              )
            }
            applyRegexRule(interp, trailingRx)
          }
          working.startsWith("##") -> applyRegexRule(root.outerHtml(), working)
          else -> evalElementRule(
            root = root,
            rawRule = working,
            baseUrl = baseUrl,
            preserveLineBreaks = preserveLineBreaks,
            singleValue = singleValue && !hasMore,
            preserveRawHtml = hasMore,
            returnOuterHtml = hasMore,
          )
        }
      }
    }

    for (i in startIdx until stages.size) {
      val hasNext = i < stages.lastIndex
      cur = when (val st = stages[i]) {
        is RuleStage.Js -> LegadoJsRuntime.eval(
          script = st.code,
          source = source,
          result = cur,
          baseUrl = baseUrl,
          src = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          isBulk = isBulk,
          host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
        )
        is RuleStage.Rule -> evalSingleRuleStageOnString(
          current = cur,
          rawExpr = st.expr,
          source = source,
          baseUrl = baseUrl,
          fullSrc = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          preserveLineBreaks = preserveLineBreaks,
          singleValue = singleValue && !hasNext,
          isBulk = isBulk,
          wantRaw = hasNext,
        )
      }
    }
    return cur
  }

  private fun evalJsonRuleWithJs(
    node: JsonElement,
    rawRule: String?,
    source: LegadoBookSource,
    baseUrl: String,
    fullSrc: String,
    vars: MutableMap<String, String>,
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    isBulk: Boolean = false,
  ): String {
    if (rawRule.isNullOrBlank()) return ""
    val stages = splitRuleStages(rawRule)
    if (stages.isEmpty()) return ""

    val first = stages.first()
    var startIdx = 1
    var cur: String = when (first) {
      is RuleStage.Js -> {
        startIdx = 0
        node.toString()
      }
      is RuleStage.Rule -> {
        val hasMore = stages.size > 1
        val working = applyPutAndGet(first.expr.trim(), vars) { sub -> evalJsonValue(node, sub) }
        when {
          working.isEmpty() -> node.toString()
          working.contains("{{") -> {
            val (tplBody, trailingRx) = splitTrailingRegexOutsideTemplate(working)
            val interp = templateRegex.replace(tplBody) { m ->
              evalTemplateInner(
                current = node.toString(),
                inner = m.groupValues[1].trim(),
                source = source,
                baseUrl = baseUrl,
                fullSrc = fullSrc,
                vars = vars,
                book = book,
                chapter = chapter,
                isBulk = isBulk,
                cachedJson = node,
              )
            }
            applyRegexRule(interp, trailingRx)
          }
          working.startsWith("##") -> applyRegexRule(node.toString(), working)
          else -> evalJsonValue(node, working, returnRawContainer = hasMore)
        }
      }
    }

    for (i in startIdx until stages.size) {
      val hasNext = i < stages.lastIndex
      cur = when (val st = stages[i]) {
        is RuleStage.Js -> LegadoJsRuntime.eval(
          script = st.code,
          source = source,
          result = cur,
          baseUrl = baseUrl,
          src = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          isBulk = isBulk,
          host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
        )
        is RuleStage.Rule -> evalSingleRuleStageOnString(
          current = cur,
          rawExpr = st.expr,
          source = source,
          baseUrl = baseUrl,
          fullSrc = fullSrc,
          vars = vars,
          book = book,
          chapter = chapter,
          preserveLineBreaks = false,
          singleValue = !hasNext,
          isBulk = isBulk,
          wantRaw = hasNext,
        )
      }
    }
    return cur
  }

  private fun parsePutMap(body: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    val parsedObj = parseLegadoUrlOptionJson("{$body}")
    if (parsedObj != null) {
      parsedObj.forEach { (k, v) -> v.jsonPrimitive.contentOrNull?.let { map[k] = it } }
      if (map.isNotEmpty()) return map
    }
    splitTopLevel(body, ",").forEach { pair ->
      val c = pair.indexOf(':')
      if (c > 0) {
        val k = pair.substring(0, c).trim().trim('"', '\'')
        val v = pair.substring(c + 1).trim().trim('"', '\'')
        if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
      }
    }
    return map
  }

  internal fun evalElementRule(
    root: Element,
    rawRule: String?,
    baseUrl: String,
    preserveLineBreaks: Boolean = false,
    singleValue: Boolean = false,
    preserveRawHtml: Boolean = false,
    returnOuterHtml: Boolean = false,
  ): String {
    if (rawRule.isNullOrBlank()) return ""
    val (ruleBody, regexSuffix) = splitRegexSuffix(rawRule.trim())

    val alternatives = splitTopLevel(ruleBody, "||").map { it.trim() }.filter { it.isNotEmpty() }
    for (alt in alternatives) {
      val unionParts = splitTopLevel(alt, "&&").map { it.trim() }.filter { it.isNotEmpty() }
      val results = unionParts.mapNotNull { part ->
        evalSingleElementExpression(root, part, baseUrl, preserveLineBreaks, singleValue, preserveRawHtml, returnOuterHtml)
          .takeIf { it.isNotBlank() && !SearchRelevance.isTemplatePlaceholder(it) }
      }
      if (results.isNotEmpty()) {
        val joined = results.joinToString(if (preserveLineBreaks || preserveRawHtml) "\n" else " ")
        return applyRegexRule(joined, regexSuffix).trim()
      }
    }
    return ""
  }

  private fun evalSingleElementExpression(
    root: Element,
    expr: String,
    baseUrl: String,
    preserveLineBreaks: Boolean,
    singleValue: Boolean,
    preserveRawHtml: Boolean = false,
    returnOuterHtml: Boolean = false,
  ): String {
    val trimmed = expr.trim().removePrefix("@@").trim()
    // ★ XPath 支持（@XPath: 或 // 或 ./）
    if (trimmed.startsWith("@XPath:", true) || trimmed.startsWith("//") || trimmed.startsWith("./")) {
      val xp = trimmed.removePrefix("@XPath:").removePrefix("@xpath:").trim()
      return runCatching {
        val jx = if (root is Document) JXDocument.create(root) else JXDocument.create(Elements(listOf(root)))
        val nodes = jx.selN(xp)
        val strings = nodes.mapNotNull { n ->
          val s = if (n.isElement) {
            val el = n.asElement()
            when {
              el.tagName().equals("script", true) -> el.data().ifBlank { el.html() }
              returnOuterHtml -> el.outerHtml()
              preserveLineBreaks -> extractAttr(listOf(el), "html", baseUrl, true, preserveRawHtml = preserveRawHtml)
              else -> visibleElementText(el)
            }
          } else n.asString()?.trim()
          s?.takeIf { it.isNotBlank() && !SearchRelevance.isTemplatePlaceholder(it) }
        }
        if (singleValue) strings.firstOrNull().orEmpty()
        else strings.joinToString(if (preserveLineBreaks || preserveRawHtml) "\n" else " ")
      }.getOrDefault("")
    }

    val isCssPrefix = trimmed.startsWith("@css:", true)
    val cleanExpr = if (isCssPrefix) trimmed.substring(5).trim() else trimmed
    val knownAttrs = setOf("text", "textNodes", "ownText", "html", "all", "href", "src", "content", "title", "alt", "value")
    if (cleanExpr in knownAttrs || cleanExpr.startsWith("data-") || cleanExpr.startsWith("v-")) {
      return extractAttr(listOf(root), cleanExpr, baseUrl, preserveLineBreaks, singleValue, preserveRawHtml)
    }

    val segments = splitTopLevel(cleanExpr, "@").map { it.trim() }.filter { it.isNotEmpty() }
    if (segments.isEmpty()) return ""

    val lastSeg = segments.last()
    val lastIsAttr = segments.size > 1 && (
      lastSeg in knownAttrs ||
        lastSeg.startsWith("data-") ||
        lastSeg.startsWith("v-") ||
        (lastSeg.length in 1..20 && lastSeg.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
          !lastSeg.startsWith("class.") && !lastSeg.startsWith("tag.") && !lastSeg.startsWith("id.") &&
          lastSeg !in setOf("div", "span", "p", "a", "li", "ul", "ol", "dd", "dt", "dl", "tr", "td", "img", "h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "header", "footer", "nav", "main", "table", "tbody", "script", "meta", "link", "strong", "em", "b", "i", "small", "children"))
      )
    val selectorChain = if (lastIsAttr) segments.dropLast(1) else segments
    val attr = if (lastIsAttr) lastSeg else if (returnOuterHtml) "outerHtml" else "text"

    var current = listOf(root)
    for (seg in selectorChain) {
      current = current.flatMap { selectElements(it, if (isCssPrefix && selectorChain.size == 1) "@css:$seg" else seg) }
      if (current.isEmpty()) return ""
    }
    if (attr == "outerHtml") {
      return current.joinToString("\n") { it.outerHtml() }
    }
    return extractAttr(current, attr, baseUrl, preserveLineBreaks, singleValue, preserveRawHtml)
  }

  private fun resolveExcludeIndices(spec: String, size: Int): Set<Int> {
    if (size <= 0 || spec.isBlank()) return emptySet()
    val out = HashSet<Int>()
    for (part in spec.split(',')) {
      val token = part.trim()
      if (token.isEmpty()) continue
      val colons = token.count { it == ':' }
      when {
        colons == 0 -> token.toIntOrNull()?.let { idx ->
          out += if (idx < 0) size + idx else idx
        }
        colons == 1 -> {
          val (sStr, eStr) = token.split(':', limit = 2)
          val sRaw = sStr.trim().toIntOrNull()
          val eRaw = eStr.trim().toIntOrNull()
          when {
            sRaw == null && eRaw != null -> {
              val end = (if (eRaw < 0) size + eRaw else eRaw).coerceIn(0, size)
              for (i in 0 until end) out += i
            }
            sRaw != null && eRaw == null -> {
              val start = (if (sRaw < 0) size + sRaw else sRaw).coerceIn(0, size)
              for (i in start until size) out += i
            }
            sRaw != null && eRaw != null -> {
              // `!0:-1` 在 Legado 中通常表示排除首尾两项，而非清空整个列表
              if (sRaw >= 0 && eRaw < 0) {
                out += sRaw
                out += size + eRaw
              } else {
                val start = (if (sRaw < 0) size + sRaw else sRaw).coerceIn(0, size - 1)
                val end = (if (eRaw < 0) size + eRaw else eRaw).coerceIn(0, size - 1)
                if (start <= end) {
                  for (i in start..end) out += i
                } else {
                  out += start
                  out += end
                }
              }
            }
          }
        }
        else -> {
          // 经典多冒号离散写法 `!0:1:2`
          token.split(':').mapNotNull { it.trim().toIntOrNull() }.forEach { idx ->
            out += if (idx < 0) size + idx else idx
          }
        }
      }
    }
    return out
  }

  internal fun selectElements(root: Element, rawSelector: String): List<Element> {
    val strippedDefault = rawSelector.trim().removePrefix("@@").trim()
    val isExplicitCss = strippedDefault.startsWith("@css:", true)
    val trimmed = if (isExplicitCss) strippedDefault.substring(5).trim() else strippedDefault
    if (trimmed.isEmpty()) return listOf(root)

    if (trimmed.startsWith("@XPath:", true) || trimmed.startsWith("//") || trimmed.startsWith("./")) {
      val xp = trimmed.removePrefix("@XPath:").removePrefix("@xpath:").trim()
      return runCatching {
        val jx = if (root is Document) JXDocument.create(root) else JXDocument.create(Elements(listOf(root)))
        jx.selN(xp).mapNotNull { if (it.isElement) it.asElement() else null }
      }.getOrDefault(emptyList())
    }

    val orParts = splitTopLevel(trimmed, "||")
    if (orParts.size > 1) {
      for (part in orParts) {
        val found = selectElements(root, part)
        if (found.isNotEmpty()) return found
      }
      return emptyList()
    }

    val andParts = splitTopLevel(trimmed, "&&")
    if (andParts.size > 1) {
      return andParts.flatMap { selectElements(root, it) }
    }

    val crossParts = splitTopLevel(trimmed, "%%")
    if (crossParts.size > 1) {
      return interleaveLists(crossParts.map { selectElements(root, it) })
    }

    if (!isExplicitCss) {
      val chainParts = splitTopLevel(trimmed, "@")
      if (chainParts.size > 1) {
        var cur = listOf(root)
        for (seg in chainParts) {
          cur = cur.flatMap { selectElements(it, seg) }
        }
        return cur
      }
    }

    var indexFilter: Int? = null
    var sliceRange: Pair<Int?, Int?>? = null
    var excludeSpec: String? = null
    var working = trimmed

    // 括号排除语法 [!0:5] 或 [!0,-1]
    val bracketExMatch = bracketExRegex.matchEntire(working)
    if (bracketExMatch != null) {
      working = bracketExMatch.groupValues[1].trim()
      excludeSpec = bracketExMatch.groupValues[2]
    } else {
      // 后缀排除语法 !0:5 / !:5 / !0,2,-1 / !0:1:2
      val bangIdx = working.lastIndexOf('!')
      if (bangIdx > 0 && working.substring(bangIdx + 1).let { s -> s.isNotEmpty() && s.all { it.isDigit() || it == ':' || it == ',' || it == '-' } }) {
        excludeSpec = working.substring(bangIdx + 1)
        working = working.substring(0, bangIdx).trim()
      }
    }

    // 切片语法 [0:5] / [1:] / [:3] / [-1]
    val sliceMatch = sliceRegex.matchEntire(working)
    if (sliceMatch != null) {
      working = sliceMatch.groupValues[1].trim()
      sliceRange = sliceMatch.groupValues[2].toIntOrNull() to sliceMatch.groupValues[3].toIntOrNull()
    } else {
      val singleBracket = singleBracketRegex.matchEntire(working)
      if (singleBracket != null && !singleBracket.groupValues[1].endsWith("=")) {
        working = singleBracket.groupValues[1].trim()
        indexFilter = singleBracket.groupValues[2].toIntOrNull()
      }
    }

    val rawList: List<Element> = when {
      isExplicitCss -> runCatching { root.select(working).toList() }.getOrDefault(emptyList())
      working == "children" -> root.children().toList()
      working.startsWith("text.") -> {
        val needle = working.removePrefix("text.")
        runCatching { root.getElementsContainingOwnText(needle).toList() }.getOrDefault(emptyList())
      }
      working.startsWith("class.") -> {
        var rest = working.removePrefix("class.").trim()
        val trailingIdx = trailingNumRegex.matchEntire(rest)
        if (trailingIdx != null && trailingIdx.groupValues[1].isNotBlank()) {
          indexFilter = trailingIdx.groupValues[2].toIntOrNull()
          rest = trailingIdx.groupValues[1]
        }
        // ★ 修复 `class.foo bar.0` 多类名空格（转 `.foo.bar`）
        val css = rest.split(cssClassSplitRegex).filter { it.isNotBlank() }.joinToString("") { ".$it" }
        runCatching { if (css.isNotEmpty()) root.select(css).toList() else emptyList() }.getOrDefault(emptyList())
      }
      working.startsWith("tag.") -> {
        val parts = working.removePrefix("tag.").split(".")
        indexFilter = parts.getOrNull(1)?.toIntOrNull() ?: indexFilter
        runCatching { root.select(parts.first()).toList() }.getOrDefault(emptyList())
      }
      working.startsWith("id.") -> {
        val parts = working.removePrefix("id.").split(".")
        indexFilter = parts.getOrNull(1)?.toIntOrNull() ?: indexFilter
        runCatching { root.select("#${parts.first()}").toList() }.getOrDefault(emptyList())
      }
      else -> {
        val trailingNum = trailingNumRegex.matchEntire(working)
        val css = if (trailingNum != null && trailingNum.groupValues[1].isNotBlank()) {
          indexFilter = trailingNum.groupValues[2].toIntOrNull()
          trailingNum.groupValues[1]
        } else working
        runCatching { root.select(css).toList() }.getOrDefault(emptyList())
      }
    }

    val afterExclude = if (!excludeSpec.isNullOrEmpty() && rawList.isNotEmpty()) {
      val resolvedEx = resolveExcludeIndices(excludeSpec, rawList.size)
      rawList.filterIndexed { i, _ -> i !in resolvedEx }
    } else rawList

    val afterSlice = if (sliceRange != null && afterExclude.isNotEmpty()) {
      val sz = afterExclude.size
      val s = (sliceRange.first ?: 0).let { if (it < 0) sz + it else it }.coerceIn(0, sz)
      val e = (sliceRange.second ?: sz).let { if (it < 0) sz + it else it }.coerceIn(s, sz)
      afterExclude.subList(s, e)
    } else afterExclude

    return indexFilter?.let { idx ->
      val resolved = if (idx < 0) afterSlice.size + idx else idx
      listOfNotNull(afterSlice.getOrNull(resolved))
    } ?: afterSlice
  }

  private fun visibleElementText(el: Element): String {
    if (el.tagName().equals("script", true)) return el.data().ifBlank { el.html() }
    val hasHidden = el.getElementsByTag("script").isNotEmpty() || el.getElementsByTag("style").isNotEmpty()
    val target = if (hasHidden) el.clone().apply { select("script, style").remove() } else el
    return SearchRelevance.sanitizeText(target.text())
  }

  private fun extractAttr(
    elements: List<Element>,
    attr: String,
    baseUrl: String,
    preserveLineBreaks: Boolean,
    singleValue: Boolean = false,
    preserveRawHtml: Boolean = false,
  ): String {
    return when (attr) {
      "text" -> {
        val values = elements.map { visibleElementText(it) }.filter { it.isNotEmpty() }
        if (singleValue) values.firstOrNull().orEmpty()
        else values.joinToString(if (preserveLineBreaks) "\n" else " ")
      }
      "ownText" -> {
        val values = elements.map { el ->
          if (el.tagName().equals("script", true)) el.data().ifBlank { el.html() }
          else SearchRelevance.sanitizeText(el.ownText())
        }.filter { it.isNotEmpty() }
        if (singleValue) values.firstOrNull().orEmpty() else values.joinToString("\n")
      }
      "textNodes" -> elements.flatMap { it.textNodes() }
        .map { SearchRelevance.sanitizeText(it.text()) }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
      "html", "all" -> elements.joinToString("\n") { el ->
        if (el.tagName().equals("script", true)) {
          el.data().ifBlank { el.html() }
        } else if (preserveRawHtml) {
          if (attr == "all") el.outerHtml() else el.html()
        } else {
          val hasHidden = el.getElementsByTag("script").isNotEmpty() || el.getElementsByTag("style").isNotEmpty()
          val target = if (hasHidden) el.clone().apply { select("script, style").remove() } else el
          val rawHtml = target.html()
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("(?i)</div>"), "\n")
            .replace(Regex("(?i)</li>"), "\n")
          Jsoup.parse(rawHtml).wholeText()
        }
      }
      "href", "src" -> {
        val hit = elements.firstNotNullOfOrNull { el ->
          val v = el.attr(attr).ifBlank { el.absUrl(attr) }.trim()
          v.takeIf { it.isNotEmpty() && !it.contains("{{") }
        } ?: return ""
        resolveUrl(baseUrl, hit)
      }
      else -> elements.firstNotNullOfOrNull { el ->
        el.attr(attr).trim().takeIf { it.isNotEmpty() && !it.contains("{{") }
      }.orEmpty()
    }
  }

  internal fun splitRegexSuffix(rule: String): Pair<String, String?> {
    val idx = rule.indexOf("##")
    return if (idx >= 0) rule.substring(0, idx) to rule.substring(idx) else rule to null
  }

  /**
   * 严格遵循 Legado 3.0 正则规则语义：
   * - `##pattern##replacement###`：仅提取**首个匹配子串**并对其执行替换（丢弃匹配外的文本）；未匹配返回空串
   * - `##pattern###`：仅提取首个匹配子串；未匹配返回空串
   * - `##pattern##replacement`：全局替换所有匹配
   * - `##pattern`：全局删除所有匹配
   */
  internal fun applyRegexRule(input: String, regexRule: String?): String {
    if (regexRule.isNullOrBlank()) return input
    val firstOnly = regexRule.endsWith("###")
    val body = regexRule.removePrefix("##").let { if (firstOnly) it.removeSuffix("###") else it }
    val sepIdx = body.indexOf("##")
    val pattern = (if (sepIdx >= 0) body.substring(0, sepIdx) else body).takeIf { it.isNotEmpty() } ?: return input
    val hasReplacement = sepIdx >= 0
    val replacement = if (hasReplacement) body.substring(sepIdx + 2) else ""
    return runCatching {
      val rx = Regex(pattern, setOf(RegexOption.MULTILINE))
      if (firstOnly) {
        val match = rx.find(input) ?: return ""
        if (!hasReplacement) match.value
        else rx.replaceFirst(match.value, replacement)
      } else {
        rx.replace(input, replacement)
      }
    }.getOrDefault(if (firstOnly) "" else input)
  }

  private fun applyMultiLineRegex(input: String, replaceRegex: String?): String {
    if (replaceRegex.isNullOrBlank()) return input
    var out = input
    replaceRegex.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
      out = if (line.startsWith("##")) applyRegexRule(out, line)
      else applyRegexRule(out, "##$line")
    }
    return out
  }

  private sealed interface JsonPathStep {
    data class Key(val name: String, val recursive: Boolean = false) : JsonPathStep
    data class Wildcard(val recursive: Boolean = false) : JsonPathStep
    data class Index(val idx: Int) : JsonPathStep
    data class IndexList(val indices: List<Int>) : JsonPathStep
    data class Slice(val start: Int?, val end: Int?) : JsonPathStep
    data class Filter(val expr: String) : JsonPathStep
  }

  private fun tokenizeJsonPath(rawPath: String): List<JsonPathStep> {
    val steps = mutableListOf<JsonPathStep>()
    var i = 0
    val s = rawPath.trim()
    if (s.startsWith("$")) i = 1
    while (i < s.length) {
      var recursive = false
      if (s[i] == '.') {
        if (i + 1 < s.length && s[i + 1] == '.') {
          recursive = true
          i += 2
        } else {
          i += 1
        }
      }
      if (i >= s.length) break
      if (s[i] == '[') {
        val close = findMatchingBracket(s, i)
        val inner = if (close > i) s.substring(i + 1, close).trim() else s.substring(i + 1).trim()
        i = if (close > i) close + 1 else s.length
        when {
          inner == "*" -> steps += JsonPathStep.Wildcard(recursive)
          (inner.startsWith("'") && inner.endsWith("'")) || (inner.startsWith("\"") && inner.endsWith("\"")) -> {
            val key = inner.substring(1, inner.length - 1)
            steps += JsonPathStep.Key(key, recursive)
          }
          inner.startsWith("?(") && inner.endsWith(")") -> {
            steps += JsonPathStep.Filter(inner.substring(2, inner.length - 1).trim())
          }
          inner.startsWith("?") -> {
            steps += JsonPathStep.Filter(inner.substring(1).trim().removePrefix("(").removeSuffix(")").trim())
          }
          inner.contains(":") -> {
            val parts = inner.split(":", limit = 2)
            steps += JsonPathStep.Slice(parts[0].trim().toIntOrNull(), parts[1].trim().toIntOrNull())
          }
          inner.contains(",") -> {
            val idxs = inner.split(",").mapNotNull { it.trim().toIntOrNull() }
            if (idxs.isNotEmpty()) steps += JsonPathStep.IndexList(idxs)
          }
          else -> {
            val idx = inner.toIntOrNull()
            if (idx != null) steps += JsonPathStep.Index(idx)
            else if (inner.isNotEmpty()) steps += JsonPathStep.Key(inner, recursive)
          }
        }
      } else if (s[i] == '*') {
        steps += JsonPathStep.Wildcard(recursive)
        i++
      } else {
        val start = i
        while (i < s.length && s[i] != '.' && s[i] != '[') i++
        val key = s.substring(start, i).trim()
        if (key.isNotEmpty()) steps += JsonPathStep.Key(key, recursive)
      }
    }
    return steps
  }

  private fun findMatchingBracket(s: String, openIdx: Int): Int {
    var depth = 0
    var quote: Char? = null
    var i = openIdx
    while (i < s.length) {
      val c = s[i]
      if (quote != null) {
        if (c == '\\' && i + 1 < s.length) {
          i += 2
          continue
        }
        if (c == quote) quote = null
      } else {
        when (c) {
          '\'', '"' -> quote = c
          '[' -> depth++
          ']' -> {
            depth--
            if (depth == 0) return i
          }
        }
      }
      i++
    }
    return -1
  }

  private fun collectRecursiveKey(node: JsonElement, key: String, out: MutableList<JsonElement>) {
    when (node) {
      is JsonObject -> {
        node[key]?.let { out += it }
        node.values.forEach { collectRecursiveKey(it, key, out) }
      }
      is JsonArray -> node.forEach { collectRecursiveKey(it, key, out) }
      else -> {}
    }
  }

  private fun collectRecursiveAll(node: JsonElement, out: MutableList<JsonElement>) {
    when (node) {
      is JsonObject -> node.values.forEach { v ->
        out += v
        collectRecursiveAll(v, out)
      }
      is JsonArray -> node.forEach { v ->
        out += v
        collectRecursiveAll(v, out)
      }
      else -> {}
    }
  }

  private fun evalJsonFilterPredicate(item: JsonElement, expr: String): Boolean {
    val orParts = splitTopLevel(expr, "||")
    if (orParts.size > 1) return orParts.any { evalJsonFilterPredicate(item, it.trim()) }
    val andParts = splitTopLevel(expr, "&&")
    if (andParts.size > 1) return andParts.all { evalJsonFilterPredicate(item, it.trim()) }

    val clean = expr.trim().let {
      if (it.startsWith("(") && it.endsWith(")")) it.substring(1, it.length - 1).trim() else it
    }
    if (clean.startsWith("!")) {
      return !evalJsonFilterPredicate(item, clean.substring(1).trim())
    }

    val cmpMatch = jsonFilterCmpRegex.matchEntire(clean)
    if (cmpMatch != null) {
      val fieldPath = cmpMatch.groupValues[1]
      val op = cmpMatch.groupValues[2]
      val rawRhs = cmpMatch.groupValues[3].trim()
      val lhsNode = evalJsonList(item, "$.$fieldPath").firstOrNull()
      val lhsPrim = lhsNode as? JsonPrimitive
      val lhsStr = lhsPrim?.contentOrNull
      val rhsUnquoted = when {
        (rawRhs.startsWith("'") && rawRhs.endsWith("'")) || (rawRhs.startsWith("\"") && rawRhs.endsWith("\"")) ->
          rawRhs.substring(1, rawRhs.length - 1)
        else -> rawRhs
      }
      if (op == "=~") {
        val pat = rhsUnquoted.trim('/')
        return lhsStr != null && runCatching { Regex(pat).containsMatchIn(lhsStr) }.getOrDefault(false)
      }
      if (rawRhs == "null") {
        val isNull = lhsNode == null || lhsNode is JsonNull
        return if (op == "==") isNull else if (op == "!=") !isNull else false
      }
      val lhsNum = lhsStr?.toDoubleOrNull()
      val rhsNum = rhsUnquoted.toDoubleOrNull()
      if (lhsNum != null && rhsNum != null && !rawRhs.startsWith("'") && !rawRhs.startsWith("\"")) {
        return when (op) {
          "==" -> lhsNum == rhsNum
          "!=" -> lhsNum != rhsNum
          ">" -> lhsNum > rhsNum
          "<" -> lhsNum < rhsNum
          ">=" -> lhsNum >= rhsNum
          "<=" -> lhsNum <= rhsNum
          else -> false
        }
      }
      return when (op) {
        "==" -> lhsStr == rhsUnquoted
        "!=" -> lhsStr != rhsUnquoted
        ">" -> (lhsStr ?: "") > rhsUnquoted
        "<" -> (lhsStr ?: "") < rhsUnquoted
        ">=" -> (lhsStr ?: "") >= rhsUnquoted
        "<=" -> (lhsStr ?: "") <= rhsUnquoted
        else -> false
      }
    }

    // 存在/真值断言 `@.key`
    val keyPath = clean.removePrefix("@.").removePrefix("@")
    val hit = evalJsonList(item, "$.$keyPath").firstOrNull() ?: return false
    return when (hit) {
      is JsonNull -> false
      is JsonPrimitive -> hit.contentOrNull.let { !it.isNullOrEmpty() && it != "false" && it != "0" }
      is JsonArray -> hit.isNotEmpty()
      is JsonObject -> hit.isNotEmpty()
    }
  }

  /**
   * 增强版 JSONPath 列表求值器：
   * 支持 `||` / `&&` / `%%`、`$..key` 递归下降、`['key']` 括号键、`[*]` / `$.*`、
   * 负索引 `[-1]`、切片 `[start:end]`、索引列表 `[0,2]`、以及过滤表达式 `[?(@.vip==0)]`。
   */
  internal fun evalJsonList(root: JsonElement, rawRule: String): List<JsonElement> {
    val cleaned = rawRule.trim().removePrefix("@json:").removePrefix("@JSON:").trim()
    if (cleaned.isEmpty() || cleaned == "$") {
      return if (root is JsonArray) root.toList() else listOf(root)
    }

    val orParts = splitTopLevel(cleaned, "||")
    if (orParts.size > 1) {
      for (alt in orParts) {
        val res = evalJsonList(root, alt)
        if (res.isNotEmpty()) return res
      }
      return emptyList()
    }

    val andParts = splitTopLevel(cleaned, "&&")
    if (andParts.size > 1) {
      return andParts.flatMap { evalJsonList(root, it) }
    }

    val crossParts = splitTopLevel(cleaned, "%%")
    if (crossParts.size > 1) {
      return interleaveLists(crossParts.map { evalJsonList(root, it) })
    }

    val steps = tokenizeJsonPath(cleaned)
    if (steps.isEmpty()) return if (root is JsonArray) root.toList() else listOf(root)

    var current = listOf(root)
    for ((idx, step) in steps.withIndex()) {
      val nextStep = steps.getOrNull(idx + 1)
      val nextIsArrayOp = nextStep is JsonPathStep.Index ||
        nextStep is JsonPathStep.IndexList ||
        nextStep is JsonPathStep.Slice ||
        nextStep is JsonPathStep.Filter ||
        nextStep is JsonPathStep.Wildcard

      current = when (step) {
        is JsonPathStep.Key -> current.flatMap { node ->
          val found = if (step.recursive) {
            val acc = mutableListOf<JsonElement>()
            collectRecursiveKey(node, step.name, acc)
            acc
          } else when (node) {
            is JsonObject -> listOfNotNull(node[step.name])
            is JsonArray -> node.mapNotNull { (it as? JsonObject)?.get(step.name) }
            else -> emptyList()
          }
          if (!nextIsArrayOp) {
            found.flatMap { child -> if (child is JsonArray) child.toList() else listOf(child) }
          } else found
        }
        is JsonPathStep.Wildcard -> current.flatMap { node ->
          if (step.recursive) {
            val acc = mutableListOf<JsonElement>()
            collectRecursiveAll(node, acc)
            acc
          } else when (node) {
            is JsonArray -> node.toList()
            is JsonObject -> node.values.toList()
            else -> emptyList()
          }
        }
        is JsonPathStep.Index -> current.flatMap { node ->
          if (node is JsonArray) {
            val resolved = if (step.idx < 0) node.size + step.idx else step.idx
            listOfNotNull(node.getOrNull(resolved))
          } else emptyList()
        }
        is JsonPathStep.IndexList -> current.flatMap { node ->
          if (node is JsonArray) {
            step.indices.mapNotNull { raw ->
              val r = if (raw < 0) node.size + raw else raw
              node.getOrNull(r)
            }
          } else emptyList()
        }
        is JsonPathStep.Slice -> current.flatMap { node ->
          if (node is JsonArray && node.isNotEmpty()) {
            val sz = node.size
            val s = (step.start ?: 0).let { if (it < 0) sz + it else it }.coerceIn(0, sz)
            val e = (step.end ?: sz).let { if (it < 0) sz + it else it }.coerceIn(s, sz)
            node.subList(s, e)
          } else emptyList()
        }
        is JsonPathStep.Filter -> current.flatMap { node ->
          val pool = when (node) {
            is JsonArray -> node.toList()
            is JsonObject -> listOf(node)
            else -> emptyList()
          }
          pool.filter { evalJsonFilterPredicate(it, step.expr) }
        }
      }
      if (current.isEmpty()) break
    }
    return current
  }

  internal fun evalJsonValue(
    root: JsonElement,
    rawRule: String?,
    preserveLineBreaks: Boolean = false,
    returnRawContainer: Boolean = false,
  ): String {
    if (rawRule.isNullOrBlank()) return ""
    val (body, regexSuffix) = splitRegexSuffix(rawRule.trim())
    for (alt in splitTopLevel(body, "||")) {
      val trimmedAlt = alt.trim()
      if (trimmedAlt.isEmpty()) continue
      val andParts = splitTopLevel(trimmedAlt, "&&").map { it.trim() }.filter { it.isNotEmpty() }
      val chunks = andParts.mapNotNull { part ->
        val list = evalJsonList(root, part)
        if (list.isEmpty()) return@mapNotNull null
        if (returnRawContainer && list.any { it is JsonObject || it is JsonArray }) {
          if (list.size == 1) list.first().toString()
          else "[${list.joinToString(",") { it.toString() }}]"
        } else {
          list.mapNotNull { el ->
            when (el) {
              is JsonNull -> null
              is JsonPrimitive -> el.contentOrNull
              else -> if (returnRawContainer) el.toString() else null
            }
          }.joinToString(if (preserveLineBreaks) "\n" else " ")
        }.takeIf { it.isNotBlank() }
      }
      if (chunks.isNotEmpty()) {
        val joined = chunks.joinToString(if (preserveLineBreaks) "\n" else " ")
        return applyRegexRule(joined, regexSuffix).trim()
      }
    }
    return ""
  }

  // endregion

  // region HTTP 请求（真正可取消的协程 OkHttp 调用、响应体内存上限、安全验证检测与编码识别）

  private data class HttpResponsePayload(
    val code: Int,
    val contentType: String?,
    val finalUrl: String,
    val bytes: ByteArray,
  )

  /** 强制 HTTP/1.1 降级客户端：应对部分老旧小说站拒接 HTTP/2 抛出 `Connection reset` / `ProtocolException` */
  private val http1FallbackClient: OkHttpClient by lazy {
    client.newBuilder()
      .protocols(listOf(Protocol.HTTP_1_1))
      .retryOnConnectionFailure(true)
      .build()
  }

  private suspend fun executeCallCancellable(
    request: Request,
    maxBytes: Int,
  ): HttpResponsePayload {
    return try {
      executeCallOnce(client, request, maxBytes)
    } catch (e: IOException) {
      // 遇到 Connection reset / TLS 协商异常 / HTTP2 协议错误时自动切换 HTTP/1.1 重试一次
      val msg = e.message.orEmpty()
      val worthFallback = e is javax.net.ssl.SSLException ||
        e is java.net.ProtocolException ||
        msg.contains("reset", ignoreCase = true) ||
        msg.contains("EOF", ignoreCase = true) ||
        msg.contains("STREAM", ignoreCase = true) ||
        msg.contains("connect", ignoreCase = true)
      if (worthFallback) {
        executeCallOnce(http1FallbackClient, request, maxBytes)
      } else {
        throw e
      }
    }
  }

  private suspend fun executeCallOnce(
    targetClient: OkHttpClient,
    request: Request,
    maxBytes: Int,
  ): HttpResponsePayload = suspendCancellableCoroutine { cont ->
    val call = targetClient.newCall(request)
    cont.invokeOnCancellation { runCatching { call.cancel() } }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        try {
          response.use { resp ->
            val bytes = resp.body?.byteStream()?.let { readBoundedBytes(it, maxBytes) } ?: ByteArray(0)
            val payload = HttpResponsePayload(
              code = resp.code,
              contentType = resp.header("Content-Type"),
              finalUrl = resp.request.url.toString(),
              bytes = bytes,
            )
            if (cont.isActive) cont.resume(payload)
          }
        } catch (oom: OutOfMemoryError) {
          if (cont.isActive) cont.resumeWithException(IllegalStateException("页面过大已跳过", oom))
        } catch (t: Throwable) {
          if (cont.isActive) cont.resumeWithException(t)
        }
      }
    })
  }

  /**
   * 精准识别真正的安全验证/登录拦截页，避免将正常包含登录弹窗/页脚脚本的 200 书源误判为“需要验证”。
   * - HTTP 401/403/429/503：明确判定需登录或站点防护验证
   * - HTTP 200：仅在确认为独立质询/登录拦截短页（而非正常含大量书籍/章节链接的页面）时才触发
   */
  internal fun detectVerificationReason(statusCode: Int, body: String): String? {
    if (statusCode in setOf(401, 403, 429, 503)) {
      return when (statusCode) {
        401 -> "该书源需要登录后访问 (HTTP 401)"
        403 -> "站点拦截了请求，请打开内置网页同步会话或完成验证 (HTTP 403)"
        429 -> "请求过于频繁，请打开网页稍候或完成验证 (HTTP 429)"
        else -> "站点开启了访问检测，请打开网页同步会话后重试 (HTTP 503)"
      }
    }
    if (body.isBlank() || body.length > 65_000) return null
    val trimmed = body.trimStart()
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) return null
    val head = trimmed.take(10_000).lowercase()

    // 明确的 Cloudflare / WAF 全页拦截特征（排除仅在底部脚本注释中偶然出现的情况：若页面已有大量超链接，说明已正常输出内容）
    val linkCount = head.split("<a ").size - 1
    val strictWafMarkers = listOf(
      "just a moment...",
      "cf-browser-verification",
      "cf-challenge",
      "challenge-platform",
      "verify you are human",
      "checking your browser",
      "ddos-guard",
    )
    if (linkCount < 14 && strictWafMarkers.any { head.contains(it) }) {
      return "站点开启了人机安全验证，请手动完成后重试"
    }

    // 检查 <title> 是否明确就是安全验证页或独立登录页
    val titleLower = Regex("<title[^>]*>([\\s\\S]{0,120}?)</title>", RegexOption.IGNORE_CASE)
      .find(head)?.groupValues?.get(1)?.trim().orEmpty()
    val titleIsVerify = listOf("人机验证", "安全验证", "请验证", "访问验证", "just a moment", "attention required")
      .any { titleLower.contains(it) }
    if (titleIsVerify) {
      return "站点开启了安全验证，请打开内置网页手动完成后重试"
    }

    if (body.length < 10_000 && linkCount < 10 &&
      head.contains("type=\"password\"") &&
      (head.contains("请先登录") || head.contains("登录后") || head.contains("会员登录") || titleLower.contains("登录"))
    ) {
      return "该页面需要登录账号后才能继续浏览"
    }
    return null
  }

  private fun applyDefaultBrowserHeaders(builder: Request.Builder, existing: Map<String, String>) {
    fun hasHeader(name: String) = existing.keys.any { it.equals(name, ignoreCase = true) }
    if (!hasHeader("Accept")) {
      builder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
    }
    if (!hasHeader("Accept-Language")) {
      builder.header("Accept-Language", "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7")
    }
    if (!hasHeader("Upgrade-Insecure-Requests")) {
      builder.header("Upgrade-Insecure-Requests", "1")
    }
  }

  internal fun parseLegadoUrlOptionJson(rawOpt: String): JsonObject? {
    val trimmed = rawOpt.trim()
    if (!trimmed.startsWith("{")) return null
    // 先走 strictJson：防止 lenientJson 把 `{method:'POST'}` 静默解析为带字面单引号的 `"'POST'"`
    runCatching { strictJson.parseToJsonElement(trimmed).jsonObject }.getOrNull()?.let { return it }
    val jsConverted = LegadoJsRuntime.jsObjectLiteralToJson(trimmed)
    if (jsConverted != null) {
      runCatching { strictJson.parseToJsonElement(jsConverted).jsonObject }.getOrNull()?.let { return it }
    }
    return runCatching { lenientJson.parseToJsonElement(trimmed).jsonObject }.getOrNull()
  }

  private fun extractOptionBody(el: JsonElement?): String? = when (el) {
    null, is JsonNull -> null
    is JsonPrimitive -> el.contentOrNull
    is JsonObject, is JsonArray -> el.toString()
  }

  private fun extractOptionHeaders(el: JsonElement?): Map<String, String> = when (el) {
    is JsonObject -> el.mapNotNull { (k, v) ->
      val value = (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
      k to value
    }.toMap()
    is JsonPrimitive -> el.contentOrNull?.let { s ->
      parseLegadoUrlOptionJson(s)?.let { extractOptionHeaders(it) }
    }.orEmpty()
    else -> emptyMap()
  }

  private fun escapeJsonString(raw: String): String = buildString(raw.length + 4) {
    for (c in raw) {
      when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> append(c)
      }
    }
  }

  private suspend fun executeLegadoRequest(
    rawUrl: String,
    source: LegadoBookSource,
    baseHeaders: Map<String, String>,
    key: String = "",
    page: Int = 1,
    allowWebView: Boolean = false,
    webJs: String? = null,
    maxBytes: Int = MAX_TEXT_BODY_BYTES,
    detectVerification: Boolean = false,
    vars: MutableMap<String, String> = mutableMapOf(),
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    isBulk: Boolean = false,
  ): Pair<String, String> {
    var working = rawUrl.trim()
    if (working.contains("@get:", ignoreCase = true)) {
      working = getRuleRegex.replace(working) { m -> vars[m.groupValues[1].trim()].orEmpty() }
    }

    // 若 URL 本身由单段或多段 @js: / <js> 动态拼接
    val urlStages = splitRuleStages(working)
    if (urlStages.any { it is RuleStage.Js }) {
      var cur = ""
      for (stage in urlStages) {
        cur = when (stage) {
          is RuleStage.Rule -> stage.expr.replace("{{key}}", key).replace("{{page}}", page.toString())
          is RuleStage.Js -> LegadoJsRuntime.eval(
            script = stage.code,
            source = source,
            result = cur,
            baseUrl = source.bookSourceUrl,
            key = key,
            page = page,
            vars = vars,
            book = book,
            chapter = chapter,
            isBulk = isBulk,
            host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
          ).trim().ifBlank { cur }
        }
      }
      if (cur.isNotBlank()) working = cur
    }

    var urlPart = working
    var method = "GET"
    var postBody: String? = null
    var charsetName = "UTF-8"
    var wantsWebView = false
    val extraHeaders = LinkedHashMap(baseHeaders)

    val optIdx = urlPart.indexOf(",{")
    if (optIdx > 0) {
      val optJson = urlPart.substring(optIdx + 1)
      urlPart = urlPart.substring(0, optIdx)
      parseLegadoUrlOptionJson(optJson)?.let { obj ->
        obj["method"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { method = it }
        extractOptionBody(obj["body"])?.let { postBody = it }
        obj["charset"]?.jsonPrimitive?.contentOrNull?.let { charsetName = it }
        obj["webView"]?.jsonPrimitive?.contentOrNull?.let {
          wantsWebView = it.equals("true", true) || it == "1"
        }
        extractOptionHeaders(obj["headers"]).forEach { (k, v) -> extraHeaders[k] = v }
      }
    }

    val safeCharset = runCatching {
      Charset.forName(if (charsetName.lowercase() in setOf("gbk", "gb2312")) "GB18030" else charsetName)
    }.getOrDefault(Charsets.UTF_8)
    val encodedKey = URLEncoder.encode(key, safeCharset.name())

    val evalUrlTemplate: (String, Boolean) -> String = { tpl, isJsonBody ->
      templateRegex.replace(tpl) { m ->
        val inner = m.groupValues[1].trim()
        when {
          inner == "key" -> if (isJsonBody) escapeJsonString(key) else encodedKey
          inner == "page" -> page.toString()
          inner == "baseUrl" -> source.bookSourceUrl
          inner.startsWith("@get:", true) -> {
            val k = inner.removePrefix("@get:").removePrefix("@GET:").trim().trim('{', '}')
            vars[k].orEmpty()
          }
          else -> LegadoJsRuntime.eval(
            script = inner,
            source = source,
            result = key,
            baseUrl = source.bookSourceUrl,
            key = key,
            page = page,
            vars = vars,
            book = book,
            chapter = chapter,
            isBulk = isBulk,
            host = createHostBridge(source, book = book, chapter = chapter, vars = vars, isBulk = isBulk),
          )
        }
      }
    }

    urlPart = evalUrlTemplate(urlPart, false)
    urlPart = urlPart.replace("searchKey", encodedKey).replace("searchPage", page.toString())

    if (urlPart.startsWith("data:", true)) {
      return decodeDataUri(urlPart) to source.bookSourceUrl
    }

    val fullUrl = splitLegadoUrlOption(resolveUrl(source.bookSourceUrl, urlPart)).first
    if (!fullUrl.startsWith("http://") && !fullUrl.startsWith("https://")) {
      throw IllegalArgumentException("无效请求地址")
    }

    if (wantsWebView && allowWebView && method == "GET" && appContext != null) {
      WebViewFetcher.fetchRenderedHtml(appContext, fullUrl, extraHeaders, webJs)?.let { (rendered, rUrl) ->
        syncWebViewCookies(rUrl, fullUrl, source.bookSourceUrl)
        // 对标 Legado：始终先交给规则解析器解析，只有解析结果为空时再由上层决定是否提示验证
        return rendered to rUrl
      }
    }

    val useCookie = source.enabledCookieJar != false
    if (method == "POST") {
      val contentTypeHeader = extraHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
      val rawBodyStr = postBody.orEmpty()
      val isJsonPost = contentTypeHeader?.contains("json", true) == true || rawBodyStr.trimStart().startsWith("{")
      val resolvedRawBody = evalUrlTemplate(rawBodyStr, isJsonPost)
      val text = executePostText(
        url = fullUrl,
        resolvedBody = resolvedRawBody,
        headers = extraHeaders,
        charsetName = charsetName,
        useCookie = useCookie,
        maxBytes = maxBytes,
        sourceNameForVerify = if (detectVerification) source.bookSourceName else null,
      )
      return text to fullUrl
    }

    val builder = Request.Builder()
      .url(fullUrl)
      .header("User-Agent", sanitizeHeaderValue(extraHeaders["User-Agent"]) ?: DEFAULT_USER_AGENT)
    applyDefaultBrowserHeaders(builder, extraHeaders)
    extraHeaders.forEach { (k, v) ->
      if (!k.equals("User-Agent", ignoreCase = true) && (useCookie || !k.equals("Cookie", true))) {
        val safeVal = if (k.equals("Referer", true)) sanitizeReferer(v) else sanitizeHeaderValue(v)
        if (safeVal != null) runCatching { builder.header(k, safeVal) }
      }
    }
    if (useCookie && !extraHeaders.keys.any { it.equals("Cookie", true) } && appContext != null) {
      val jarCookies = cookieJar.cookieHeaderFor(fullUrl)
      val wvCookies = WebViewFetcher.getCookieHeader(fullUrl).orEmpty()
      val merged = listOf(jarCookies, wvCookies).filter { it.isNotBlank() }.distinct().joinToString("; ")
      if (merged.isNotBlank()) runCatching { builder.header("Cookie", merged) }
    }

    val payload = executeCallCancellable(builder.build(), maxBytes)
    val detected = detectCharset(payload.contentType, payload.bytes, charsetName)
    val text = String(payload.bytes, detected)

    // ★ 对标 Legado 宽容策略 + 静默 WebView 自动降级：
    // 1) 若非 2xx 但返回了有效 JSON 或大型正常 HTML 页面（不少书源返回 403/503 仍附带完整内容），先放行给规则解析；
    // 2) 若遇到 403/429/503（如 OkHttp TLS 指纹被 WAF 拦截或透明 JS Cookie 校验），优先用后台静默 WebView 渲染一次并回写 Cookie；
    // 3) 只有静默 WebView 仍无法拿到干净正文且确认为人机/登录拦截时，才提示用户手动验证。
    if (payload.code !in 200..299) {
      val trimmedBody = text.trimStart()
      val looksLikeUsablePayload = (trimmedBody.startsWith("{") || trimmedBody.startsWith("[")) ||
        (text.length > 10_000 && detectVerificationReason(200, text) == null)
      if (looksLikeUsablePayload) {
        return text to payload.finalUrl
      }

      if (allowWebView && !isBulk && appContext != null && payload.code in setOf(403, 429, 503)) {
        val renderedPair = runCatching {
          WebViewFetcher.fetchRenderedHtml(appContext, payload.finalUrl, extraHeaders, webJs)
        }.getOrNull()
        if (renderedPair != null && renderedPair.first.length > 300) {
          syncWebViewCookies(renderedPair.second, payload.finalUrl, source.bookSourceUrl)
          val stillBlocked = detectVerificationReason(200, renderedPair.first) != null
          if (!stillBlocked) {
            return renderedPair.first to renderedPair.second
          }
        }
      }

      if (detectVerification) {
        detectVerificationReason(payload.code, text)?.let { reason ->
          throw SourceVerificationRequiredException(
            targetUrl = source.loginUrl?.takeIf { payload.code == 401 && it.startsWith("http") } ?: payload.finalUrl,
            sourceName = source.bookSourceName,
            statusCode = payload.code,
            message = reason,
          )
        }
      }
      throw IllegalStateException("HTTP ${payload.code}")
    }
    return text to payload.finalUrl
  }

  private suspend fun executeGetText(
    url: String,
    headers: Map<String, String>,
    useCookie: Boolean,
    maxBytes: Int = MAX_TEXT_BODY_BYTES,
  ): String {
    val builder = Request.Builder()
      .url(url)
      .header("User-Agent", sanitizeHeaderValue(headers["User-Agent"]) ?: DEFAULT_USER_AGENT)
    applyDefaultBrowserHeaders(builder, headers)
    headers.forEach { (k, v) ->
      if (!k.equals("User-Agent", ignoreCase = true) && (useCookie || !k.equals("Cookie", true))) {
        val safeVal = if (k.equals("Referer", true)) sanitizeReferer(v) else sanitizeHeaderValue(v)
        if (safeVal != null) runCatching { builder.header(k, safeVal) }
      }
    }
    val payload = executeCallCancellable(builder.build(), maxBytes)
    if (payload.code !in 200..299) throw IllegalStateException("HTTP ${payload.code}")
    val charset = detectCharset(payload.contentType, payload.bytes, "UTF-8")
    return String(payload.bytes, charset)
  }

  private fun executeGetResultSync(
    url: String,
    headers: Map<String, String>,
    useCookie: Boolean,
    maxBytes: Int = MAX_BULK_SEARCH_BYTES,
    charsetHint: String = "UTF-8",
  ): LegadoJsRuntime.HttpResult {
    val builder = Request.Builder()
      .url(url)
      .header("User-Agent", sanitizeHeaderValue(headers["User-Agent"]) ?: DEFAULT_USER_AGENT)
    applyDefaultBrowserHeaders(builder, headers)
    headers.forEach { (k, v) ->
      if (!k.equals("User-Agent", ignoreCase = true) && (useCookie || !k.equals("Cookie", true))) {
        val safeVal = if (k.equals("Referer", true)) sanitizeReferer(v) else sanitizeHeaderValue(v)
        if (safeVal != null) runCatching { builder.header(k, safeVal) }
      }
    }
    if (useCookie && !headers.keys.any { it.equals("Cookie", true) } && appContext != null) {
      val jarCookies = cookieJar.cookieHeaderFor(url)
      val wvCookies = WebViewFetcher.getCookieHeader(url).orEmpty()
      val merged = listOf(jarCookies, wvCookies).filter { it.isNotBlank() }.distinct().joinToString("; ")
      if (merged.isNotBlank()) runCatching { builder.header("Cookie", merged) }
    }
    client.newCall(builder.build()).execute().use { resp ->
      val bytes = resp.body?.byteStream()?.let { readBoundedBytes(it, maxBytes) } ?: ByteArray(0)
      val charset = detectCharset(resp.header("Content-Type"), bytes, charsetHint)
      val respHeaders = LinkedHashMap<String, String>()
      for (i in 0 until resp.headers.size) {
        respHeaders[resp.headers.name(i)] = resp.headers.value(i)
      }
      return LegadoJsRuntime.HttpResult(
        body = String(bytes, charset),
        url = resp.request.url.toString(),
        code = resp.code,
        headers = respHeaders,
      )
    }
  }

  private fun buildPostRequest(
    url: String,
    resolvedBody: String,
    headers: Map<String, String>,
    charsetName: String,
    useCookie: Boolean,
  ): Request {
    val safeCharset = runCatching {
      Charset.forName(if (charsetName.lowercase() in setOf("gbk", "gb2312")) "GB18030" else charsetName)
    }.getOrDefault(Charsets.UTF_8)
    val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
    val reqBody = when {
      contentType?.contains("json", true) == true || resolvedBody.trimStart().startsWith("{") -> {
        resolvedBody.toRequestBody("application/json; charset=$charsetName".toMediaTypeOrNull())
      }
      resolvedBody.contains("=") -> {
        val form = FormBody.Builder(safeCharset)
        resolvedBody.split("&").forEach { pair ->
          val eq = pair.indexOf('=')
          if (eq > 0) {
            runCatching { form.addEncoded(pair.substring(0, eq), pair.substring(eq + 1)) }
              .onFailure { form.add(pair.substring(0, eq), pair.substring(eq + 1)) }
          }
        }
        form.build()
      }
      else -> resolvedBody.toRequestBody((contentType ?: "application/x-www-form-urlencoded; charset=$charsetName").toMediaTypeOrNull())
    }
    val builder = Request.Builder()
      .url(url)
      .header("User-Agent", sanitizeHeaderValue(headers["User-Agent"]) ?: DEFAULT_USER_AGENT)
      .post(reqBody)
    applyDefaultBrowserHeaders(builder, headers)
    headers.forEach { (k, v) ->
      if (!k.equals("User-Agent", ignoreCase = true) && (useCookie || !k.equals("Cookie", true))) {
        val safeVal = if (k.equals("Referer", true)) sanitizeReferer(v) else sanitizeHeaderValue(v)
        if (safeVal != null) runCatching { builder.header(k, safeVal) }
      }
    }
    if (useCookie && !headers.keys.any { it.equals("Cookie", true) } && appContext != null) {
      val jarCookies = cookieJar.cookieHeaderFor(url)
      val wvCookies = WebViewFetcher.getCookieHeader(url).orEmpty()
      val merged = listOf(jarCookies, wvCookies).filter { it.isNotBlank() }.distinct().joinToString("; ")
      if (merged.isNotBlank()) runCatching { builder.header("Cookie", merged) }
    }
    return builder.build()
  }

  private suspend fun executePostText(
    url: String,
    resolvedBody: String,
    headers: Map<String, String>,
    charsetName: String,
    useCookie: Boolean,
    maxBytes: Int = MAX_TEXT_BODY_BYTES,
    sourceNameForVerify: String? = null,
  ): String {
    val req = buildPostRequest(url, resolvedBody, headers, charsetName, useCookie)
    val payload = executeCallCancellable(req, maxBytes)
    val charset = detectCharset(payload.contentType, payload.bytes, charsetName)
    val text = String(payload.bytes, charset)
    if (payload.code !in 200..299) {
      val trimmed = text.trimStart()
      val looksUsable = (trimmed.startsWith("{") || trimmed.startsWith("[")) ||
        (text.length > 8_000 && detectVerificationReason(200, text) == null)
      if (looksUsable) return text
      if (sourceNameForVerify != null) {
        detectVerificationReason(payload.code, text)?.let { reason ->
          throw SourceVerificationRequiredException(payload.finalUrl, sourceNameForVerify, payload.code, reason)
        }
      }
      throw IllegalStateException("HTTP ${payload.code}")
    }
    return text
  }

  private fun executePostResultSync(
    url: String,
    resolvedBody: String,
    headers: Map<String, String>,
    charsetName: String,
    useCookie: Boolean,
    maxBytes: Int = MAX_BULK_SEARCH_BYTES,
  ): LegadoJsRuntime.HttpResult {
    val req = buildPostRequest(url, resolvedBody, headers, charsetName, useCookie)
    client.newCall(req).execute().use { resp ->
      val bytes = resp.body?.byteStream()?.let { readBoundedBytes(it, maxBytes) } ?: ByteArray(0)
      val charset = detectCharset(resp.header("Content-Type"), bytes, charsetName)
      val respHeaders = LinkedHashMap<String, String>()
      for (i in 0 until resp.headers.size) {
        respHeaders[resp.headers.name(i)] = resp.headers.value(i)
      }
      return LegadoJsRuntime.HttpResult(
        body = String(bytes, charset),
        url = resp.request.url.toString(),
        code = resp.code,
        headers = respHeaders,
      )
    }
  }

  private fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_TEXT_BODY_BYTES): ByteArray {
    val buffer = ByteArray(8192)
    val out = ByteArrayOutputStream()
    var total = 0
    while (true) {
      val read = input.read(buffer)
      if (read <= 0) break
      val toWrite = read.coerceAtMost(maxBytes - total)
      out.write(buffer, 0, toWrite)
      total += toWrite
      if (total >= maxBytes) break
    }
    return out.toByteArray()
  }

  private fun detectCharset(contentType: String?, bytes: ByteArray, hint: String): Charset {
    val headerMatch = contentType?.let {
      Regex("charset=([A-Za-z0-9\\-_]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
    }
    val candidate = headerMatch ?: run {
      val head = String(bytes, 0, bytes.size.coerceAtMost(2048), Charsets.ISO_8859_1)
      Regex("charset=[\"']?([A-Za-z0-9\\-_]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
    } ?: hint
    val normalized = when (candidate.lowercase()) {
      "gbk", "gb2312", "gb18030" -> "GB18030"
      else -> candidate
    }
    return runCatching { Charset.forName(normalized) }.getOrDefault(Charsets.UTF_8)
  }

  private fun parseHeaderMap(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    val obj = parseLegadoUrlOptionJson(raw) ?: return emptyMap()
    return obj.mapNotNull { (k, v) ->
      (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
    }.toMap()
  }

  internal fun splitLegadoUrlOption(raw: String): Pair<String, String> {
    val idx = raw.indexOf(",{")
    return if (idx > 0) raw.substring(0, idx).trim() to raw.substring(idx) else raw to ""
  }

  internal fun resolveUrl(baseUrl: String, relative: String): String {
    val trimmed = relative.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("javascript:", true) || trimmed == "#") return ""
    // ★ 修复 HTTP 404：先剥离 Legado URL 末尾的 `,{"method":...,"headers":...}` 参数，再执行 URI.resolve，最后原样拼回
    val (relUrl, optSuffix) = splitLegadoUrlOption(trimmed)
    if (relUrl.isEmpty()) return ""
    val resolved = when {
      relUrl.startsWith("http://") || relUrl.startsWith("https://") -> relUrl
      relUrl.startsWith("//") -> "https:$relUrl"
      else -> {
        // 剥离 Legado 书源去重用的 `#🎃` / `#备注` fragment，防止 URI() 抛出 URISyntaxException
        val cleanBase = splitLegadoUrlOption(baseUrl.trim()).first.substringBefore('#')
        runCatching { URI(cleanBase).resolve(relUrl.replace(" ", "%20")).toString() }
          .getOrElse {
            if (relUrl.startsWith("/")) {
              val b = runCatching { URI(cleanBase) }.getOrNull()
              if (b != null && !b.host.isNullOrBlank()) {
                val port = if (b.port > 0) ":${b.port}" else ""
                "${b.scheme ?: "https"}://${b.host}$port$relUrl"
              } else relUrl
            } else relUrl
          }
      }
    }
    return resolved + optSuffix
  }

  // endregion
}
