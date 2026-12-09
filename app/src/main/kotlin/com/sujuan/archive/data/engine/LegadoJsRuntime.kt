package com.sujuan.archive.data.engine

import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.SourceVerificationRequiredException
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 基于 Mozilla Rhino 的 Legado 3.0 高兼容 JavaScript 执行沙箱（v3）。
 *
 * 关键增强：
 * - 共享只读密封标准原型（`sealedSharedScope`），高并发内存分配仅 ~4KB/次。
 * - 网络请求（`java.ajax` / `java.get` / `java.post` / `java.connect`）期间自动暂停/顺延指令超时看门狗，
 *   彻底解决书源在 JS 中请求接口后刚返回就被误杀为空的「0 章」顽疾。
 * - 自动将 JS `NativeArray` / `NativeObject` 返回值通过 `JSON.stringify` 序列化（不再变成 `"[object Object]"`）。
 * - 注入完整 `book`、`chapter`、`title`、`source`、`cookie`、`cache`、`java` 上下文与跨阶段变量持久化。
 * - 全部 Kotlin 多参方法补齐 `@JvmOverloads` 与 Rhino Map 兼容，修复 `java.get(url)` / `java.post(url, body)` / `cache.put(k, v)` 找不到方法的问题。
 * - 内置 AES/DES 对称加解密（`createSymmetricCrypto`、`aesDecodeToString`、`aesBase64DecodeToString` 等）、SHA1/SHA256/HMAC、Hex/Base64/GBK、`atob`/`btoa`。
 */
object LegadoJsRuntime {

  private val sharedCache = ConcurrentHashMap<String, String>()
  private val memoryCache = ConcurrentHashMap<String, String>()
  private val sourceVariables = ConcurrentHashMap<String, String>()
  private val sourceKvStore = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
  private val sourceLoginHeaders = ConcurrentHashMap<String, String>()
  private val bookCustomVars = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
  private val lastErrorHolder = ThreadLocal<String?>()

  private const val DEFAULT_SINGLE_TIMEOUT_MS = 6_000L
  private const val DEFAULT_BULK_TIMEOUT_MS = 1_800L
  private const val MAX_IO_BONUS_MS = 14_000L

  private class TimeoutContext(
    factory: ContextFactory,
    @Volatile var deadlineMs: Long,
    var grantedIoBonusMs: Long = 0L,
  ) : Context(factory)

  private val safeFactory = object : ContextFactory() {
    override fun makeContext(): Context {
      val cx = TimeoutContext(this, System.currentTimeMillis() + DEFAULT_SINGLE_TIMEOUT_MS)
      cx.optimizationLevel = -1
      cx.languageVersion = Context.VERSION_ES6
      cx.instructionObserverThreshold = 10_000
      return cx
    }

    override fun observeInstructionCount(cx: Context?, instructionCount: Int) {
      val tcx = cx as? TimeoutContext ?: return
      if (System.currentTimeMillis() > tcx.deadlineMs) {
        throw JsTimeoutError("JS 脚本执行超时")
      }
    }
  }

  /** 全局唯一只读密封标准原型，所有并发书源共享 */
  private val sealedSharedScope: ScriptableObject by lazy {
    val cx = safeFactory.enterContext()
    try {
      cx.initSafeStandardObjects(null, true)
    } finally {
      Context.exit()
    }
  }

  private class JsTimeoutError(msg: String) : Error(msg)

  interface HostBridge {
    fun httpGet(url: String, headers: Map<String, String>): HttpResult
    fun httpPost(url: String, body: String, headers: Map<String, String>): HttpResult
    fun httpRequestLegado(rawUrl: String): HttpResult
    fun webViewGet(html: String?, url: String?, js: String?): String
    fun getCookie(url: String): String
    fun setCookie(url: String, cookie: String)
    fun removeCookie(url: String)
    fun evalRuleString(content: String, rule: String, baseUrl: String): String
    fun evalRuleList(content: String, rule: String, baseUrl: String): List<String>
    fun evalRuleElements(content: String, rule: String, baseUrl: String): List<Element>
  }

  data class HttpResult(
    val body: String,
    val url: String,
    val code: Int = 200,
    val headers: Map<String, String> = emptyMap(),
  )

  fun consumeLastError(): String? = lastErrorHolder.get().also { lastErrorHolder.remove() }

  fun getBookVars(bookKey: String): MutableMap<String, String> =
    bookCustomVars.computeIfAbsent(bookKey) { ConcurrentHashMap() }

  /** 在执行同步网络 I/O 前后自动补偿指令超时看门狗，防止慢接口触发误超时 */
  private inline fun <T> runIoWithDeadlinePause(block: () -> T): T {
    val tcx = Context.getCurrentContext() as? TimeoutContext
    val start = System.currentTimeMillis()
    return try {
      block()
    } finally {
      if (tcx != null) {
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
        val allow = (MAX_IO_BONUS_MS - tcx.grantedIoBonusMs).coerceAtLeast(0L)
        val add = elapsed.coerceAtMost(allow)
        tcx.grantedIoBonusMs += add
        tcx.deadlineMs += add
      }
    }
  }

  /**
   * 执行一段 Legado JS 表达式/脚本并返回字符串结果。
   * 若脚本返回 JS 数组或普通对象，自动转为 JSON 字符串，以便后续 JSONPath / 列表规则直接解析。
   */
  fun eval(
    script: String,
    source: LegadoBookSource,
    result: Any?,
    baseUrl: String,
    src: String = "",
    key: String = "",
    page: Int = 1,
    vars: MutableMap<String, String> = mutableMapOf(),
    book: BookItem? = null,
    chapter: ChapterItem? = null,
    isBulk: Boolean = false,
    host: HostBridge? = null,
  ): String {
    val trimmed = script.trim()
    if (trimmed.isEmpty()) return result?.toString().orEmpty()
    if (trimmed.length > 128_000) return ""

    val cx = safeFactory.enterContext() as TimeoutContext
    cx.deadlineMs = System.currentTimeMillis() + if (isBulk) DEFAULT_BULK_TIMEOUT_MS else DEFAULT_SINGLE_TIMEOUT_MS
    cx.grantedIoBonusMs = 0L

    return try {
      val scope: Scriptable = cx.newObject(sealedSharedScope).apply {
        prototype = sealedSharedScope
        parentScope = null
      }

      val sourceProxy = SourceProxy(source)
      val cookieProxy = CookieProxy(host)
      val cacheProxy = CacheProxy()
      val bookProxy = BookProxy(book, vars)
      val chapterProxy = ChapterProxy(chapter, vars)
      val javaProxy = JavaProxy(
        initialContent = src.ifEmpty { result?.toString().orEmpty() },
        baseUrl = baseUrl,
        vars = vars,
        source = source,
        book = book,
        host = host,
        isBulk = isBulk,
      )

      ScriptableObject.putProperty(scope, "result", Context.javaToJS(result ?: "", scope))
      ScriptableObject.putProperty(scope, "baseUrl", Context.javaToJS(baseUrl, scope))
      ScriptableObject.putProperty(scope, "src", Context.javaToJS(src.ifEmpty { result?.toString().orEmpty() }, scope))
      ScriptableObject.putProperty(scope, "key", Context.javaToJS(key, scope))
      ScriptableObject.putProperty(scope, "page", Context.javaToJS(page, scope))
      ScriptableObject.putProperty(scope, "title", Context.javaToJS(chapter?.title ?: book?.title.orEmpty(), scope))
      ScriptableObject.putProperty(scope, "source", Context.javaToJS(sourceProxy, scope))
      ScriptableObject.putProperty(scope, "cookie", Context.javaToJS(cookieProxy, scope))
      ScriptableObject.putProperty(scope, "cache", Context.javaToJS(cacheProxy, scope))
      ScriptableObject.putProperty(scope, "book", Context.javaToJS(bookProxy, scope))
      ScriptableObject.putProperty(scope, "chapter", Context.javaToJS(chapterProxy, scope))
      ScriptableObject.putProperty(scope, "java", Context.javaToJS(javaProxy, scope))

      // 注入常见浏览器/ES 全局辅助（atob / btoa / String.prototype.replaceAll / console）
      cx.evaluateString(scope, POLYFILL_JS, "polyfill.js", 1, null)

      val jsLib = source.jsLib?.trim()
      if (!jsLib.isNullOrEmpty() && jsLib.length < 48_000 && !jsLib.startsWith("{") && !jsLib.startsWith("http")) {
        runCatching { cx.evaluateString(scope, jsLib, "jsLib", 1, null) }
      }

      val evaluated = cx.evaluateString(scope, trimmed, "legado_rule.js", 1, null)
      lastErrorHolder.remove()
      jsValueToString(cx, scope, evaluated)
    } catch (ve: SourceVerificationRequiredException) {
      throw ve
    } catch (we: org.mozilla.javascript.WrappedException) {
      val wrapped = we.wrappedException
      if (wrapped is SourceVerificationRequiredException) throw wrapped
      lastErrorHolder.set(wrapped?.message?.take(140) ?: we.message?.take(140) ?: "JS 异常")
      ""
    } catch (e: JsTimeoutError) {
      lastErrorHolder.set(e.message)
      ""
    } catch (_: OutOfMemoryError) {
      lastErrorHolder.set("JS 内存不足")
      ""
    } catch (_: StackOverflowError) {
      lastErrorHolder.set("JS 递归过深")
      ""
    } catch (t: Throwable) {
      val cause = t.cause
      if (cause is SourceVerificationRequiredException) throw cause
      lastErrorHolder.set(t.message?.take(140) ?: t.javaClass.simpleName)
      ""
    } finally {
      runCatching { Context.exit() }
    }
  }

  /** 将任意 JS 对象字面量（支持单引号与未加引号键名）安全转为标准 JSON 字符串 */
  fun jsObjectLiteralToJson(literal: String): String? {
    val trimmed = literal.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
    val cx = safeFactory.enterContext() as TimeoutContext
    cx.deadlineMs = System.currentTimeMillis() + 500L
    return try {
      val scope: Scriptable = cx.newObject(sealedSharedScope).apply {
        prototype = sealedSharedScope
        parentScope = null
      }
      val obj = cx.evaluateString(scope, "($trimmed)", "opt_literal.js", 1, null)
      val json = NativeJSON.stringify(cx, scope, obj, null, null)
      Context.toString(json).takeIf { it.startsWith("{") || it.startsWith("[") }
    } catch (_: Throwable) {
      null
    } finally {
      runCatching { Context.exit() }
    }
  }

  private fun jsValueToString(cx: Context, scope: Scriptable, value: Any?): String {
    if (value == null || value is Undefined) return ""
    val unwrapped = Context.jsToJava(value, Any::class.java)
    if (value is NativeArray || value is NativeObject) {
      val serialized = runCatching {
        Context.toString(NativeJSON.stringify(cx, scope, value, null, null))
      }.getOrNull()
      if (!serialized.isNullOrBlank() && serialized != "undefined" && serialized != "null") {
        return serialized
      }
    }
    if (unwrapped is List<*>) {
      val jsonItems = unwrapped.map { item ->
        when (item) {
          null -> "null"
          is Element -> quoteJson(item.outerHtml())
          is Map<*, *> -> mapToJson(item)
          else -> quoteJson(item.toString())
        }
      }
      return "[${jsonItems.joinToString(",")}]"
    }
    if (unwrapped is Map<*, *>) {
      return mapToJson(unwrapped)
    }
    if (unwrapped is Element) {
      return unwrapped.outerHtml()
    }
    val s = Context.toString(value)
    return if (s == "undefined" || s == "null") "" else s
  }

  private fun mapToJson(map: Map<*, *>): String {
    val entries = map.entries.mapNotNull { (k, v) ->
      val ks = k?.toString() ?: return@mapNotNull null
      val vs = when (v) {
        null -> "null"
        is Number, is Boolean -> v.toString()
        is Map<*, *> -> mapToJson(v)
        is List<*> -> "[${v.joinToString(",") { quoteJson(it?.toString().orEmpty()) }}]"
        else -> quoteJson(v.toString())
      }
      "${quoteJson(ks)}:$vs"
    }
    return "{${entries.joinToString(",")}}"
  }

  private fun quoteJson(raw: String): String {
    val sb = StringBuilder(raw.length + 2)
    sb.append('"')
    for (c in raw) {
      when (c) {
        '"' -> sb.append("\\\"")
        '\\' -> sb.append("\\\\")
        '\n' -> sb.append("\\n")
        '\r' -> sb.append("\\r")
        '\t' -> sb.append("\\t")
        else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
      }
    }
    sb.append('"')
    return sb.toString()
  }

  private fun toStringMap(raw: Any?): Map<String, String> {
    if (raw == null || raw is Undefined) return emptyMap()
    val out = LinkedHashMap<String, String>()
    when (raw) {
      is Map<*, *> -> raw.forEach { (k, v) ->
        if (k != null && v != null && v !is Undefined) out[k.toString()] = v.toString()
      }
      is Scriptable -> raw.ids.forEach { id ->
        val k = id?.toString() ?: return@forEach
        val v = raw.get(k, raw)
        if (v != null && v !== Scriptable.NOT_FOUND && v !is Undefined) {
          out[k] = Context.toString(v)
        }
      }
      is String -> {
        val json = jsObjectLiteralToJson(raw) ?: raw
        runCatching {
          BookSourceEngine.lenientJson.parseToJsonElement(json).let { el ->
            if (el is kotlinx.serialization.json.JsonObject) {
              el.forEach { (k, v) ->
                (v as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { out[k] = it }
              }
            }
          }
        }
      }
    }
    return out
  }

  private const val POLYFILL_JS = """
    if (typeof atob === 'undefined') {
      var atob = function(s) { return String(java.base64Decode(String(s || ''))); };
    }
    if (typeof btoa === 'undefined') {
      var btoa = function(s) { return String(java.base64Encode(String(s || ''))); };
    }
    if (typeof console === 'undefined') {
      var console = { log: function(m) { java.log(m); }, warn: function(m) { java.log(m); }, error: function(m) { java.log(m); } };
    }
    try {
      if (!String.prototype.replaceAll) {
        String.prototype.replaceAll = function(search, replacement) {
          if (search instanceof RegExp) return this.replace(search, replacement);
          return this.split(String(search)).join(String(replacement));
        };
      }
    } catch (_e) {}
  """

  class BookProxy(
    private val book: BookItem?,
    private val vars: MutableMap<String, String>,
  ) {
    @JvmField var name: String = book?.title.orEmpty()
    @JvmField var author: String = book?.author.orEmpty()
    @JvmField var bookUrl: String = book?.bookUrl.orEmpty()
    @JvmField var tocUrl: String = book?.tocUrl.orEmpty()
    @JvmField var origin: String = book?.sourceId.orEmpty()
    @JvmField var originName: String = book?.sourceName.orEmpty()
    @JvmField var intro: String = book?.description.orEmpty()
    @JvmField var coverUrl: String = book?.coverUrl.orEmpty()
    @JvmField var kind: String = book?.status.orEmpty()
    @JvmField var latestChapterTitle: String = book?.latestChapter.orEmpty()
    @JvmField var wordCount: String = book?.wordCount.orEmpty()
    @JvmField var durChapterIndex: Int = book?.lastReadChapterIndex ?: 0
    @JvmField var durChapterTitle: String = book?.lastReadChapterTitle.orEmpty()
    @JvmField var totalChapterNum: Int = book?.totalChapters ?: 0
    @JvmField var variable: String = vars["__book_variable__"].orEmpty()

    private fun store(): MutableMap<String, String> =
      if (book != null && book.id.isNotBlank()) getBookVars(book.id) else vars

    fun putVariable(key: String, value: Any?): String {
      val s = value?.toString().orEmpty()
      vars[key] = s
      store()[key] = s
      return s
    }

    fun getVariable(key: String): String =
      vars[key] ?: store()[key] ?: ""

    fun getCustomVariable(): String = getVariable("custom")
    fun putCustomVariable(value: Any?) { putVariable("custom", value) }
    fun setUseHtml(use: Boolean) {}
  }

  class ChapterProxy(
    private val chapter: ChapterItem?,
    private val vars: MutableMap<String, String>,
  ) {
    @JvmField var title: String = chapter?.title.orEmpty()
    @JvmField var url: String = chapter?.url.orEmpty()
    @JvmField var index: Int = chapter?.index ?: 0
    @JvmField var bookUrl: String = ""
    @JvmField var variable: String = ""

    fun putVariable(key: String, value: Any?): String {
      val s = value?.toString().orEmpty()
      vars["ch:$key"] = s
      vars[key] = s
      return s
    }

    fun getVariable(key: String): String = vars["ch:$key"] ?: vars[key].orEmpty()
  }

  class SourceProxy(private val src: LegadoBookSource) {
    @JvmField val bookSourceUrl: String = src.bookSourceUrl
    @JvmField val bookSourceName: String = src.bookSourceName
    @JvmField val bookSourceGroup: String = src.bookSourceGroup.orEmpty()
    @JvmField val bookSourceComment: String = src.bookSourceComment.orEmpty()
    @JvmField val loginUrl: String = src.loginUrl.orEmpty()
    @JvmField val header: String = src.header.orEmpty()

    private fun kv() = sourceKvStore.computeIfAbsent(src.bookSourceUrl) { ConcurrentHashMap() }

    fun getKey(): String = src.bookSourceUrl
    fun getTag(): String = src.bookSourceName
    fun getVariable(): String = sourceVariables[src.bookSourceUrl].orEmpty()
    fun setVariable(v: String?) {
      if (v == null) sourceVariables.remove(src.bookSourceUrl)
      else sourceVariables[src.bookSourceUrl] = v.take(16_384)
    }
    fun put(key: String, value: Any?): String {
      val s = value?.toString().orEmpty()
      kv()[key] = s.take(8192)
      return s
    }
    fun get(key: String): String = kv()[key].orEmpty()
    fun getLoginInfo(): String = ""
    fun getLoginInfoMap(): Map<String, String> = emptyMap()
    fun getLoginHeader(): String = sourceLoginHeaders[src.bookSourceUrl] ?: src.header.orEmpty()
    fun getLoginHeaderMap(): Map<String, String> = toStringMap(getLoginHeader())
    fun putLoginHeader(headerStr: String?) {
      if (headerStr.isNullOrBlank()) sourceLoginHeaders.remove(src.bookSourceUrl)
      else sourceLoginHeaders[src.bookSourceUrl] = headerStr.take(8192)
    }
    fun removeLoginHeader() { sourceLoginHeaders.remove(src.bookSourceUrl) }
    fun getHeaderMap(): Map<String, String> = toStringMap(src.header)
    fun getHeaderMap(hasLoginHeader: Boolean): Map<String, String> =
      if (hasLoginHeader) toStringMap(src.header) + getLoginHeaderMap() else toStringMap(src.header)
  }

  class CookieProxy(private val host: HostBridge?) {
    fun getCookie(url: String): String = host?.getCookie(url).orEmpty()
    fun setCookie(url: String, cookie: String) { host?.setCookie(url, cookie) }
    fun removeCookie(url: String) { host?.removeCookie(url) }
    fun getKey(url: String, key: String): String {
      val all = getCookie(url)
      if (all.isBlank()) return ""
      return all.split(";").map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("=")
        .orEmpty()
    }
  }

  class CacheProxy {
    fun get(key: String): String? = sharedCache[key]
    @JvmOverloads
    fun put(key: String, value: Any?, saveTime: Int = 0) {
      if (value == null || value is Undefined) sharedCache.remove(key)
      else if (sharedCache.size < 512) sharedCache[key] = value.toString().take(32_768)
    }
    fun delete(key: String) {
      sharedCache.remove(key)
      memoryCache.remove(key)
    }
    fun getFromMemory(key: String): String? = memoryCache[key] ?: sharedCache[key]
    fun putMemory(key: String, value: Any?) {
      if (value == null || value is Undefined) memoryCache.remove(key)
      else if (memoryCache.size < 512) memoryCache[key] = value.toString().take(32_768)
    }
    fun deleteMemory(key: String) { memoryCache.remove(key) }
  }

  /** 对称加解密工具（兼容 Legado `java.createSymmetricCrypto(transformation, key, iv)`） */
  class SymmetricCryptoProxy(
    private val transformation: String,
    private val keyBytes: ByteArray,
    private val ivBytes: ByteArray?,
  ) {
    private val algorithm: String = transformation.substringBefore("/").uppercase().ifBlank { "AES" }

    private fun buildCipher(mode: Int): Cipher {
      val spec = SecretKeySpec(keyBytes, algorithm)
      val cipher = Cipher.getInstance(transformation)
      if (ivBytes != null && ivBytes.isNotEmpty() && !transformation.contains("ECB", ignoreCase = true)) {
        cipher.init(mode, spec, IvParameterSpec(ivBytes))
      } else {
        cipher.init(mode, spec)
      }
      return cipher
    }

    fun decryptStr(data: String?): String {
      if (data.isNullOrBlank()) return ""
      return runCatching {
        val cleaned = data.trim()
        val raw = if (cleaned.matches(Regex("^[0-9a-fA-F]+$")) && cleaned.length % 2 == 0) {
          hexToBytes(cleaned)
        } else {
          Base64.getMimeDecoder().decode(cleaned)
        }
        String(buildCipher(Cipher.DECRYPT_MODE).doFinal(raw), Charsets.UTF_8)
      }.getOrDefault("")
    }

    fun decryptStr(data: ByteArray?): String {
      if (data == null || data.isEmpty()) return ""
      return runCatching { String(buildCipher(Cipher.DECRYPT_MODE).doFinal(data), Charsets.UTF_8) }.getOrDefault("")
    }

    fun decrypt(data: ByteArray): ByteArray =
      runCatching { buildCipher(Cipher.DECRYPT_MODE).doFinal(data) }.getOrDefault(ByteArray(0))

    fun decrypt(data: String): ByteArray =
      runCatching { buildCipher(Cipher.DECRYPT_MODE).doFinal(Base64.getMimeDecoder().decode(data.trim())) }.getOrDefault(ByteArray(0))

    fun encryptBase64(data: String): String =
      runCatching { Base64.getEncoder().encodeToString(buildCipher(Cipher.ENCRYPT_MODE).doFinal(data.toByteArray(Charsets.UTF_8))) }.getOrDefault("")

    fun encryptHex(data: String): String =
      runCatching { bytesToHex(buildCipher(Cipher.ENCRYPT_MODE).doFinal(data.toByteArray(Charsets.UTF_8))) }.getOrDefault("")
  }

  class JavaProxy(
    initialContent: String,
    private val baseUrl: String,
    private val vars: MutableMap<String, String>,
    private val source: LegadoBookSource,
    private val book: BookItem?,
    private val host: HostBridge?,
    private val isBulk: Boolean = false,
  ) {
    private var currentContent: String = initialContent

    @JvmOverloads
    fun setContent(content: Any?, baseUrl: String? = null): JavaProxy {
      currentContent = content?.toString().orEmpty()
      return this
    }

    @JvmOverloads
    fun getString(rule: String?, isUrl: Boolean = false): String {
      if (rule.isNullOrBlank()) return ""
      val out = host?.evalRuleString(currentContent, rule, baseUrl).orEmpty()
      return if (isUrl && out.isNotBlank()) toURL(out) else out
    }

    @JvmOverloads
    fun getString(rule: String?, mContent: Any?, isUrl: Boolean = false): String {
      if (rule.isNullOrBlank()) return ""
      val target = mContent?.toString() ?: currentContent
      val out = host?.evalRuleString(target, rule, baseUrl).orEmpty()
      return if (isUrl && out.isNotBlank()) toURL(out) else out
    }

    @JvmOverloads
    fun getStringList(rule: String?, isUrl: Boolean = false): List<String> {
      if (rule.isNullOrBlank()) return emptyList()
      val list = host?.evalRuleList(currentContent, rule, baseUrl).orEmpty()
      return if (isUrl) list.map { toURL(it) } else list
    }

    @JvmOverloads
    fun getStringList(rule: String?, mContent: Any?, isUrl: Boolean = false): List<String> {
      if (rule.isNullOrBlank()) return emptyList()
      val list = host?.evalRuleList(mContent?.toString() ?: currentContent, rule, baseUrl).orEmpty()
      return if (isUrl) list.map { toURL(it) } else list
    }

    /** 返回真实 Jsoup Element 列表，兼容 `.text()` / `.attr('href')` / `.select(...)` / `.html()` */
    fun getElements(rule: String?): List<Element> {
      if (rule.isNullOrBlank()) return emptyList()
      return host?.evalRuleElements(currentContent, rule, baseUrl).orEmpty()
    }

    /** 支持 Legado `url,{"method":"POST","body":"...","headers":{...}}` 完整语法 */
    fun ajax(url: Any?): String {
      val raw = when (url) {
        is List<*> -> url.firstOrNull()?.toString().orEmpty()
        is NativeArray -> if (url.length > 0) Context.toString(url.get(0, url)) else ""
        else -> url?.toString().orEmpty()
      }.trim()
      if (raw.isEmpty()) return ""
      return runIoWithDeadlinePause {
        runCatching { host?.httpRequestLegado(raw)?.body.orEmpty() }.getOrDefault("")
      }
    }

    fun ajaxAll(urls: Any?): List<SimpleResponse> {
      val list = when (urls) {
        is List<*> -> urls.mapNotNull { it?.toString() }
        is NativeArray -> (0 until urls.length.toInt()).map { Context.toString(urls.get(it, urls)) }
        else -> listOfNotNull(urls?.toString())
      }.take(6)
      return list.map { u ->
        val res = runIoWithDeadlinePause {
          runCatching { host?.httpRequestLegado(u) }.getOrNull()
        } ?: HttpResult("", u, 0)
        SimpleResponse(res.body, res.url, res.code, res.headers)
      }
    }

    /** Legado `java.connect(url, header)` 返回带 `.body()` / `.url()` / `.code()` / `.headers()` 的响应对象（且 `toString()` 返回 body） */
    @JvmOverloads
    fun connect(url: String, header: Any? = null): SimpleResponse {
      val h = toStringMap(header)
      val res = runIoWithDeadlinePause {
        runCatching {
          if (h.isEmpty() && url.contains(",{")) host?.httpRequestLegado(url)
          else host?.httpGet(url, h)
        }.getOrNull()
      } ?: HttpResult("", url, 0)
      return SimpleResponse(res.body, res.url, res.code, res.headers)
    }

    /**
     * 注意：Legado 中 `java.get(key)` 用于读取 `@put` 变量，而 `java.get(url, headers)` 用于发 HTTP GET！
     * 兼容单参时若看起来是变量名则读 `vars`，两参时始终发 HTTP GET。
     */
    fun get(key: String): String {
      val v = vars[key]
      if (v != null) return v
      if (book != null && book.id.isNotBlank()) {
        getBookVars(book.id)[key]?.let { return it }
      }
      return ""
    }

    fun get(url: String, headers: Any?): SimpleResponse {
      val h = toStringMap(headers)
      val res = runIoWithDeadlinePause {
        runCatching { host?.httpGet(url, h) }.getOrNull()
      } ?: HttpResult("", url, 0)
      return SimpleResponse(res.body, res.url, res.code, res.headers)
    }

    @JvmOverloads
    fun post(url: String, body: Any?, headers: Any? = null): SimpleResponse {
      val h = toStringMap(headers)
      val bStr = when (body) {
        null, is Undefined -> ""
        is NativeObject, is NativeArray -> {
          val cx = Context.getCurrentContext()
          if (cx != null) {
            runCatching { Context.toString(NativeJSON.stringify(cx, body as Scriptable, body, null, null)) }.getOrElse { body.toString() }
          } else body.toString()
        }
        else -> body.toString()
      }
      val res = runIoWithDeadlinePause {
        runCatching { host?.httpPost(url, bStr, h) }.getOrNull()
      } ?: HttpResult("", url, 0)
      return SimpleResponse(res.body, res.url, res.code, res.headers)
    }

    @JvmOverloads
    fun head(url: String, headers: Any? = null): SimpleResponse = get(url, headers)

    @JvmOverloads
    fun webView(html: String?, url: String?, js: String? = null): String {
      return runIoWithDeadlinePause {
        runCatching { host?.webViewGet(html, url, js).orEmpty() }.getOrDefault("")
      }
    }

    /**
     * 兼容 Legado 书源 `java.startBrowserAwait(url, title)` / `java.startBrowser(url, title)`：
     * 例如「起点中文」检测到缺少 Cookie 时会触发前台内置网页，由用户亲自完成操作后点右上角「完成并重试」同步 Cookie。
     * （不执行任何自动绕过，严格弹出可见交互窗口供用户手动操作）
     */
    @JvmOverloads
    fun startBrowserAwait(url: String?, title: String? = null, refetchAfterSuccess: Boolean = true): SimpleResponse {
      val resolved = toURL(url?.takeIf { it.isNotBlank() } ?: source.loginUrl ?: source.bookSourceUrl)
      if (!isBulk && (resolved.startsWith("http://") || resolved.startsWith("https://"))) {
        val hint = title?.trim()?.takeIf { it.isNotBlank() }
          ?: source.bookSourceComment?.trim()?.replace("\n", " ")?.take(96)
          ?: "该书源需要打开内置网页写入 Cookie 或完成验证"
        throw SourceVerificationRequiredException(
          targetUrl = resolved,
          sourceName = source.bookSourceName,
          statusCode = 403,
          message = hint,
        )
      }
      return SimpleResponse("", resolved, 0)
    }

    @JvmOverloads
    fun startBrowser(url: String?, title: String? = null) {
      startBrowserAwait(url, title, true)
    }

    @JvmOverloads
    fun getCookie(tag: String, key: String? = null): String {
      val all = host?.getCookie(tag).orEmpty()
      if (key.isNullOrBlank()) return all
      return all.split(";").map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("=")
        .orEmpty()
    }

    fun put(key: String, value: Any?): String {
      val s = value?.toString().orEmpty()
      vars[key] = s
      if (book != null && book.id.isNotBlank()) getBookVars(book.id)[key] = s
      return s
    }

    @JvmOverloads
    fun base64Decode(str: String?, charset: String = "UTF-8"): String {
      if (str.isNullOrBlank()) return ""
      return runCatching {
        val cleaned = str.trim().replace("\n", "").replace("\r", "")
        val bytes = Base64.getMimeDecoder().decode(cleaned)
        String(bytes, safeCharset(charset))
      }.getOrDefault("")
    }

    fun base64DecodeToByteArray(str: String?): ByteArray {
      if (str.isNullOrBlank()) return ByteArray(0)
      return runCatching { Base64.getMimeDecoder().decode(str.trim()) }.getOrDefault(ByteArray(0))
    }

    @JvmOverloads
    fun base64Encode(str: String?, flags: Int = 2): String {
      if (str == null) return ""
      return runCatching { Base64.getEncoder().encodeToString(str.toByteArray(Charsets.UTF_8)) }.getOrDefault("")
    }

    fun base64Encode(bytes: ByteArray?): String {
      if (bytes == null) return ""
      return runCatching { Base64.getEncoder().encodeToString(bytes) }.getOrDefault("")
    }

    fun hexDecodeToString(hex: String?): String {
      if (hex.isNullOrBlank()) return ""
      return runCatching { String(hexToBytes(hex), Charsets.UTF_8) }.getOrDefault("")
    }

    fun hexDecodeToByteArray(hex: String?): ByteArray =
      runCatching { hexToBytes(hex.orEmpty()) }.getOrDefault(ByteArray(0))

    fun hexEncodeToString(str: String?): String =
      if (str == null) "" else bytesToHex(str.toByteArray(Charsets.UTF_8))

    fun strToBytes(str: String?, charset: String = "UTF-8"): ByteArray =
      (str ?: "").toByteArray(safeCharset(charset))

    @JvmOverloads
    fun bytesToStr(bytes: ByteArray?, charset: String = "UTF-8"): String =
      if (bytes == null) "" else String(bytes, safeCharset(charset))

    fun utf8ToGbk(str: String?): String =
      if (str == null) "" else runCatching { String(str.toByteArray(safeCharset("GB18030")), safeCharset("GB18030")) }.getOrDefault(str)

    fun gbkToUtf8(str: String?): String = str.orEmpty()

    fun md5Encode(str: String?): String = digestHex("MD5", str.orEmpty())
    fun md5Encode16(str: String?): String = md5Encode(str).substring(8, 24)
    fun sha1Encode(str: String?): String = digestHex("SHA-1", str.orEmpty())
    fun sha256Encode(str: String?): String = digestHex("SHA-256", str.orEmpty())

    @JvmOverloads
    fun digestHex(str: String?, algorithm: String = "MD5"): String = digestHex(algorithm, str.orEmpty())

    fun hmacHex(data: String, key: String, algorithm: String): String = runCatching {
      val mac = Mac.getInstance(algorithm)
      mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), algorithm))
      bytesToHex(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }.getOrDefault("")

    fun hmacBase64(data: String, key: String, algorithm: String): String = runCatching {
      val mac = Mac.getInstance(algorithm)
      mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), algorithm))
      Base64.getEncoder().encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }.getOrDefault("")

    @JvmOverloads
    fun createSymmetricCrypto(transformation: String, key: Any?, iv: Any? = null): SymmetricCryptoProxy {
      val kBytes = anyToBytes(key)
      val iBytes = if (iv == null || iv is Undefined) null else anyToBytes(iv)
      return SymmetricCryptoProxy(transformation, kBytes, iBytes)
    }

    @JvmOverloads
    fun aesDecodeToString(str: String?, key: String, transformation: String = "AES/ECB/PKCS5Padding", iv: String = ""): String =
      createSymmetricCrypto(transformation, key, iv.ifEmpty { null }).decryptStr(str)

    @JvmOverloads
    fun aesBase64DecodeToString(str: String?, key: String, transformation: String = "AES/ECB/PKCS5Padding", iv: String = ""): String =
      createSymmetricCrypto(transformation, key, iv.ifEmpty { null }).decryptStr(str)

    @JvmOverloads
    fun aesEncodeToBase64String(str: String?, key: String, transformation: String = "AES/ECB/PKCS5Padding", iv: String = ""): String =
      createSymmetricCrypto(transformation, key, iv.ifEmpty { null }).encryptBase64(str.orEmpty())

    @JvmOverloads
    fun aesEncodeToString(str: String?, key: String, transformation: String = "AES/ECB/PKCS5Padding", iv: String = ""): String =
      aesEncodeToBase64String(str, key, transformation, iv)

    @JvmOverloads
    fun desDecodeToString(str: String?, key: String, transformation: String = "DES/ECB/PKCS5Padding", iv: String = ""): String =
      createSymmetricCrypto(transformation, key, iv.ifEmpty { null }).decryptStr(str)

    @JvmOverloads
    fun encodeURI(str: String?, enc: String = "UTF-8"): String {
      if (str == null) return ""
      return runCatching { URLEncoder.encode(str, safeCharset(enc).name()) }.getOrDefault(str)
    }

    @JvmOverloads
    fun decodeURI(str: String?, enc: String = "UTF-8"): String {
      if (str == null) return ""
      return runCatching { URLDecoder.decode(str, safeCharset(enc).name()) }.getOrDefault(str)
    }

    @JvmOverloads
    fun toURL(url: String?, base: String? = null): String {
      val u = url?.trim().orEmpty()
      if (u.isEmpty()) return ""
      if (u.startsWith("http://") || u.startsWith("https://")) return u
      val b = (base ?: baseUrl).substringBefore(",{").substringBefore('#')
      return runCatching { URI(b).resolve(u).toString() }.getOrDefault(u)
    }

    fun htmlFormat(html: String?): String = SearchRelevance.sanitizeRichText(html.orEmpty(), preserveLineBreaks = true)

    fun timeFormat(ms: Long): String =
      SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    fun timeFormatUTC(time: Long, format: String, sh: Int): String = runCatching {
      val sdf = SimpleDateFormat(format, Locale.getDefault())
      sdf.timeZone = TimeZone.getTimeZone("GMT${if (sh >= 0) "+$sh" else "$sh"}")
      sdf.format(Date(time))
    }.getOrDefault("")

    fun randomUUID(): String = UUID.randomUUID().toString()
    fun androidId(): String = "archive_${Math.abs(source.bookSourceUrl.hashCode())}"
    fun getWebViewUA(): String = BookSourceEngine.DEFAULT_USER_AGENT
    fun t2s(str: String?): String = SearchRelevance.toSimplified(str.orEmpty())
    fun s2t(str: String?): String = str.orEmpty()
    fun log(msg: Any?): Any? = msg
    fun logType(any: Any?) {}
    fun toast(msg: Any?) {}
    fun longToast(msg: Any?) {}
    fun reGetBook() {}
    fun refreshTocUrl() {}
  }

  class SimpleResponse(
    private val text: String,
    private val urlStr: String,
    private val statusCode: Int = if (text.isNotEmpty()) 200 else 0,
    private val respHeaders: Map<String, String> = emptyMap(),
  ) {
    fun body(): String = text
    fun url(): String = urlStr
    fun code(): Int = statusCode
    fun headers(): Map<String, String> = respHeaders
    fun header(name: String): String =
      respHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
    fun raw(): SimpleResponse = this
    override fun toString(): String = text
  }

  private fun safeCharset(name: String): Charset {
    val norm = when (name.trim().lowercase()) {
      "gbk", "gb2312", "gb18030" -> "GB18030"
      else -> name.trim().ifEmpty { "UTF-8" }
    }
    return runCatching { Charset.forName(norm) }.getOrDefault(Charsets.UTF_8)
  }

  private fun anyToBytes(raw: Any?): ByteArray = when (raw) {
    null, is Undefined -> ByteArray(0)
    is ByteArray -> raw
    else -> raw.toString().toByteArray(Charsets.UTF_8)
  }

  private fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim().replace(" ", "")
    if (clean.length % 2 != 0) return ByteArray(0)
    return ByteArray(clean.length / 2) { i ->
      clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
  }

  private fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it) }

  private fun digestHex(algorithm: String, input: String): String = runCatching {
    bytesToHex(MessageDigest.getInstance(algorithm).digest(input.toByteArray(Charsets.UTF_8)))
  }.getOrDefault("")
}
