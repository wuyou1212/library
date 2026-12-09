package com.sujuan.archive.data.engine

import android.content.Context
import com.sujuan.archive.data.model.MangayomiIndexEntry
import com.sujuan.archive.data.model.TvBoxActionResult
import com.sujuan.archive.data.model.VideoCategory
import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoFeedPage
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.model.VideoSourcePreferenceItem
import com.sujuan.archive.data.model.VideoStreamCandidate
import com.sujuan.archive.data.model.VideoSubtitleTrack
import com.sujuan.archive.data.seed.VideoShowcaseCatalog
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.IDN
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

sealed interface VideoSearchEvent {
  data class SourceFinished(
    val source: VideoSource,
    val items: List<VideoItem>,
    val error: String? = null,
  ) : VideoSearchEvent
}

/** 导入内容自动识别结果（用于书源/影视扩展双入口智能分流） */
enum class DetectedVideoImportKind {
  MANGAYOMI_INDEX,
  MANGAYOMI_SINGLE_JS,
  MACCMS_JSON,
  MACCMS_XML,
  TVBOX_CONFIG,
  TVBOX_MULTI_REPO,
  M3U_PLAYLIST,
  TVBOX_TXT_LIVE,
  UNKNOWN,
}

/** TVBox 单仓 / 多仓配置解析结果 */
data class TvBoxParseResult(
  val sources: List<VideoSource>,
  val skippedJarSiteCount: Int = 0,
  val multiRepoUrls: List<Pair<String, String>> = emptyList(),
)

/**
 * 统一多协议影视解析引擎：
 * 1. **Mangayomi JS 扩展**（`anime_index.json` 仓库与单文件 `.js`，含 GitHub 镜像自动回退 + 本地 `.js` 缓存）
 * 2. **苹果 CMS v10 JSON API**（`?ac=videolist`，支持分页、搜索、`$$$` 多线路选集）
 * 3. **M3U / M3U8 片单**（`#EXTM3U` / `#EXTINF` 分组频道/点播解析）
 * 4. **内置合法开源/公版影库**（Blender 开源电影馆 + Internet Archive 公开检索 API）
 */
class VideoSourceEngine(
  private val appContext: Context? = null,
  private val cookieJar: ArchiveCookieJar = ArchiveCookieJar(),
  val httpClient: OkHttpClient = buildVideoHttpClient(cookieJar),
  onPreferenceUpdated: (sourceId: String, key: String, value: String) -> Unit = { _, _, _ -> },
) {

  companion object {
    private const val MAX_FETCH_BYTES = 4 * 1024 * 1024
    private val json = BookSourceEngine.lenientJson

    // 全部正则均严格转义，符合 Android ART ICU4C 规范
    private val mangayomiHeaderRegex = Regex("mangayomiSources\\s*=\\s*(\\[[\\s\\S]*?\\])\\s*;?")
    private val trailingCommaRegex = Regex(",\\s*([\\]\\}])")
    private val m3uAttrRegex = Regex("([a-zA-Z0-9_-]+)\\s*=\\s*\"([^\"]*)\"")
    private val trailingSlashRegex = Regex("/+$")
    private val unsafeFileCharRegex = Regex("[^a-zA-Z0-9._-]")
    private val urlSplitRegex = Regex("^(https?://)([^/?#]+)(.*)$", RegexOption.IGNORE_CASE)

    /**
     * 系统 DNS + 公共 DoH（阿里 223.5.5.5 / Cloudflare 1.1.1.1）双保险解析器：
     * 应对部分运营商本地 DNS 污染或解析失败。
     */
    private val fallbackDohClient: OkHttpClient by lazy {
      OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
    }

    internal val resilientDns: Dns = object : Dns {
      override fun lookup(hostname: String): List<InetAddress> {
        runCatching { Dns.SYSTEM.lookup(hostname) }
          .getOrNull()
          ?.takeIf { it.isNotEmpty() }
          ?.let { return it }

        // 仅在系统 DNS 解析失败时触发 DoH 兜底（且跳过纯 IP）
        if (hostname.all { it.isDigit() || it == '.' || it == ':' }) {
          throw UnknownHostException(hostname)
        }
        val endpoints = listOf(
          "https://223.5.5.5/resolve?name=${URLEncoder.encode(hostname, "UTF-8")}&type=A",
          "https://1.1.1.1/dns-query?name=${URLEncoder.encode(hostname, "UTF-8")}&type=A",
        )
        for (ep in endpoints) {
          val ips = runCatching {
            val req = Request.Builder().url(ep).header("Accept", "application/dns-json").build()
            fallbackDohClient.newCall(req).execute().use { resp ->
              if (!resp.isSuccessful) return@use emptyList<InetAddress>()
              val body = resp.body?.string().orEmpty()
              val answers = json.parseToJsonElement(body).jsonObject["Answer"] as? JsonArray ?: return@use emptyList()
              answers.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                if (o["type"]?.jsonPrimitive?.intOrNull != 1) return@mapNotNull null
                val ip = o["data"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (ip.isNotEmpty()) runCatching { InetAddress.getByName(ip) }.getOrNull() else null
              }
            }
          }.getOrDefault(emptyList())
          if (ips.isNotEmpty()) return ips
        }
        throw UnknownHostException("Unable to resolve host \"$hostname\"")
      }
    }

    fun buildVideoHttpClient(cookieJar: ArchiveCookieJar = ArchiveCookieJar()): OkHttpClient {
      val dispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 6
      }
      return OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .cookieJar(cookieJar)
        .dns(resilientDns)
        .callTimeout(18, TimeUnit.SECONDS)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    }

    /**
     * 专供 TVBox Spider 插件与网盘 4K 代理拉流复用的 OkHttpClient：
     * 严格不设置全局 `callTimeout`，防止网盘长连接拉流、大文件缓冲或扫码轮询超过 18 秒被中断！
     */
    fun buildSpiderHttpClient(cookieJar: ArchiveCookieJar = ArchiveCookieJar()): OkHttpClient {
      val dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 12
      }
      return OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .cookieJar(cookieJar)
        .dns(resilientDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    }

    fun generateVideoCode(seed: String): String {
      val n = (abs(seed.hashCode()) % 89999) + 10000
      return "VD-$n"
    }

    /**
     * 规范化网络 URL：支持中文 IDN 国际化域名（如 `https://盒子迷.top/饭太硬` -> Punycode `xn--...`）
     * 以及路径/查询中的非 ASCII 字符 UTF-8 百分号编码。
     */
    fun normalizeNetworkUrl(rawUrl: String): String {
      val trimmed = rawUrl.trim()
      val match = urlSplitRegex.find(trimmed) ?: return trimmed
      val scheme = match.groupValues[1]
      val authority = match.groupValues[2]
      val rest = match.groupValues[3]

      val userInfo = if (authority.contains('@')) authority.substringBefore('@') + "@" else ""
      val hostPort = if (authority.contains('@')) authority.substringAfter('@') else authority
      val (host, portPart) = if (hostPort.startsWith("[")) {
        val close = hostPort.indexOf(']')
        if (close > 0) hostPort.substring(0, close + 1) to hostPort.substring(close + 1)
        else hostPort to ""
      } else if (hostPort.contains(':')) {
        hostPort.substringBefore(':') to (":" + hostPort.substringAfter(':'))
      } else {
        hostPort to ""
      }

      val asciiHost = if (host.any { it.code > 0x7F }) {
        runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
      } else {
        host
      }

      val encodedRest = if (rest.any { it.code > 0x7E || it == ' ' }) {
        val bytes = rest.toByteArray(Charsets.UTF_8)
        buildString(bytes.size + 16) {
          for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v in 0x21..0x7E) {
              append(v.toChar())
            } else {
              append('%')
              append("0123456789ABCDEF"[v ushr 4])
              append("0123456789ABCDEF"[v and 0x0F])
            }
          }
        }
      } else {
        rest
      }

      return "$scheme$userInfo$asciiHost$portPart$encodedRest"
    }

    /**
     * 解包 TVBox 全系列加密与伪装配置（完全对齐 FongMi / OK影视 `Decoder`）：
     * 1. 明文 JSON（自动剥离行首 `//` 与 `/* ... */` 注释）
     * 2. 任意大小伪装图片/前导文本 + `**` + Base64（不再限制 4096 字节前导上限！）
     * 3. TVBox 标准 `2423...2324...` Hex AES-128-CBC 加密（支持直接加密或 `**` Base64 内嵌套 `2423` 双层加密！）
     * 4. 纯 Base64 JSON（`eyJ...`）
     */
    fun unwrapTvBoxPayload(raw: String): String {
      val trimmed = raw.trim().removePrefix("\uFEFF")
      if (trimmed.isEmpty()) return ""
      if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("//") || trimmed.startsWith("/*")) {
        val stripped = stripTvBoxComments(trimmed)
        if (stripped.startsWith("{") || stripped.startsWith("[")) return stripped
      }
      var working = trimmed
      // 阶段 1：支持任意偏移位置的 `**` Base64（包括几十上百 KB 的真实 JPG/PNG 伪装图！）
      val starIdx = working.indexOf("**")
      if (starIdx >= 0 && starIdx + 2 < working.length) {
        val candidateB64 = working.substring(starIdx + 2).trim()
        val decoded = runCatching {
          String(Base64.getMimeDecoder().decode(candidateB64), Charsets.UTF_8).trim()
        }.getOrNull()
        if (!decoded.isNullOrEmpty()) {
          val clean = stripTvBoxComments(decoded)
          if (clean.startsWith("{") || clean.startsWith("[")) return clean
          // 可能是 ** Base64 内嵌套 2423 AES-CBC！继续往下一阶段传递
          working = decoded
        }
      }
      // 阶段 2：TVBox 标准 2423...2324 AES-128-CBC 十六进制密文解密
      val aesPrefixIdx = working.indexOf("2423")
      if (aesPrefixIdx in 0..64) {
        val hexCandidate = working.substring(aesPrefixIdx).replace(Regex("\\s+"), "")
        decryptTvBoxCbcHex(hexCandidate)?.let { plain ->
          val clean = stripTvBoxComments(plain)
          if (clean.startsWith("{") || clean.startsWith("[")) return clean
        }
      }
      // 阶段 3：纯 Base64 JSON
      if (working.startsWith("eyJ") && working.length >= 24) {
        val decoded = runCatching {
          String(Base64.getMimeDecoder().decode(working), Charsets.UTF_8).trim()
        }.getOrNull()
        if (!decoded.isNullOrEmpty()) {
          val clean = stripTvBoxComments(decoded)
          if (clean.startsWith("{") || clean.startsWith("[")) return clean
        }
      }
      return working
    }

    /** 直接从原始下载字节流提取 TVBox 文本（对带 PNG/JPG 二进制前导的 `**` 伪装包 100% 字节级精确提取） */
    fun extractTextFromRawBytes(bytes: ByteArray): String {
      if (bytes.isEmpty()) return ""
      // 若前部含 PNG/JPG/GIF/WEBP 二进制头，直接按字节搜 `**` (0x2A, 0x2A) 再拼接解包
      val isBinaryImage = (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) ||
        (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) ||
        (bytes.size >= 4 && bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) ||
        (bytes.size >= 4 && bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte())
      if (isBinaryImage) {
        for (i in 0 until bytes.size - 2) {
          if (bytes[i] == 0x2A.toByte() && bytes[i + 1] == 0x2A.toByte()) {
            val tail = String(bytes, i, bytes.size - i, Charsets.UTF_8)
            val unwrapped = unwrapTvBoxPayload(tail)
            if (unwrapped.startsWith("{") || unwrapped.startsWith("[")) return unwrapped
          }
        }
      }
      return String(bytes, Charsets.UTF_8)
    }

    private fun stripTvBoxComments(text: String): String {
      return sanitizeJsonControlCharsInStrings(text)
    }

    /**
     * 精准清洗 TVBox / 影视仓非标准 JSON（同时兼容如欧歌/双龙 `{"key":"\nconfig", ...}` 的字符串内裸换行、
     * 行注释 `//`、块注释 `/* ... */` 以及对象/数组末尾多余逗号）。
     */
    fun sanitizeJsonControlCharsInStrings(raw: String): String {
      val s = raw.trim().removePrefix("\uFEFF")
      if (s.isEmpty()) return ""
      val out = StringBuilder(s.length + 32)
      var inString = false
      var escaped = false
      var i = 0
      val n = s.length
      while (i < n) {
        val c = s[i]
        if (inString) {
          when {
            escaped -> {
              out.append(c)
              escaped = false
            }
            c == '\\' -> {
              out.append(c)
              escaped = true
            }
            c == '"' -> {
              out.append(c)
              inString = false
            }
            c == '\n' -> out.append("\\n")
            c == '\r' -> {}
            c == '\t' -> out.append("\\t")
            c.code < 0x20 -> {}
            else -> out.append(c)
          }
          i++
        } else {
          when {
            c == '"' -> {
              inString = true
              out.append(c)
              i++
            }
            c == '/' && i + 1 < n && s[i + 1] == '/' -> {
              i += 2
              while (i < n && s[i] != '\n') i++
            }
            c == '/' && i + 1 < n && s[i + 1] == '*' -> {
              i += 2
              while (i + 1 < n && !(s[i] == '*' && s[i + 1] == '/')) i++
              i = (i + 2).coerceAtMost(n)
            }
            else -> {
              out.append(c)
              i++
            }
          }
        }
      }
      return trailingCommaRegex.replace(out.toString(), "$1").trim()
    }

    /**
     * 1:1 复刻 FongMi / OK影视 `Decoder.cbc(String)` 算法：
     * - 原始 hex 字符串转 ASCII/UTF-8 得 `$#<key>#$<cipher><13位iv>`
     * - key 与 iv 分别用 `"0000000000000000"` 右补齐至 16 字节
     * - 密文区间为 `2324` 之后至倒数 26 个 hex 字符，用 `AES/CBC/PKCS5Padding` 解密
     */
    fun decryptTvBoxCbcHex(hexData: String): String? = runCatching {
      val cleanHex = hexData.trim()
      if (!cleanHex.startsWith("2423", ignoreCase = true) || cleanHex.length < 40) return null
      val lowerHex = cleanHex.lowercase()
      val sepHexIdx = lowerHex.indexOf("2324")
      if (sepHexIdx <= 4 || sepHexIdx + 4 >= lowerHex.length - 26) return null

      val fullBytes = hexToBytes(lowerHex) ?: return null
      val decodedStr = String(fullBytes, Charsets.UTF_8).lowercase()
      val keyStart = decodedStr.indexOf("$#")
      val keyEnd = decodedStr.indexOf("#$")
      if (keyStart < 0 || keyEnd <= keyStart + 2 || decodedStr.length < 13) return null

      val keyRaw = decodedStr.substring(keyStart + 2, keyEnd)
      val ivRaw = decodedStr.substring(decodedStr.length - 13)
      val key16 = padRightZero16(keyRaw)
      val iv16 = padRightZero16(ivRaw)

      val cipherHex = lowerHex.substring(sepHexIdx + 4, lowerHex.length - 26)
      val cipherBytes = hexToBytes(cipherHex) ?: return null
      val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
      cipher.init(
        Cipher.DECRYPT_MODE,
        SecretKeySpec(key16.toByteArray(Charsets.UTF_8), "AES"),
        IvParameterSpec(iv16.toByteArray(Charsets.UTF_8)),
      )
      String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
    }.getOrNull()

    private fun padRightZero16(s: String): String {
      return if (s.length >= 16) s.substring(0, 16)
      else s + "0000000000000000".substring(s.length)
    }

    private fun hexToBytes(hex: String): ByteArray? {
      if (hex.length % 2 != 0) return null
      val out = ByteArray(hex.length / 2)
      for (i in out.indices) {
        val hi = Character.digit(hex[i * 2], 16)
        val lo = Character.digit(hex[i * 2 + 1], 16)
        if (hi < 0 || lo < 0) return null
        out[i] = ((hi shl 4) or lo).toByte()
      }
      return out
    }

    /** 检测文本属于哪种影视源协议（若为 Legado 书源则返回 [DetectedVideoImportKind.UNKNOWN]） */
    fun detectImportFormat(raw: String, urlHint: String = ""): DetectedVideoImportKind {
      val trimmed = raw.trim().removePrefix("\uFEFF")
      if (trimmed.isEmpty()) return DetectedVideoImportKind.UNKNOWN
      if (trimmed.startsWith("#EXTM3U", ignoreCase = true) || trimmed.contains("#EXTINF:", ignoreCase = true)) {
        return DetectedVideoImportKind.M3U_PLAYLIST
      }
      if (trimmed.contains(",#genre#", ignoreCase = true)) {
        return DetectedVideoImportKind.TVBOX_TXT_LIVE
      }
      if (trimmed.contains("mangayomiSources") || trimmed.contains("extends MProvider")) {
        return DetectedVideoImportKind.MANGAYOMI_SINGLE_JS
      }
      if (trimmed.startsWith("<") && (trimmed.contains("<rss", true) || trimmed.contains("<list", true)) &&
        (trimmed.contains("<video>", true) || trimmed.contains("<dd ", true))
      ) {
        return DetectedVideoImportKind.MACCMS_XML
      }

      val unwrapped = unwrapTvBoxPayload(trimmed)
      if (unwrapped.startsWith("[")) {
        val head = unwrapped.take(4000)
        if (head.contains("\"bookSourceUrl\"")) return DetectedVideoImportKind.UNKNOWN
        if (head.contains("\"sourceCodeUrl\"") || head.contains("\"sourceCodeLanguage\"") || head.contains("\"itemType\"")) {
          return DetectedVideoImportKind.MANGAYOMI_INDEX
        }
        if (head.contains("\"channels\"") && head.contains("\"urls\"")) {
          return DetectedVideoImportKind.M3U_PLAYLIST
        }
      }
      if (unwrapped.startsWith("{")) {
        val head = unwrapped.take(6000)
        if (head.contains("\"bookSourceUrl\"")) return DetectedVideoImportKind.UNKNOWN
        if (head.contains("\"urls\"") && !head.contains("\"sites\"") && !head.contains("\"vod_name\"")) {
          return DetectedVideoImportKind.TVBOX_MULTI_REPO
        }
        if (head.contains("\"sites\"") || head.contains("\"lives\"") || head.contains("\"spider\"")) {
          return DetectedVideoImportKind.TVBOX_CONFIG
        }
        if (head.contains("\"vod_name\"") || head.contains("\"vod_play_url\"") ||
          (head.contains("\"list\"") && (head.contains("\"class\"") || head.contains("\"pagecount\"")))
        ) {
          return DetectedVideoImportKind.MACCMS_JSON
        }
        if (head.contains("\"sourceCodeUrl\"") && head.contains("\"baseUrl\"")) {
          return DetectedVideoImportKind.MANGAYOMI_INDEX
        }
      }
      val lowerUrl = urlHint.lowercase()
      if (lowerUrl.endsWith(".m3u") || lowerUrl.endsWith(".m3u8")) return DetectedVideoImportKind.M3U_PLAYLIST
      if (lowerUrl.contains("provide/vod") || lowerUrl.contains("ac=videolist")) return DetectedVideoImportKind.MACCMS_JSON
      return DetectedVideoImportKind.UNKNOWN
    }

    /** 快速判断一个 URL 是否大概率是影视源 / TVBox / Mangayomi / M3U / 苹果 CMS */
    fun looksLikeVideoSourceUrl(url: String): Boolean {
      val l = url.trim().lowercase()
      return l.contains("anime_index.json") ||
        (l.contains("mangayomi") && (l.endsWith(".json") || l.endsWith(".js"))) ||
        l.endsWith(".m3u") ||
        l.endsWith(".m3u8") ||
        l.contains("provide/vod") ||
        l.contains("饭太硬") ||
        l.contains("tvbox") ||
        l.contains("盒子迷") ||
        l.contains("nxog.top") ||
        l.contains("jar=index")
    }

    /**
     * 为配置 URL 构建完整智能回退候选链：
     * - 对非 ASCII 中文域名/参数自动做 IDN + UTF-8 归一化；
     * - 对 `raw.githubusercontent.com` 自动补国内加速镜像；
     * - 对欧歌/装歌/影视仓类 `/m/?...` 目录型接口（Nginx 常对无文件名目录返回 HTTP 403）自动追加 `/m/111.php?...` 真实 PHP 入口回退！
     */
    fun buildMirrorCandidates(url: String): List<String> {
      val clean = normalizeNetworkUrl(url)
      val out = LinkedHashSet<String>()
      out += clean

      // 欧歌/装歌系接口目录补全：https://a.nxog.top/m/?ou=... -> https://a.nxog.top/m/111.php?ou=...
      val qIdx = clean.indexOf('?')
      val basePart = if (qIdx >= 0) clean.substring(0, qIdx) else clean
      val queryPart = if (qIdx >= 0) clean.substring(qIdx) else ""
      if (basePart.endsWith("/m/", ignoreCase = true)) {
        out += "${basePart}111.php$queryPart"
        out += "${basePart}index.json$queryPart"
      } else if (basePart.endsWith("/m", ignoreCase = true)) {
        out += "$basePart/111.php$queryPart"
      } else if (basePart.contains("nxog.top", ignoreCase = true) && !basePart.endsWith(".php", true) && !basePart.endsWith(".json", true)) {
        val slash = if (basePart.endsWith("/")) "" else "/"
        out += "$basePart${slash}111.php$queryPart"
      }

      if (clean.contains("raw.githubusercontent.com", ignoreCase = true)) {
        out += "https://ghfast.top/$clean"
        out += "https://gh-proxy.com/$clean"
      }
      return out.toList()
    }

    /**
     * 解析 TVBox 单仓 / 多仓配置 JSON（如 `https://盒子迷.top/饭太硬`、`https://a.nxog.top/m/...`）：
     * - 自动容错清洗字符串内硬换行、注释与尾逗号
     * - 完整提取 `type=3` Spider JAR、`type=0/1` CMS XML/JSON、`type=4` T4 HTTP、`lives` 直播单与 `style` 样式
     */
    fun parseTvBoxConfigJson(raw: String, sourceUrl: String? = null): TvBoxParseResult {
      val unwrapped = unwrapTvBoxPayload(raw)
      val normalized = sanitizeJsonControlCharsInStrings(unwrapped)
      val root = runCatching { json.parseToJsonElement(normalized).jsonObject }.getOrNull()
        ?: return TvBoxParseResult(emptyList())

      val urlsArr = root["urls"] as? JsonArray
      if (urlsArr != null && root["sites"] == null && root["lives"] == null) {
        val repos = urlsArr.mapNotNull { el ->
          val o = el as? JsonObject ?: return@mapNotNull null
          val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          val u = o["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          if (u.startsWith("http://") || u.startsWith("https://")) (name.ifBlank { deriveRepoDisplayName(u) } to u) else null
        }
        return TvBoxParseResult(emptyList(), skippedJarSiteCount = 0, multiRepoUrls = repos)
      }

      val now = System.currentTimeMillis()
      val out = mutableListOf<VideoSource>()
      var skippedJar = 0
      val baseOrigin = sourceUrl?.trim()
      val rootSpiderRaw = root["spider"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val rootSpiderResolved = resolveRelativeConfigSpec(baseOrigin, rootSpiderRaw)

      val sitesArr = root["sites"] as? JsonArray
      sitesArr?.forEach { el ->
        val o = el as? JsonObject ?: return@forEach
        val key = o["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = SearchRelevance.sanitizeText(o["name"]?.jsonPrimitive?.contentOrNull.orEmpty()).ifBlank { key }
        val type = o["type"]?.jsonPrimitive?.intOrNull ?: 3
        val api = o["api"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val siteJarRaw = o["jar"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val effectiveJar = resolveRelativeConfigSpec(baseOrigin, siteJarRaw).ifBlank { rootSpiderResolved }
        val searchableFlag = (o["searchable"]?.jsonPrimitive?.intOrNull ?: 1) != 0
        val styleObj = o["style"] as? JsonObject
        val siteStyleType = styleObj?.get("type")?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val siteStyleRatio = styleObj?.get("ratio")?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 0f
        val extRaw = when (val ext = o["ext"]) {
          is JsonPrimitive -> resolveRelativeExt(baseOrigin, ext.contentOrNull.orEmpty())
          is JsonObject -> ext.toString()
          is JsonArray -> ext.toString()
          else -> ""
        }
        if (name.isBlank()) return@forEach

        when {
          (type == 0 || type == 1) && (api.startsWith("http://") || api.startsWith("https://")) -> {
            val cleanApi = normalizeNetworkUrl(api)
            out += VideoSource(
              id = "tvbox_cms:${abs("$key|$cleanApi".hashCode())}",
              name = name,
              kind = VideoSourceKind.MACCMS_JSON,
              baseUrl = cleanApi.substringBefore("/api.php").ifBlank { cleanApi },
              apiUrl = cleanApi,
              lang = "zh",
              repoUrl = baseOrigin,
              enabled = true,
              hasCachedCode = true,
              siteKey = key,
              searchable = searchableFlag,
              notes = if (type == 0) "TVBox CMS XML 站点" else "TVBox CMS JSON 站点",
              addedAt = now,
              lastUpdatedAt = now,
            )
          }
          type == 4 && (api.startsWith("http://") || api.startsWith("https://")) -> {
            val cleanApi = normalizeNetworkUrl(api)
            out += VideoSource(
              id = "tvbox_t4:${abs("$key|$cleanApi".hashCode())}",
              name = name,
              kind = VideoSourceKind.TVBOX_T4,
              baseUrl = cleanApi,
              apiUrl = cleanApi,
              lang = "zh",
              repoUrl = baseOrigin,
              enabled = true,
              hasCachedCode = true,
              siteKey = key,
              searchable = searchableFlag,
              additionalParams = extRaw.take(512),
              notes = "TVBox T4 HTTP 远程站点",
              addedAt = now,
              lastUpdatedAt = now,
            )
          }
          (api.contains("provide/vod", true) || api.contains("ac=videolist", true)) && api.startsWith("http") -> {
            val cleanApi = normalizeNetworkUrl(api)
            out += VideoSource(
              id = "tvbox_cms:${abs("$key|$cleanApi".hashCode())}",
              name = name,
              kind = VideoSourceKind.MACCMS_JSON,
              baseUrl = cleanApi.substringBefore("/api.php").ifBlank { cleanApi },
              apiUrl = cleanApi,
              lang = "zh",
              repoUrl = baseOrigin,
              enabled = true,
              hasCachedCode = true,
              siteKey = key,
              searchable = searchableFlag,
              addedAt = now,
              lastUpdatedAt = now,
            )
          }
          type == 3 && effectiveJar.startsWith("http") && (api.startsWith("csp_") || api.contains('.')) -> {
            // ★ 完整支持 TVBox JAR Spider（含 csp_*Guard、玩偶哥哥、豆瓣、立播、厂长等全部核心站点！）
            out += VideoSource(
              id = "tvbox_sp:${abs("$key|$api|$effectiveJar".hashCode())}",
              name = name,
              kind = VideoSourceKind.TVBOX_SPIDER,
              baseUrl = baseOrigin.orEmpty(),
              apiUrl = api,
              lang = "zh",
              repoUrl = baseOrigin,
              enabled = true,
              hasCachedCode = true,
              siteKey = key.ifBlank { api },
              spiderJarUrl = effectiveJar,
              spiderExt = extRaw,
              searchable = searchableFlag,
              styleType = siteStyleType,
              styleRatio = siteStyleRatio,
              notes = "TVBox Spider 站 · $api",
              addedAt = now,
              lastUpdatedAt = now,
            )
          }
          else -> {
            skippedJar++
          }
        }
      }

      val livesArr = root["lives"] as? JsonArray
      livesArr?.forEachIndexed { idx, el ->
        val o = el as? JsonObject ?: return@forEachIndexed
        val rawName = SearchRelevance.sanitizeText(o["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
          .ifBlank { "TVBox 直播源 ${idx + 1}" }
        val rawUrl = o["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
          val resolvedUrl = normalizeNetworkUrl(rawUrl)
          out += VideoSource(
            id = "tvbox_live:${abs("$rawName|$resolvedUrl".hashCode())}",
            name = rawName,
            kind = VideoSourceKind.M3U_PLAYLIST,
            baseUrl = resolvedUrl,
            sourceCodeUrl = resolvedUrl,
            lang = "zh",
            repoUrl = baseOrigin,
            enabled = true,
            hasCachedCode = false,
            notes = "来自 TVBox 配置 · 直播/轮播片单",
            addedAt = now,
            lastUpdatedAt = now,
          )
        }
      }

      return TvBoxParseResult(
        sources = out.distinctBy { it.id },
        skippedJarSiteCount = skippedJar,
      )
    }

    /** 解析 Mangayomi `anime_index.json`（支持数组或单个对象） */
    fun parseMangayomiIndexJson(raw: String, repoUrl: String? = null): List<VideoSource> {
      val cleaned = raw.trim().removePrefix("\uFEFF")
      if (cleaned.isEmpty()) return emptyList()
      val root = json.parseToJsonElement(cleaned)
      val entries: List<MangayomiIndexEntry> = when (root) {
        is JsonArray -> root.mapNotNull { el ->
          runCatching { json.decodeFromJsonElement(MangayomiIndexEntry.serializer(), el) }.getOrNull()
        }
        is JsonObject -> listOfNotNull(
          runCatching { json.decodeFromJsonElement(MangayomiIndexEntry.serializer(), root) }.getOrNull(),
        )
        else -> emptyList()
      }
      val now = System.currentTimeMillis()
      return entries
        .filter { it.name.isNotBlank() && (it.sourceCodeUrl.isNotBlank() || it.baseUrl.isNotBlank()) }
        .map { entry ->
          val resolvedCodeUrl = resolveGithubRawUrl(repoUrl, entry.sourceCodeUrl)
          val stableId = "my:${entry.id ?: "${entry.name}|${entry.baseUrl}|${entry.lang}".hashCode()}"
          VideoSource(
            id = stableId,
            name = entry.name.trim(),
            kind = VideoSourceKind.MANGAYOMI_JS,
            baseUrl = entry.baseUrl.trim(),
            apiUrl = entry.apiUrl.trim(),
            lang = entry.lang.ifBlank { "en" },
            iconUrl = entry.iconUrl?.trim()?.takeIf { it.startsWith("http") },
            version = entry.version.ifBlank { "0.1.0" },
            repoUrl = repoUrl?.trim(),
            sourceCodeUrl = resolvedCodeUrl.ifBlank { null },
            sourceCodeLanguage = entry.sourceCodeLanguage,
            itemType = if (entry.isManga && entry.itemType == 0) 0 else entry.itemType,
            typeSource = entry.typeSource.ifBlank { "single" },
            isNsfw = entry.isNsfw,
            hasCloudflare = entry.hasCloudflare,
            enabled = entry.sourceCodeLanguage == 1 && !entry.isNsfw,
            hasCachedCode = false,
            dateFormat = entry.dateFormat,
            dateFormatLocale = entry.dateFormatLocale,
            additionalParams = entry.additionalParams,
            notes = entry.notes.trim(),
            addedAt = now,
            lastUpdatedAt = now,
          )
        }
    }

    /** 从单个 Mangayomi `.js` 扩展源码顶部解析 `const mangayomiSources = [...]` */
    fun parseMangayomiSingleJs(rawJs: String, sourceCodeUrl: String? = null): List<VideoSource> {
      val match = mangayomiHeaderRegex.find(rawJs)
      if (match != null) {
        val arrayLiteral = trailingCommaRegex.replace(match.groupValues[1], "$1")
        val normalized = runCatching {
          json.parseToJsonElement(arrayLiteral).toString()
        }.getOrElse {
          LegadoJsRuntime.jsObjectLiteralToJson(arrayLiteral) ?: arrayLiteral
        }
        val parsed = runCatching { parseMangayomiIndexJson(normalized, repoUrl = sourceCodeUrl) }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) {
          return parsed.map {
            it.copy(
              sourceCodeUrl = it.sourceCodeUrl ?: sourceCodeUrl,
              hasCachedCode = true,
            )
          }
        }
      }
      if (!rawJs.contains("extends MProvider")) return emptyList()
      val fallbackName = sourceCodeUrl?.substringAfterLast('/')?.substringBefore('.')?.ifBlank { null } ?: "自定义 JS 扩展"
      val now = System.currentTimeMillis()
      return listOf(
        VideoSource(
          id = "my:custom_${abs((sourceCodeUrl ?: rawJs.take(120)).hashCode())}",
          name = fallbackName,
          kind = VideoSourceKind.MANGAYOMI_JS,
          lang = "all",
          sourceCodeUrl = sourceCodeUrl,
          sourceCodeLanguage = 1,
          itemType = 1,
          enabled = true,
          hasCachedCode = true,
          addedAt = now,
          lastUpdatedAt = now,
        ),
      )
    }

    /**
     * 解析 M3U / M3U8、TVBox `#genre#` 文本单与 JSON 频道列表为统一分组片单。
     */
    fun parseM3uPlaylist(rawText: String, source: VideoSource): List<VideoItem> {
      val trimmed = rawText.trim().removePrefix("\uFEFF")
      if (trimmed.isEmpty()) return emptyList()

      if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
        val jsonItems = runCatching { parseJsonLiveChannels(trimmed, source) }.getOrDefault(emptyList())
        if (jsonItems.isNotEmpty()) return jsonItems
      }

      val lines = trimmed.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }

      if (!trimmed.startsWith("#EXTM3U", ignoreCase = true) && lines.any { it.contains(",#genre#", true) }) {
        val out = mutableListOf<VideoItem>()
        var currentGroup = "默认分组"
        for (line in lines) {
          if (line.startsWith("#")) continue
          val comma = line.indexOf(',')
          if (comma <= 0) continue
          val left = line.substring(0, comma).trim()
          val right = line.substring(comma + 1).trim()
          if (right.equals("#genre#", ignoreCase = true)) {
            currentGroup = left.ifBlank { "默认分组" }
          } else {
            val firstUrl = right.split("#").firstOrNull {
              it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("rtmp://", true)
            }?.trim() ?: continue
            val title = left.ifBlank { "频道 ${out.size + 1}" }
            out += VideoItem(
              id = "${source.id}:${abs("$title|$firstUrl".hashCode())}",
              title = title,
              catalogCode = generateVideoCode("$title|$firstUrl"),
              link = firstUrl,
              sourceId = source.id,
              sourceName = source.name,
              lang = source.displayLang,
              status = currentGroup,
              qualityHint = if (firstUrl.contains(".m3u8", true)) "HLS" else "直播",
              genres = listOf(currentGroup),
              description = "来自片单「${source.name}」 · 分组：$currentGroup",
              totalEpisodes = 1,
            )
          }
        }
        if (out.isNotEmpty()) return out
      }

      val out = mutableListOf<VideoItem>()
      var pendingTitle = ""
      var pendingGroup = "默认分组"
      var pendingLogo: String? = null

      for (line in lines) {
        when {
          line.startsWith("#EXTM3U", ignoreCase = true) -> continue
          line.startsWith("#EXTINF:", ignoreCase = true) -> {
            val commaIdx = line.lastIndexOf(',')
            val attrPart = if (commaIdx > 0) line.substring(8, commaIdx) else line.substring(8)
            pendingTitle = if (commaIdx > 0) line.substring(commaIdx + 1).trim() else ""
            pendingGroup = "默认分组"
            pendingLogo = null
            m3uAttrRegex.findAll(attrPart).forEach { m ->
              when (m.groupValues[1].lowercase()) {
                "group-title" -> pendingGroup = m.groupValues[2].trim().ifBlank { "默认分组" }
                "tvg-logo" -> pendingLogo = m.groupValues[2].trim().takeIf { it.startsWith("http") }
                "tvg-name" -> if (pendingTitle.isBlank()) pendingTitle = m.groupValues[2].trim()
              }
            }
          }
          line.startsWith("#") -> continue
          line.startsWith("http://") || line.startsWith("https://") || line.startsWith("rtmp://") -> {
            val title = pendingTitle.ifBlank { line.substringAfterLast('/').substringBefore('?').ifBlank { "频道 ${out.size + 1}" } }
            val id = "${source.id}:${abs("$title|$line".hashCode())}"
            out += VideoItem(
              id = id,
              title = title,
              catalogCode = generateVideoCode("$title|$line"),
              link = line,
              posterUrl = pendingLogo,
              sourceId = source.id,
              sourceName = source.name,
              lang = source.displayLang,
              status = pendingGroup,
              qualityHint = if (line.contains(".m3u8", ignoreCase = true)) "HLS" else "直链",
              genres = listOf(pendingGroup),
              description = "来自 M3U 片单「${source.name}」 · 分组：$pendingGroup",
              totalEpisodes = 1,
            )
            pendingTitle = ""
            pendingLogo = null
          }
        }
      }
      return out
    }

    private fun parseJsonLiveChannels(rawJson: String, source: VideoSource): List<VideoItem> {
      val root = json.parseToJsonElement(rawJson)
      val groupsArr = when (root) {
        is JsonArray -> root
        is JsonObject -> (root["lives"] as? JsonArray) ?: (root["channels"] as? JsonArray) ?: (root["data"] as? JsonArray)
        else -> null
      } ?: return emptyList()
      val out = mutableListOf<VideoItem>()
      groupsArr.forEach { gEl ->
        val gObj = gEl as? JsonObject ?: return@forEach
        val groupName = gObj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
          .ifBlank { gObj["group"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }
          .ifBlank { "直播频道" }
        val chs = gObj["channels"] as? JsonArray
        if (chs != null) {
          chs.forEach { cEl ->
            val cObj = cEl as? JsonObject ?: return@forEach
            val name = cObj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val urls = (cObj["urls"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
              ?.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
              .orEmpty()
            val first = urls.firstOrNull() ?: return@forEach
            if (name.isNotBlank()) {
              out += VideoItem(
                id = "${source.id}:${abs("$name|$first".hashCode())}",
                title = name,
                catalogCode = generateVideoCode("$name|$first"),
                link = first,
                sourceId = source.id,
                sourceName = source.name,
                lang = source.displayLang,
                status = groupName,
                qualityHint = if (urls.size > 1) "${urls.size} 线" else "直播",
                genres = listOf(groupName),
                description = "来自「${source.name}」 · $groupName",
                totalEpisodes = 1,
              )
            }
          }
        } else {
          val singleUrl = gObj["url"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: (gObj["urls"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull?.trim()
          if (!singleUrl.isNullOrBlank() && singleUrl.startsWith("http")) {
            out += VideoItem(
              id = "${source.id}:${abs("$groupName|$singleUrl".hashCode())}",
              title = groupName,
              catalogCode = generateVideoCode("$groupName|$singleUrl"),
              link = singleUrl,
              sourceId = source.id,
              sourceName = source.name,
              lang = source.displayLang,
              status = "直播",
              qualityHint = "直链",
              genres = listOf("直播"),
              description = "来自「${source.name}」 · 直播",
              totalEpisodes = 1,
            )
          }
        }
      }
      return out
    }

    /** 解析苹果 CMS v10 `vod_play_from` + `vod_play_url` 为多线路选集 */
    fun parseMacCmsEpisodes(playFrom: String, playUrl: String): List<VideoEpisode> {
      if (playUrl.isBlank()) return emptyList()
      val groups = playFrom.split("$$$").map { it.trim() }
      val urlGroups = playUrl.split("$$$")
      val result = mutableListOf<VideoEpisode>()
      var globalIdx = 0
      urlGroups.forEachIndexed { gIdx, rawGroup ->
        val groupName = groups.getOrNull(gIdx)?.ifBlank { null } ?: "线路 ${gIdx + 1}"
        rawGroup.split("#").forEach { seg ->
          val trimmed = seg.trim()
          if (trimmed.isEmpty()) return@forEach
          val dollar = trimmed.indexOf('$')
          val epName = if (dollar > 0) trimmed.substring(0, dollar).trim() else "第 ${globalIdx + 1} 集"
          val epUrl = if (dollar > 0) trimmed.substring(dollar + 1).trim() else trimmed
          if (epUrl.startsWith("http://") || epUrl.startsWith("https://")) {
            val isDirect = epUrl.contains(".m3u8", true) || epUrl.contains(".mp4", true) ||
              epUrl.contains(".mkv", true) || epUrl.contains(".flv", true) || epUrl.contains(".mpd", true)
            result += VideoEpisode(
              index = globalIdx++,
              name = epName,
              url = epUrl,
              group = groupName,
              directStreamUrl = if (isDirect) epUrl else null,
            )
          }
        }
      }
      return result
    }

    /** 从仓库 URL 提取友好名称（支持中文 IDN 域名如 `盒子迷.top/饭太硬`） */
    fun deriveRepoDisplayName(url: String): String {
      val clean = url.trim().substringBefore('?')
      val gh = Regex("raw\\.githubusercontent\\.com/([^/]+/[^/]+)/").find(clean)
      if (gh != null) return gh.groupValues[1]
      val m = urlSplitRegex.find(clean)
      if (m != null) {
        val host = m.groupValues[2].removePrefix("www.")
        val tail = m.groupValues[3].trim('/').substringAfterLast('/').take(18)
        return if (tail.isNotBlank() && !tail.endsWith(".json", true)) "$host/$tail" else host
      }
      return clean.substringAfterLast('/').ifBlank { "影视扩展仓库" }
    }

    private fun resolveGithubRawUrl(repoUrl: String?, rawCodeUrl: String): String {
      val trimmed = rawCodeUrl.trim()
      if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
      if (trimmed.isEmpty() || repoUrl.isNullOrBlank()) return trimmed
      return runCatching { URI(repoUrl.trim()).resolve(trimmed).toString() }.getOrDefault(trimmed)
    }

    /** 将 TVBox `spider` / `jar` 中的相对路径（如 `./fan.jar;md5;xxx`）相对配置 URL 补全为绝对地址 */
    private fun resolveRelativeConfigSpec(configUrl: String?, rawSpec: String): String {
      val trimmed = rawSpec.trim()
      if (trimmed.isEmpty()) return ""
      val semi = trimmed.indexOf(';')
      val urlPart = if (semi >= 0) trimmed.substring(0, semi).trim() else trimmed
      val suffix = if (semi >= 0) trimmed.substring(semi) else ""
      if (urlPart.startsWith("http://") || urlPart.startsWith("https://")) return trimmed
      if (configUrl.isNullOrBlank()) return trimmed
      val resolved = runCatching {
        URI(normalizeNetworkUrl(configUrl)).resolve(urlPart).toString()
      }.getOrDefault(urlPart)
      return resolved + suffix
    }

    private fun resolveRelativeExt(configUrl: String?, rawExt: String): String {
      val trimmed = rawExt.trim()
      if (trimmed.startsWith("./") || trimmed.startsWith("../")) {
        if (!configUrl.isNullOrBlank()) {
          return runCatching { URI(normalizeNetworkUrl(configUrl)).resolve(trimmed).toString() }.getOrDefault(trimmed)
        }
      }
      return trimmed
    }

    private fun mapMangayomiStatus(raw: Int?): String = when (raw) {
      0 -> "连载中"
      1 -> "已完结"
      2 -> "已停更"
      3 -> "已取消"
      4 -> "出版完结"
      else -> "更新中"
    }
  }

  private val jsRuntime = MangayomiJsRuntime(appContext, httpClient, onPreferenceUpdated)
  private val spiderHttpClient: OkHttpClient = buildSpiderHttpClient(cookieJar)
  private val tvBoxRuntime = TvBoxJarRuntime(appContext, spiderHttpClient)
  private val jsCacheDir: File? = appContext?.let {
    File(it.filesDir, "archive_store/video_ext_js").apply { mkdirs() }
  }
  private val m3uMemoryCache = LinkedHashMap<String, List<VideoItem>>()

  fun release() {
    jsRuntime.release()
    tvBoxRuntime.clearAll()
  }

  fun consumePendingNativeCrashGuard(): String? = tvBoxRuntime.consumePendingNativeCrashGuard()

  fun clearNativeCrashBlacklist() = tvBoxRuntime.clearNativeCrashBlacklist()

  fun hasCachedExtensionCode(sourceId: String): Boolean {
    val f = jsFileFor(sourceId) ?: return false
    return f.exists() && f.length() > 32
  }

  fun saveExtensionCode(sourceId: String, code: String) {
    jsFileFor(sourceId)?.let { f ->
      runCatching { f.writeText(code) }
    }
  }

  fun deleteExtensionCode(sourceId: String) {
    jsFileFor(sourceId)?.let { runCatching { it.delete() } }
  }

  private fun jsFileFor(sourceId: String): File? {
    val dir = jsCacheDir ?: return null
    val safe = unsafeFileCharRegex.replace(sourceId, "_")
    return File(dir, "$safe.js")
  }

  /**
   * 下载影视配置文本（完整对齐 OK影视 / TVBox：支持中文 IDN 域名、欧歌 `/m/111.php` 自动回退、
   * GitHub 镜像回退、`okhttp/5.3.2` / `okhttp/3.15` / `okhttp/3.12.11` / 自定义 UA 多轮尝试、
   * 自动跳过 HTML 伪装页、伪装图片 `**` 字节级提取 + 403/503 后台 WebView 兜底 + 精确中文故障诊断）。
   */
  suspend fun fetchTextWithMirrors(url: String, customUa: String = ""): Pair<String, String> = withContext(Dispatchers.IO) {
    var lastError: Throwable? = null
    var fallbackHtmlResult: Pair<String, String>? = null
    val rawTrimmed = url.trim()
    val preferOkHttpUa = !rawTrimmed.contains("raw.githubusercontent.com", true) &&
      !rawTrimmed.endsWith(".js", true)

    for (candidate in buildMirrorCandidates(rawTrimmed)) {
      val uaOrder = buildList {
        val cUa = customUa.trim()
        if (cUa.isNotEmpty()) add(cUa)
        if (preferOkHttpUa) {
          add("okhttp/5.3.2")
          add("okhttp/3.15")
          add("okhttp/3.12.11")
          add(BookSourceEngine.DEFAULT_USER_AGENT)
        } else {
          add(BookSourceEngine.DEFAULT_USER_AGENT)
          add("okhttp/5.3.2")
          add("okhttp/3.15")
        }
      }.distinct()

      for (ua in uaOrder) {
        try {
          val text = executeGetText(candidate, userAgent = ua)
          if (text.isNotBlank()) {
            // 许多影视仓源对浏览器 UA 返回 HTML 伪装页（如 <title>装歌API</title>），识别为有效配置才直接返回！
            val looksValid = detectImportFormat(text, candidate) != DetectedVideoImportKind.UNKNOWN ||
              candidate.endsWith(".js", true) ||
              candidate.endsWith(".m3u", true) ||
              candidate.endsWith(".m3u8", true)
            if (looksValid) {
              return@withContext text to candidate
            }
            if (fallbackHtmlResult == null) {
              fallbackHtmlResult = text to candidate
            }
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          lastError = t
          // 域名无法解析时换 UA 无意义，直接跳出当前候选地址
          if (t is UnknownHostException) break
        }
      }
      // 若服务器返回 HTTP 403/503（如 JS 质询/Cookie 跳转），尝试用后台 WebView 拉取一次文本
      val errMsg = lastError?.message.orEmpty()
      if (appContext != null && (errMsg.contains("HTTP 403") || errMsg.contains("HTTP 503"))) {
        val rendered = runCatching {
          WebViewFetcher.fetchRenderedHtml(appContext, candidate, emptyMap(), null)?.first
        }.getOrNull()
        if (!rendered.isNullOrBlank()) {
          val plain = org.jsoup.Jsoup.parse(rendered).text().trim()
          val pick = if (plain.startsWith("{") || plain.startsWith("[") || plain.contains("**") || plain.startsWith("2423")) {
            plain
          } else rendered
          if (detectImportFormat(pick, candidate) != DetectedVideoImportKind.UNKNOWN) {
            return@withContext pick to candidate
          }
        }
      }
    }
    fallbackHtmlResult?.let { return@withContext it }
    throw IllegalStateException(formatFriendlyFetchError(lastError, rawTrimmed))
  }

  private fun formatFriendlyFetchError(t: Throwable?, url: String): String {
    val msg = t?.message.orEmpty()
    return when {
      t is UnknownHostException || msg.contains("Unable to resolve host", true) ->
        "域名无法解析（该接口地址可能已停用或更换，请核对网址）"
      msg.contains("HTTP 403") ->
        "接口服务器拒绝访问 (HTTP 403，可能限制了客户端/地区或需要专用口令)"
      msg.contains("HTTP 404") ->
        "接口地址不存在 (HTTP 404)"
      msg.contains("HTTP 503") ->
        "接口服务器暂不可用或被防火墙拦截 (HTTP 503)"
      msg.contains("timeout", true) || msg.contains("timed out", true) ->
        "连接超时，请检查网络或更换可用线路"
      msg.isNotBlank() -> msg.take(120)
      else -> "无法拉取 $url"
    }
  }

  /** 确保 Mangayomi JS 扩展源码已落盘缓存并返回源码 */
  suspend fun ensureExtensionCode(source: VideoSource, forceRefresh: Boolean = false): String =
    withContext(Dispatchers.IO) {
      val cachedFile = jsFileFor(source.id)
      if (!forceRefresh && cachedFile != null && cachedFile.exists() && cachedFile.length() > 32) {
        return@withContext cachedFile.readText()
      }
      val codeUrl = source.sourceCodeUrl?.takeIf { it.startsWith("http") }
        ?: throw IllegalStateException("「${source.name}」缺少 JS 源码链接")
      val (code, _) = fetchTextWithMirrors(codeUrl)
      if (code.length < 40) throw IllegalStateException("下载的扩展源码为空")
      cachedFile?.writeText(code)
      code
    }

  suspend fun fetchPopular(source: VideoSource, page: Int = 1): VideoFeedPage = withContext(Dispatchers.IO) {
    when (source.kind) {
      VideoSourceKind.BUILTIN_OPEN -> fetchBuiltinFeed(source, page, latest = false)
      VideoSourceKind.TVBOX_SPIDER -> {
        val home = tvBoxRuntime.fetchHomeAndCategories(source)
        VideoFeedPage(
          items = home.items,
          hasNextPage = false,
          categories = home.categories,
          styleType = home.styleType.ifBlank { source.styleType },
          styleRatio = if (home.styleRatio > 0f) home.styleRatio else source.styleRatio,
        )
      }
      VideoSourceKind.MANGAYOMI_JS -> {
        requireJsSupported(source)
        val code = ensureExtensionCode(source)
        val el = jsRuntime.invokeMethod(source, code, "getPopular", "[$page]")
        parseMangayomiFeedPage(el, source)
      }
      VideoSourceKind.MACCMS_JSON -> fetchMacCmsFeed(source, page, query = null)
      VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Feed(source, page, query = null)
      VideoSourceKind.M3U_PLAYLIST -> fetchM3uFeed(source, query = null)
    }
  }

  /** 按分类标签分页浏览影视（TVBox Spider / 苹果 CMS / TVBox T4 专属分类页） */
  suspend fun fetchCategoryFeed(
    source: VideoSource,
    categoryId: String,
    page: Int = 1,
  ): VideoFeedPage = withContext(Dispatchers.IO) {
    when (source.kind) {
      VideoSourceKind.TVBOX_SPIDER -> {
        val pageRes = tvBoxRuntime.fetchCategoryPage(source, categoryId, page)
        VideoFeedPage(
          items = pageRes.items,
          hasNextPage = pageRes.hasMore,
          styleType = pageRes.styleType.ifBlank { source.styleType },
          styleRatio = if (pageRes.styleRatio > 0f) pageRes.styleRatio else source.styleRatio,
        )
      }
      VideoSourceKind.MACCMS_JSON -> fetchMacCmsFeed(source, page, query = null, categoryId = categoryId)
      VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Feed(source, page, query = null, categoryId = categoryId)
      else -> fetchPopular(source, page)
    }
  }

  /** 执行 TVBox 交互配置操作（网盘登录、清除 Cookie、自定义网盘排序、扫码授权、线路配置等） */
  suspend fun executeVideoAction(
    source: VideoSource,
    actionPayload: String,
    isCallback: Boolean = false,
  ): TvBoxActionResult = withContext(Dispatchers.IO) {
    when (source.kind) {
      VideoSourceKind.TVBOX_SPIDER -> tvBoxRuntime.executeAction(source, actionPayload, isCallback = isCallback)
      VideoSourceKind.TVBOX_T4 -> {
        val sep = if (source.apiUrl.contains('?')) '&' else '?'
        val encoded = java.net.URLEncoder.encode(actionPayload, "UTF-8")
        val url = "${source.apiUrl}${sep}ac=action&action=$encoded"
        val raw = runCatching { executeGetText(url, userAgent = "okhttp/5.3.2") }.getOrNull().orEmpty()
        TvBoxJarRuntime.parseActionResponse(raw, source)
      }
      else -> TvBoxActionResult(message = "当前片源不支持配置动作")
    }
  }

  suspend fun fetchLatest(source: VideoSource, page: Int = 1): VideoFeedPage = withContext(Dispatchers.IO) {
    when (source.kind) {
      VideoSourceKind.BUILTIN_OPEN -> fetchBuiltinFeed(source, page, latest = true)
      VideoSourceKind.TVBOX_SPIDER -> {
        val home = tvBoxRuntime.fetchHomeAndCategories(source)
        VideoFeedPage(
          items = home.items,
          hasNextPage = false,
          categories = home.categories,
          styleType = home.styleType.ifBlank { source.styleType },
          styleRatio = if (home.styleRatio > 0f) home.styleRatio else source.styleRatio,
        )
      }
      VideoSourceKind.MANGAYOMI_JS -> {
        requireJsSupported(source)
        val code = ensureExtensionCode(source)
        val el = jsRuntime.invokeMethod(source, code, "getLatestUpdates", "[$page]")
        parseMangayomiFeedPage(el, source)
      }
      VideoSourceKind.MACCMS_JSON -> fetchMacCmsFeed(source, page, query = null)
      VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Feed(source, page, query = null)
      VideoSourceKind.M3U_PLAYLIST -> fetchM3uFeed(source, query = null)
    }
  }

  suspend fun searchSingleSource(source: VideoSource, query: String, page: Int = 1): VideoFeedPage =
    withContext(Dispatchers.IO) {
      val q = query.trim()
      if (q.isEmpty()) return@withContext VideoFeedPage(emptyList(), false)
      when (source.kind) {
        VideoSourceKind.BUILTIN_OPEN -> searchBuiltin(source, q, page)
        VideoSourceKind.TVBOX_SPIDER -> {
          val items = tvBoxRuntime.search(q, source, page)
          VideoFeedPage(items = items, hasNextPage = items.size >= 15)
        }
        VideoSourceKind.MANGAYOMI_JS -> {
          requireJsSupported(source)
          val code = ensureExtensionCode(source)
          val args = "[${MangayomiJsRuntime.quoteJsString(q)}, $page, []]"
          val el = jsRuntime.invokeMethod(source, code, "search", args, timeoutMs = 14_000L)
          parseMangayomiFeedPage(el, source)
        }
        VideoSourceKind.MACCMS_JSON -> fetchMacCmsFeed(source, page, query = q)
        VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Feed(source, page, query = q)
        VideoSourceKind.M3U_PLAYLIST -> fetchM3uFeed(source, query = q)
      }
    }

  /** 并发聚合搜索多个已启用影视扩展（支持真实取消与单源超时） */
  fun searchAcrossSources(
    query: String,
    sources: List<VideoSource>,
    maxConcurrency: Int = 4,
    perSourceTimeoutMs: Long = 12_000L,
  ): Flow<VideoSearchEvent> = channelFlow {
    val q = query.trim()
    val targets = sources.filter { it.enabled && it.isSupportedRuntime }
    if (q.isEmpty() || targets.isEmpty()) return@channelFlow

    val queue = Channel<VideoSource>(Channel.UNLIMITED)
    targets.forEach { queue.trySend(it) }
    queue.close()

    val workers = maxConcurrency.coerceIn(1, 8).coerceAtMost(targets.size)
    coroutineScope {
      repeat(workers) {
        launch(Dispatchers.IO) {
          for (src in queue) {
            val ev = try {
              val page = withTimeoutOrNull(perSourceTimeoutMs) {
                searchSingleSource(src, q, page = 1)
              }
              if (page != null) VideoSearchEvent.SourceFinished(src, page.items)
              else VideoSearchEvent.SourceFinished(src, emptyList(), "请求超时")
            } catch (ce: CancellationException) {
              throw ce
            } catch (t: Throwable) {
              VideoSearchEvent.SourceFinished(src, emptyList(), t.message?.take(64) ?: "解析异常")
            }
            send(ev)
          }
        }
      }
    }
  }

  suspend fun fetchDetail(item: VideoItem, source: VideoSource): Pair<VideoItem, List<VideoEpisode>> =
    withContext(Dispatchers.IO) {
      if (item.isLocal) {
        val ep = VideoEpisode(
          index = 0,
          name = item.title,
          url = item.localUri ?: item.link,
          group = "本地文件",
          directStreamUrl = item.localUri ?: item.link,
        )
        return@withContext item.copy(totalEpisodes = 1) to listOf(ep)
      }
      when (source.kind) {
        VideoSourceKind.BUILTIN_OPEN -> fetchBuiltinDetail(item, source)
        VideoSourceKind.TVBOX_SPIDER -> tvBoxRuntime.fetchDetail(item, source)
        VideoSourceKind.MANGAYOMI_JS -> {
          requireJsSupported(source)
          val code = ensureExtensionCode(source)
          val args = "[${MangayomiJsRuntime.quoteJsString(item.link)}]"
          val el = jsRuntime.invokeMethod(source, code, "getDetail", args, timeoutMs = 24_000L)
          parseMangayomiDetail(el, item, source)
        }
        VideoSourceKind.MACCMS_JSON -> fetchMacCmsDetail(item, source)
        VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Detail(item, source)
        VideoSourceKind.M3U_PLAYLIST -> {
          val ep = VideoEpisode(
            index = 0,
            name = "直播 / 正片",
            url = item.link,
            group = item.status.ifBlank { "M3U" },
            directStreamUrl = item.link,
          )
          item.copy(totalEpisodes = 1) to listOf(ep)
        }
      }
    }

  suspend fun fetchVideoStreams(episode: VideoEpisode, source: VideoSource): List<VideoStreamCandidate> =
    withContext(Dispatchers.IO) {
      if (!episode.directStreamUrl.isNullOrBlank() &&
        source.kind != VideoSourceKind.MANGAYOMI_JS &&
        source.kind != VideoSourceKind.TVBOX_SPIDER
      ) {
        if (source.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID) {
          val multi = VideoShowcaseCatalog.streamsFor(episode.url)
          if (multi.isNotEmpty()) return@withContext multi
        }
        return@withContext listOf(
          VideoStreamCandidate(
            url = episode.directStreamUrl,
            originalUrl = episode.directStreamUrl,
            quality = "${episode.group} · 直连",
            headers = buildDefaultStreamHeaders(source.baseUrl),
          ),
        )
      }
      when (source.kind) {
        VideoSourceKind.BUILTIN_OPEN -> {
          if (source.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID) {
            VideoShowcaseCatalog.streamsFor(episode.url)
          } else {
            listOf(VideoStreamCandidate(url = episode.url, quality = "Archive.org MP4"))
          }
        }
        VideoSourceKind.MANGAYOMI_JS -> {
          requireJsSupported(source)
          val code = ensureExtensionCode(source)
          val args = "[${MangayomiJsRuntime.quoteJsString(episode.url)}]"
          val el = jsRuntime.invokeMethod(source, code, "getVideoList", args, timeoutMs = 28_000L)
          parseMangayomiStreams(el, source)
        }
        VideoSourceKind.TVBOX_SPIDER -> tvBoxRuntime.resolvePlayerStreams(episode, source)
        VideoSourceKind.TVBOX_T4 -> fetchTvBoxT4Streams(episode, source)
        VideoSourceKind.MACCMS_JSON, VideoSourceKind.M3U_PLAYLIST -> listOf(
          VideoStreamCandidate(
            url = episode.url,
            originalUrl = episode.url,
            quality = episode.group,
            headers = buildDefaultStreamHeaders(source.baseUrl),
          ),
        )
      }
    }

  /** 读取 Mangayomi 扩展通过 `getSourcePreferences()` 声明的可配置项 */
  suspend fun fetchSourcePreferences(source: VideoSource): List<VideoSourcePreferenceItem> =
    withContext(Dispatchers.IO) {
      if (source.kind != VideoSourceKind.MANGAYOMI_JS || !source.isSupportedRuntime) return@withContext emptyList()
      val code = ensureExtensionCode(source)
      val el = runCatching {
        jsRuntime.invokeMethod(source, code, "getSourcePreferences", "[]", timeoutMs = 6_000L)
      }.getOrNull() ?: return@withContext emptyList()
      val arr = el as? JsonArray ?: return@withContext emptyList()
      arr.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val key = obj["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (key.isEmpty()) return@mapNotNull null
        when {
          obj["editTextPreference"] is JsonObject -> {
            val p = obj["editTextPreference"]!!.jsonObject
            VideoSourcePreferenceItem(
              key = key,
              title = p["title"]?.jsonPrimitive?.contentOrNull ?: key,
              summary = p["summary"]?.jsonPrimitive?.contentOrNull.orEmpty(),
              type = "edit",
              defaultValue = p["value"]?.jsonPrimitive?.contentOrNull ?: p["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
          }
          obj["switchPreferenceCompat"] is JsonObject || obj["checkBoxPreference"] is JsonObject -> {
            val p = (obj["switchPreferenceCompat"] ?: obj["checkBoxPreference"])!!.jsonObject
            VideoSourcePreferenceItem(
              key = key,
              title = p["title"]?.jsonPrimitive?.contentOrNull ?: key,
              summary = p["summary"]?.jsonPrimitive?.contentOrNull.orEmpty(),
              type = "switch",
              defaultValue = (p["value"]?.jsonPrimitive?.booleanOrNull ?: false).toString(),
            )
          }
          obj["listPreference"] is JsonObject -> {
            val p = obj["listPreference"]!!.jsonObject
            val entries = (p["entries"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val values = (p["entryValues"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val valIdx = p["valueIndex"]?.jsonPrimitive?.intOrNull ?: 0
            VideoSourcePreferenceItem(
              key = key,
              title = p["title"]?.jsonPrimitive?.contentOrNull ?: key,
              summary = p["summary"]?.jsonPrimitive?.contentOrNull.orEmpty(),
              type = "list",
              defaultValue = values.getOrNull(valIdx).orEmpty(),
              entries = entries,
              entryValues = values,
            )
          }
          else -> null
        }
      }
    }

  private fun requireJsSupported(source: VideoSource) {
    if (source.sourceCodeLanguage != 1) {
      throw IllegalStateException("「${source.name}」为 Dart 扩展，当前仅支持 JavaScript 扩展")
    }
  }

  private fun buildDefaultStreamHeaders(baseUrl: String): Map<String, String> {
    val ref = BookSourceEngine.sanitizeReferer(baseUrl)
    return buildMap {
      put("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT)
      if (ref != null) put("Referer", ref)
    }
  }

  // region Mangayomi 返回结构解析

  private fun parseMangayomiFeedPage(el: JsonElement, source: VideoSource): VideoFeedPage {
    val obj = el as? JsonObject
    val listEl = when {
      obj != null -> obj["list"] as? JsonArray
      el is JsonArray -> el
      else -> null
    } ?: return VideoFeedPage(emptyList(), false)
    val hasNext = obj?.get("hasNextPage")?.jsonPrimitive?.booleanOrNull ?: false
    val safeRef = BookSourceEngine.sanitizeReferer(source.baseUrl)
    val items = listEl.mapNotNull { entry ->
      val o = entry as? JsonObject ?: return@mapNotNull null
      val name = SearchRelevance.sanitizeText(
        o["name"]?.jsonPrimitive?.contentOrNull
          ?: o["title"]?.jsonPrimitive?.contentOrNull
          ?: "",
      )
      val link = (o["link"]?.jsonPrimitive?.contentOrNull ?: o["url"]?.jsonPrimitive?.contentOrNull ?: "").trim()
      if (name.isEmpty() || link.isEmpty()) return@mapNotNull null
      val img = (o["imageUrl"]?.jsonPrimitive?.contentOrNull ?: o["poster"]?.jsonPrimitive?.contentOrNull)
        ?.trim()
        ?.let { resolveRelative(source.baseUrl, it) }
        ?.takeIf { it.startsWith("http") }
      VideoItem(
        id = "${source.id}:${abs("$name|$link".hashCode())}",
        title = name,
        catalogCode = generateVideoCode("${source.id}|$link|$name"),
        link = link,
        posterUrl = img,
        posterReferer = safeRef,
        sourceId = source.id,
        sourceName = source.name,
        lang = source.displayLang,
        status = "番剧",
      )
    }
    return VideoFeedPage(items = items, hasNextPage = hasNext)
  }

  private fun parseMangayomiDetail(
    el: JsonElement,
    original: VideoItem,
    source: VideoSource,
  ): Pair<VideoItem, List<VideoEpisode>> {
    val obj = el as? JsonObject ?: return original to emptyList()
    val name = SearchRelevance.sanitizeText(obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      .ifBlank { original.title }
    val img = obj["imageUrl"]?.jsonPrimitive?.contentOrNull?.trim()
      ?.let { resolveRelative(source.baseUrl, it) }
      ?.takeIf { it.startsWith("http") }
      ?: original.posterUrl
    val desc = SearchRelevance.sanitizeRichText(obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty())
      .ifBlank { original.description }
    val author = SearchRelevance.sanitizeAuthor(obj["author"]?.jsonPrimitive?.contentOrNull.orEmpty())
      .ifBlank { original.director }
    val statusInt = obj["status"]?.jsonPrimitive?.intOrNull
    val statusStr = if (statusInt != null) mapMangayomiStatus(statusInt) else original.status
    val genres = when (val g = obj["genre"]) {
      is JsonArray -> g.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
      is JsonPrimitive -> g.contentOrNull.orEmpty().split(",", "、").map { it.trim() }.filter { it.isNotEmpty() }
      else -> original.genres
    }

    val rawChapters = (obj["chapters"] as? JsonArray) ?: (obj["episodes"] as? JsonArray) ?: JsonArray(emptyList())
    // Mangayomi 约定 chapters 常按最新集在前返回；这里保留序号并在 UI 默认正序/倒序可一键切
    val episodes = rawChapters.mapIndexedNotNull { idx, ch ->
      val co = ch as? JsonObject ?: return@mapIndexedNotNull null
      val epName = SearchRelevance.sanitizeText(co["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { "第 ${idx + 1} 集" }
      val epUrl = (co["url"]?.jsonPrimitive?.contentOrNull ?: "").trim()
      if (epUrl.isEmpty()) return@mapIndexedNotNull null
      val group = SearchRelevance.sanitizeText(co["scanlator"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { "主线路" }
      val date = co["dateUpload"]?.jsonPrimitive?.contentOrNull.orEmpty()
      VideoEpisode(index = idx, name = epName, url = epUrl, group = group, dateUpload = date)
    }

    val updated = original.copy(
      title = name,
      posterUrl = img,
      description = desc,
      director = author,
      status = statusStr,
      genres = genres.take(6),
      totalEpisodes = episodes.size,
    )
    return updated to episodes
  }

  private fun parseMangayomiStreams(el: JsonElement, source: VideoSource): List<VideoStreamCandidate> {
    val arr = el as? JsonArray ?: return emptyList()
    return arr.mapNotNull { item ->
      val o = item as? JsonObject ?: return@mapNotNull null
      val url = (o["url"]?.jsonPrimitive?.contentOrNull ?: o["originalUrl"]?.jsonPrimitive?.contentOrNull ?: "").trim()
      if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
      val quality = SearchRelevance.sanitizeText(o["quality"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { if (url.contains(".m3u8", true)) "HLS 自适应" else "MP4 直连" }
      val rawHeaders = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
        val rawVal = (v as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val safe = if (k.equals("Referer", true)) BookSourceEngine.sanitizeReferer(rawVal)
        else BookSourceEngine.sanitizeHeaderValue(rawVal)
        safe?.let { k to it }
      }?.toMap().orEmpty()
      val mergedHeaders = buildDefaultStreamHeaders(source.baseUrl) + rawHeaders
      val subs = (o["subtitles"] as? JsonArray)?.mapNotNull { s ->
        val so = s as? JsonObject ?: return@mapNotNull null
        val file = (so["file"]?.jsonPrimitive?.contentOrNull ?: so["url"]?.jsonPrimitive?.contentOrNull ?: "").trim()
        if (!file.startsWith("http")) return@mapNotNull null
        val label = so["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "字幕" }
        VideoSubtitleTrack(file = file, label = label)
      }.orEmpty()
      VideoStreamCandidate(
        url = url,
        originalUrl = o["originalUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { url },
        quality = quality,
        headers = mergedHeaders,
        subtitles = subs,
      )
    }.distinctBy { it.url }
  }

  // endregion

  // region 内置开源/公版直连源（Blender Open Movies + Internet Archive）

  private suspend fun fetchBuiltinFeed(source: VideoSource, page: Int, latest: Boolean): VideoFeedPage {
    if (source.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID) {
      val list = if (latest) VideoShowcaseCatalog.openMovies.sortedByDescending { it.year } else VideoShowcaseCatalog.openMovies
      return VideoFeedPage(items = if (page == 1) list else emptyList(), hasNextPage = false)
    }
    val sort = if (latest) "publicdate+desc" else "downloads+desc"
    val apiUrl = "https://archive.org/advancedsearch.php" +
      "?q=mediatype%3Amovies+AND+collection%3A(classic_cartoons+OR+sci_fi_horror+OR+animationandcartoons+OR+feature_films)+AND+format%3AMPEG4" +
      "&fl[]=identifier&fl[]=title&fl[]=year&fl[]=creator&fl[]=description&fl[]=runtime" +
      "&sort[]=$sort&rows=18&page=$page&output=json"
    return parseArchiveOrgSearch(executeGetText(apiUrl), source, page)
  }

  private suspend fun searchBuiltin(source: VideoSource, query: String, page: Int): VideoFeedPage {
    if (source.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID) {
      val q = query.lowercase()
      val hits = VideoShowcaseCatalog.openMovies.filter {
        it.title.lowercase().contains(q) || it.description.lowercase().contains(q) || it.genres.any { g -> g.lowercase().contains(q) }
      }
      return VideoFeedPage(hits, hasNextPage = false)
    }
    val encoded = URLEncoder.encode(query, "UTF-8")
    val apiUrl = "https://archive.org/advancedsearch.php" +
      "?q=mediatype%3Amovies+AND+format%3AMPEG4+AND+(title%3A$encoded+OR+description%3A$encoded)" +
      "&fl[]=identifier&fl[]=title&fl[]=year&fl[]=creator&fl[]=description&fl[]=runtime" +
      "&sort[]=downloads+desc&rows=18&page=$page&output=json"
    return parseArchiveOrgSearch(executeGetText(apiUrl), source, page)
  }

  private fun parseArchiveOrgSearch(raw: String, source: VideoSource, page: Int): VideoFeedPage {
    val resp = json.parseToJsonElement(raw).jsonObject["response"]?.jsonObject ?: return VideoFeedPage(emptyList(), false)
    val numFound = resp["numFound"]?.jsonPrimitive?.intOrNull ?: 0
    val docs = resp["docs"]?.jsonArray ?: return VideoFeedPage(emptyList(), false)
    val items = docs.mapNotNull { d ->
      val o = d as? JsonObject ?: return@mapNotNull null
      val ident = o["identifier"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val title = SearchRelevance.sanitizeText(extractStringOrFirst(o["title"]))
      if (ident.isEmpty() || title.isEmpty()) return@mapNotNull null
      VideoItem(
        id = "${source.id}:$ident",
        title = title,
        catalogCode = generateVideoCode(ident),
        link = ident,
        posterUrl = "https://archive.org/services/img/$ident",
        sourceId = source.id,
        sourceName = source.name,
        lang = "公版",
        year = extractStringOrFirst(o["year"]).take(4),
        status = "公版正片",
        qualityHint = "MP4",
        durationHint = extractStringOrFirst(o["runtime"]).take(10),
        director = SearchRelevance.sanitizeText(extractStringOrFirst(o["creator"])).take(40),
        genres = listOf("Internet Archive", "公版影片"),
        description = SearchRelevance.sanitizeRichText(extractStringOrFirst(o["description"])).take(500),
        totalEpisodes = 1,
      )
    }
    return VideoFeedPage(items = items, hasNextPage = page * 18 < numFound)
  }

  private suspend fun fetchBuiltinDetail(item: VideoItem, source: VideoSource): Pair<VideoItem, List<VideoEpisode>> {
    if (source.id == VideoShowcaseCatalog.SOURCE_BLENDER_ID) {
      val eps = VideoShowcaseCatalog.episodesFor(item)
      return item.copy(totalEpisodes = eps.size) to eps
    }
    val metaRaw = executeGetText("https://archive.org/metadata/${URLEncoder.encode(item.link, "UTF-8")}")
    val root = json.parseToJsonElement(metaRaw).jsonObject
    val files = root["files"] as? JsonArray ?: JsonArray(emptyList())
    val mp4Files = files.mapNotNull { f ->
      val fo = f as? JsonObject ?: return@mapNotNull null
      val name = fo["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
      if (!name.endsWith(".mp4", true) && !name.endsWith(".mkv", true) && !name.endsWith(".webm", true)) return@mapNotNull null
      if (name.contains(".ia.mp4", true) && files.size > 4) return@mapNotNull name to 1
      name to 2
    }.sortedByDescending { it.second }.take(24)

    val episodes = mp4Files.mapIndexed { idx, (fileName, _) ->
      val encodedFile = fileName.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
      val streamUrl = "https://archive.org/download/${item.link}/$encodedFile"
      val label = if (mp4Files.size == 1) "正片 · MP4" else fileName.substringAfterLast('/').substringBeforeLast('.')
      VideoEpisode(index = idx, name = label, url = streamUrl, group = "Archive.org", directStreamUrl = streamUrl)
    }
    return item.copy(totalEpisodes = episodes.size) to episodes
  }

  private fun extractStringOrFirst(el: JsonElement?): String = when (el) {
    is JsonPrimitive -> el.contentOrNull.orEmpty()
    is JsonArray -> (el.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
    else -> ""
  }

  // endregion

  // region 苹果 CMS v10 (JSON + XML) / TVBox T4 / M3U 协议

  private suspend fun fetchMacCmsFeed(
    source: VideoSource,
    page: Int,
    query: String?,
    categoryId: String? = null,
  ): VideoFeedPage {
    val base = normalizeNetworkUrl(trailingSlashRegex.replace(source.apiUrl.ifBlank { source.baseUrl }.trim(), ""))
    val sep = if (base.contains("?")) "&" else "?"
    val url = when {
      !query.isNullOrBlank() -> "$base${sep}ac=videolist&wd=${URLEncoder.encode(query, "UTF-8")}&pg=$page"
      !categoryId.isNullOrBlank() -> "$base${sep}ac=videolist&t=${URLEncoder.encode(categoryId, "UTF-8")}&pg=$page"
      else -> "$base${sep}ac=videolist&pg=$page"
    }
    val raw = executeGetText(url)
    val trimmed = raw.trimStart()
    if (trimmed.startsWith("<")) {
      return parseMacCmsXmlFeed(trimmed, source, page)
    }
    val root = json.parseToJsonElement(trimmed).jsonObject
    val pageCount = root["pagecount"]?.jsonPrimitive?.intOrNull ?: 1
    val cats = (root["class"] as? JsonArray)?.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val tid = o["type_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val tname = SearchRelevance.sanitizeText(o["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      if (tid.isNotEmpty() && tname.isNotEmpty()) VideoCategory(tid, tname) else null
    }.orEmpty()
    val list = root["list"] as? JsonArray ?: return VideoFeedPage(emptyList(), false, categories = cats)
    val items = list.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val vodId = o["vod_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val title = SearchRelevance.sanitizeText(o["vod_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      if (vodId.isEmpty() || title.isEmpty()) return@mapNotNull null
      val pic = o["vod_pic"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
      val remarks = SearchRelevance.sanitizeText(o["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val year = o["vod_year"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val typeName = o["type_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val content = SearchRelevance.sanitizeRichText(o["vod_content"]?.jsonPrimitive?.contentOrNull ?: o["vod_blurb"]?.jsonPrimitive?.contentOrNull.orEmpty())
      VideoItem(
        id = "${source.id}:$vodId",
        title = title,
        catalogCode = generateVideoCode("${source.id}|$vodId"),
        link = vodId,
        posterUrl = pic,
        posterReferer = BookSourceEngine.sanitizeReferer(source.baseUrl),
        sourceId = source.id,
        sourceName = source.name,
        lang = source.displayLang,
        year = year.take(4),
        status = remarks.ifBlank { typeName.ifBlank { "正片" } },
        director = SearchRelevance.sanitizeText(o["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty()),
        genres = listOfNotNull(typeName.takeIf { it.isNotBlank() }),
        description = content,
      )
    }
    return VideoFeedPage(items = items, hasNextPage = page < pageCount, categories = cats)
  }

  private fun parseMacCmsXmlFeed(xml: String, source: VideoSource, page: Int): VideoFeedPage {
    val doc = org.jsoup.Jsoup.parse(xml, "", org.jsoup.parser.Parser.xmlParser())
    val pageCount = doc.selectFirst("list")?.attr("pagecount")?.toIntOrNull() ?: 1
    val items = doc.select("video").mapNotNull { v ->
      val vodId = v.selectFirst("id")?.text()?.trim().orEmpty()
      val title = SearchRelevance.sanitizeText(v.selectFirst("name")?.text().orEmpty())
      if (vodId.isEmpty() || title.isEmpty()) return@mapNotNull null
      val pic = v.selectFirst("pic")?.text()?.trim()?.takeIf { it.startsWith("http") }
      val note = SearchRelevance.sanitizeText(v.selectFirst("note")?.text().orEmpty())
      val year = v.selectFirst("year")?.text()?.trim().orEmpty()
      val type = v.selectFirst("type")?.text()?.trim().orEmpty()
      val des = SearchRelevance.sanitizeRichText(v.selectFirst("des")?.text().orEmpty())
      VideoItem(
        id = "${source.id}:$vodId",
        title = title,
        catalogCode = generateVideoCode("${source.id}|$vodId"),
        link = vodId,
        posterUrl = pic,
        posterReferer = BookSourceEngine.sanitizeReferer(source.baseUrl),
        sourceId = source.id,
        sourceName = source.name,
        lang = source.displayLang,
        year = year.take(4),
        status = note.ifBlank { type.ifBlank { "正片" } },
        director = SearchRelevance.sanitizeText(v.selectFirst("director")?.text().orEmpty()),
        genres = listOfNotNull(type.takeIf { it.isNotBlank() }),
        description = des,
      )
    }
    return VideoFeedPage(items = items, hasNextPage = page < pageCount)
  }

  private suspend fun fetchMacCmsDetail(item: VideoItem, source: VideoSource): Pair<VideoItem, List<VideoEpisode>> {
    val base = normalizeNetworkUrl(trailingSlashRegex.replace(source.apiUrl.ifBlank { source.baseUrl }.trim(), ""))
    val sep = if (base.contains("?")) "&" else "?"
    val raw = executeGetText("$base${sep}ac=detail&ids=${URLEncoder.encode(item.link, "UTF-8")}")
    val trimmed = raw.trimStart()
    if (trimmed.startsWith("<")) {
      val doc = org.jsoup.Jsoup.parse(trimmed, "", org.jsoup.parser.Parser.xmlParser())
      val v = doc.selectFirst("video") ?: return item to emptyList()
      val dds = v.select("dl dd")
      val playFrom = dds.joinToString("$$$") { it.attr("flag").ifBlank { "主线路" } }
      val playUrl = dds.joinToString("$$$") { it.text().trim() }
      val eps = parseMacCmsEpisodes(playFrom, playUrl)
      val updated = item.copy(
        description = SearchRelevance.sanitizeRichText(v.selectFirst("des")?.text().orEmpty()).ifBlank { item.description },
        director = SearchRelevance.sanitizeText(v.selectFirst("director")?.text().orEmpty()).ifBlank { item.director },
        status = SearchRelevance.sanitizeText(v.selectFirst("note")?.text().orEmpty()).ifBlank { item.status },
        totalEpisodes = eps.size,
      )
      return updated to eps
    }
    val first = (json.parseToJsonElement(trimmed).jsonObject["list"] as? JsonArray)?.firstOrNull() as? JsonObject
      ?: return item to emptyList()
    val playFrom = first["vod_play_from"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val playUrl = first["vod_play_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val eps = parseMacCmsEpisodes(playFrom, playUrl)
    val updated = item.copy(
      description = SearchRelevance.sanitizeRichText(first["vod_content"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.description },
      director = SearchRelevance.sanitizeText(first["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.director },
      status = SearchRelevance.sanitizeText(first["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.status },
      totalEpisodes = eps.size,
    )
    return updated to eps
  }

  private suspend fun fetchTvBoxT4Feed(
    source: VideoSource,
    page: Int,
    query: String?,
    categoryId: String? = null,
  ): VideoFeedPage {
    val base = normalizeNetworkUrl(trailingSlashRegex.replace(source.apiUrl.ifBlank { source.baseUrl }.trim(), ""))
    val sep = if (base.contains("?")) "&" else "?"
    val url = when {
      !query.isNullOrBlank() -> "$base${sep}wd=${URLEncoder.encode(query, "UTF-8")}&pg=$page"
      !categoryId.isNullOrBlank() -> "$base${sep}ac=list&t=${URLEncoder.encode(categoryId, "UTF-8")}&pg=$page"
      else -> "$base${sep}ac=list&pg=$page"
    }
    val raw = executeGetText(url, userAgent = "okhttp/3.15")
    val root = json.parseToJsonElement(raw).jsonObject
    val pageCount = root["pagecount"]?.jsonPrimitive?.intOrNull ?: 1
    val cats = (root["class"] as? JsonArray)?.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val tid = o["type_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val tname = SearchRelevance.sanitizeText(o["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      if (tid.isNotEmpty() && tname.isNotEmpty()) VideoCategory(tid, tname) else null
    }.orEmpty()
    val list = root["list"] as? JsonArray ?: return VideoFeedPage(emptyList(), false, categories = cats)
    val items = list.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val vodId = o["vod_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
      val title = SearchRelevance.sanitizeText(o["vod_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
      if (vodId.isEmpty() || title.isEmpty()) return@mapNotNull null
      val pic = o["vod_pic"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
      val remarks = SearchRelevance.sanitizeText(o["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty())
      val year = o["vod_year"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val typeName = o["type_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      VideoItem(
        id = "${source.id}:$vodId",
        title = title,
        catalogCode = generateVideoCode("${source.id}|$vodId"),
        link = vodId,
        posterUrl = pic,
        posterReferer = BookSourceEngine.sanitizeReferer(source.baseUrl),
        sourceId = source.id,
        sourceName = source.name,
        lang = source.displayLang,
        year = year.take(4),
        status = remarks.ifBlank { typeName.ifBlank { "正片" } },
        genres = listOfNotNull(typeName.takeIf { it.isNotBlank() }),
      )
    }
    return VideoFeedPage(items = items, hasNextPage = page < pageCount, categories = cats)
  }

  private suspend fun fetchTvBoxT4Detail(item: VideoItem, source: VideoSource): Pair<VideoItem, List<VideoEpisode>> {
    val base = normalizeNetworkUrl(trailingSlashRegex.replace(source.apiUrl.ifBlank { source.baseUrl }.trim(), ""))
    val sep = if (base.contains("?")) "&" else "?"
    val raw = executeGetText("$base${sep}ac=detail&ids=${URLEncoder.encode(item.link, "UTF-8")}", userAgent = "okhttp/3.15")
    val first = (json.parseToJsonElement(raw).jsonObject["list"] as? JsonArray)?.firstOrNull() as? JsonObject
      ?: return item to emptyList()
    val playFrom = first["vod_play_from"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val playUrl = first["vod_play_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val eps = parseMacCmsEpisodes(playFrom, playUrl).map { ep ->
      if (ep.directStreamUrl == null) ep.copy(url = "${ep.group}|||${ep.url}") else ep
    }
    val updated = item.copy(
      description = SearchRelevance.sanitizeRichText(first["vod_content"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.description },
      director = SearchRelevance.sanitizeText(first["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.director },
      status = SearchRelevance.sanitizeText(first["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty())
        .ifBlank { item.status },
      totalEpisodes = eps.size,
    )
    return updated to eps
  }

  private suspend fun fetchTvBoxT4Streams(episode: VideoEpisode, source: VideoSource): List<VideoStreamCandidate> {
    if (!episode.directStreamUrl.isNullOrBlank()) {
      return listOf(
        VideoStreamCandidate(
          url = episode.directStreamUrl,
          originalUrl = episode.directStreamUrl,
          quality = "${episode.group} · 直连",
          headers = buildDefaultStreamHeaders(source.baseUrl),
        ),
      )
    }
    val flag = episode.url.substringBefore("|||", episode.group)
    val rawPlay = episode.url.substringAfter("|||", episode.url)
    val base = normalizeNetworkUrl(trailingSlashRegex.replace(source.apiUrl.ifBlank { source.baseUrl }.trim(), ""))
    val sep = if (base.contains("?")) "&" else "?"
    val reqUrl = "$base${sep}play=${URLEncoder.encode(rawPlay, "UTF-8")}&flag=${URLEncoder.encode(flag, "UTF-8")}"
    val raw = executeGetText(reqUrl, userAgent = "okhttp/3.15")
    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
    val streamUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    if (!streamUrl.startsWith("http://") && !streamUrl.startsWith("https://")) return emptyList()
    val hdrMap = (obj["header"] as? JsonObject)?.mapNotNull { (k, v) ->
      (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
    }?.toMap().orEmpty()
    return listOf(
      VideoStreamCandidate(
        url = streamUrl,
        originalUrl = streamUrl,
        quality = "$flag · T4",
        headers = buildDefaultStreamHeaders(source.baseUrl) + hdrMap,
      ),
    )
  }

  private suspend fun fetchM3uFeed(source: VideoSource, query: String?): VideoFeedPage {
    val cached = synchronized(m3uMemoryCache) { m3uMemoryCache[source.id] }
    val all = cached ?: run {
      val local = jsFileFor(source.id)?.takeIf { it.exists() && it.length() > 12 }?.readText()
      val text = local ?: fetchTextWithMirrors(source.sourceCodeUrl ?: source.baseUrl).first.also {
        saveExtensionCode(source.id, it)
      }
      parseM3uPlaylist(text, source).also { parsed ->
        synchronized(m3uMemoryCache) { m3uMemoryCache[source.id] = parsed }
      }
    }
    val filtered = if (query.isNullOrBlank()) all else {
      val q = query.lowercase()
      all.filter { it.title.lowercase().contains(q) || it.status.lowercase().contains(q) }
    }
    return VideoFeedPage(items = filtered.take(120), hasNextPage = false)
  }

  // endregion

  private fun resolveRelative(baseUrl: String, relative: String): String {
    if (relative.startsWith("http://") || relative.startsWith("https://")) return relative
    if (relative.startsWith("//")) return "https:$relative"
    return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
  }

  private suspend fun executeGetText(
    url: String,
    userAgent: String = BookSourceEngine.DEFAULT_USER_AGENT,
  ): String = suspendCancellableCoroutine { cont ->
    val safeUrl = normalizeNetworkUrl(url)
    val req = Request.Builder()
      .url(safeUrl)
      .header("User-Agent", userAgent)
      .build()
    val call = httpClient.newCall(req)
    cont.invokeOnCancellation { runCatching { call.cancel() } }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        try {
          response.use { resp ->
            if (!resp.isSuccessful) {
              if (cont.isActive) cont.resumeWithException(IllegalStateException("HTTP ${resp.code}"))
              return
            }
            val buf = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            resp.body?.byteStream()?.use { stream ->
              while (true) {
                val r = stream.read(buf)
                if (r <= 0) break
                val n = r.coerceAtMost(MAX_FETCH_BYTES - total)
                out.write(buf, 0, n)
                total += n
                if (total >= MAX_FETCH_BYTES) break
              }
            }
            if (cont.isActive) cont.resume(extractTextFromRawBytes(out.toByteArray()))
          }
        } catch (t: Throwable) {
          if (cont.isActive) cont.resumeWithException(t)
        }
      }
    })
  }
}
