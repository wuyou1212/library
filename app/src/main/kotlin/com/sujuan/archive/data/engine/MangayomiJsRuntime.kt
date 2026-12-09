package com.sujuan.archive.data.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.sujuan.archive.data.model.VideoSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import org.seimicrawler.xpath.JXDocument
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Mangayomi JavaScript 扩展运行时（基于系统离屏 WebView Chromium V8 引擎）。
 *
 * 架构亮点：
 * - **零额外 `.so` 体积**：支持完整 ES2024（`class extends`、`async/await`、`Promise.all`、`?.`、`??`、`BigInt`、`TextEncoder`/`TextDecoder`、`atob`/`btoa`）。
 * - **完全隔离的网络代理**：沙箱禁用 WebView 自身网络加载（`blockNetworkLoads = true`），全部 `new Client().get/post/put/delete/head` 均异步桥接到 OkHttp 线程池执行，彻底绕开浏览器 CORS 限制，完整透传 `Referer`/`Origin`/`Cookie`/`User-Agent`，并发 `Promise.all` 真正并行不阻塞。
 * - **原生 Jsoup + XPath DOM**：`new Document(html)` / `Element` 桥接到 Jsoup，完整兼容 `:contains(...)`、`:has(...)`、`selectFirst`、`xpath`、`getHref`、`getSrc`、`getImg`、`attr`、`text`、`ownText`、`innerHtml`、`outerHtml`，任务结束自动释放句柄零泄漏。
 * - **CryptoJS / OpenSSL AES / unpackJs**：提供 `decryptAESCryptoJS`、`encryptAESCryptoJS`、`cryptoHandler`、`aesDecrypt`、`aesEncrypt`、`unpackJs`、`parseDates`、`SharedPreferences` 与 `String.prototype` 扩展方法。
 */
class MangayomiJsRuntime(
  private val appContext: Context?,
  private val httpClient: OkHttpClient,
  private val onPreferenceUpdated: (sourceId: String, key: String, value: String) -> Unit = { _, _, _ -> },
) {

  companion object {
    private const val MAX_HTTP_BODY_BYTES = 3 * 1024 * 1024 // 单次扩展 API 响应上限 3 MB
    private val json = BookSourceEngine.lenientJson

    /**
     * CryptoJS 兼容的 OpenSSL `Salted__` AES-256-CBC 解密（EVP_BytesToKey MD5 密钥派生）。
     */
    fun decryptAesCryptoJs(cipherBase64: String, passphrase: String): String {
      if (cipherBase64.isBlank() || passphrase.isEmpty()) return ""
      return runCatching {
        val raw = Base64.getMimeDecoder().decode(cipherBase64.trim())
        if (raw.size < 16) return ""
        val prefix = String(raw, 0, 8, Charsets.US_ASCII)
        if (prefix != "Salted__") return ""
        val salt = raw.copyOfRange(8, 16)
        val ciphertext = raw.copyOfRange(16, raw.size)
        val (key, iv) = evpBytesToKey(passphrase.toByteArray(Charsets.UTF_8), salt, keyLen = 32, ivLen = 16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
      }.getOrDefault("")
    }

    /**
     * CryptoJS 兼容的 OpenSSL `Salted__` AES-256-CBC 加密。
     */
    fun encryptAesCryptoJs(plainText: String, passphrase: String): String {
      if (passphrase.isEmpty()) return ""
      return runCatching {
        val salt = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val (key, iv) = evpBytesToKey(passphrase.toByteArray(Charsets.UTF_8), salt, keyLen = 32, ivLen = 16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val out = ByteArray(16 + encrypted.size)
        "Salted__".toByteArray(Charsets.US_ASCII).copyInto(out, 0)
        salt.copyInto(out, 8)
        encrypted.copyInto(out, 16)
        Base64.getEncoder().encodeToString(out)
      }.getOrDefault("")
    }

    private fun evpBytesToKey(password: ByteArray, salt: ByteArray, keyLen: Int, ivLen: Int): Pair<ByteArray, ByteArray> {
      val total = keyLen + ivLen
      val derived = ByteArray(total)
      var offset = 0
      var prev = ByteArray(0)
      val md5 = MessageDigest.getInstance("MD5")
      while (offset < total) {
        md5.reset()
        if (prev.isNotEmpty()) md5.update(prev)
        md5.update(password)
        md5.update(salt)
        prev = md5.digest()
        val take = prev.size.coerceAtMost(total - offset)
        prev.copyInto(derived, offset, 0, take)
        offset += take
      }
      return derived.copyOfRange(0, keyLen) to derived.copyOfRange(keyLen, total)
    }

    fun aesCbcTransform(input: String, keyStr: String, ivStr: String, encrypt: Boolean): String {
      if (input.isEmpty() || keyStr.isEmpty()) return ""
      return runCatching {
        val keyBytes = keyStr.toByteArray(Charsets.UTF_8)
        val paddedKey = when {
          keyBytes.size <= 16 -> keyBytes.copyOf(16)
          keyBytes.size <= 24 -> keyBytes.copyOf(24)
          else -> keyBytes.copyOf(32)
        }
        val ivBytes = ivStr.toByteArray(Charsets.UTF_8).copyOf(16)
        val cipher = Cipher.getInstance(if (ivStr.isEmpty()) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding")
        val spec = SecretKeySpec(paddedKey, "AES")
        if (ivStr.isEmpty()) cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, spec)
        else cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, spec, IvParameterSpec(ivBytes))
        if (encrypt) {
          Base64.getEncoder().encodeToString(cipher.doFinal(input.toByteArray(Charsets.UTF_8)))
        } else {
          val raw = Base64.getMimeDecoder().decode(input.trim())
          String(cipher.doFinal(raw), Charsets.UTF_8)
        }
      }.getOrDefault("")
    }

    fun digestHex(algo: String, input: String): String = runCatching {
      MessageDigest.getInstance(algo).digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    fun hmacHex(algo: String, data: String, key: String): String = runCatching {
      val mac = Mac.getInstance(algo)
      mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), algo))
      mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    fun quoteJsString(raw: String): String {
      val sb = StringBuilder(raw.length + 2)
      sb.append('"')
      for (c in raw) {
        when (c) {
          '"' -> sb.append("\\\"")
          '\\' -> sb.append("\\\\")
          '\n' -> sb.append("\\n")
          '\r' -> sb.append("\\r")
          '\t' -> sb.append("\\t")
          '\u2028' -> sb.append("\\u2028")
          '\u2029' -> sb.append("\\u2029")
          else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
      }
      sb.append('"')
      return sb.toString()
    }

    /** 构造注入离屏 V8 沙箱的完整 Mangayomi Host SDK 脚本 */
    internal fun buildHostHtml(): String = """
      <!doctype html>
      <html><head><meta charset="utf-8"></head><body>
      <script>
      (function() {
        'use strict';

        // String 扩展（Mangayomi JS SDK 标准方法）
        if (!String.prototype.substringBefore) {
          String.prototype.substringBefore = function(delim, missing) {
            var i = this.indexOf(delim);
            return i === -1 ? (missing !== undefined ? missing : String(this)) : this.slice(0, i);
          };
        }
        if (!String.prototype.substringAfter) {
          String.prototype.substringAfter = function(delim, missing) {
            var i = this.indexOf(delim);
            return i === -1 ? (missing !== undefined ? missing : String(this)) : this.slice(i + delim.length);
          };
        }
        if (!String.prototype.substringBeforeLast) {
          String.prototype.substringBeforeLast = function(delim, missing) {
            var i = this.lastIndexOf(delim);
            return i === -1 ? (missing !== undefined ? missing : String(this)) : this.slice(0, i);
          };
        }
        if (!String.prototype.substringAfterLast) {
          String.prototype.substringAfterLast = function(delim, missing) {
            var i = this.lastIndexOf(delim);
            return i === -1 ? (missing !== undefined ? missing : String(this)) : this.slice(i + delim.length);
          };
        }
        if (!String.prototype.isEmpty) {
          String.prototype.isEmpty = function() { return this.length === 0; };
        }
        if (!String.prototype.isNotEmpty) {
          String.prototype.isNotEmpty = function() { return this.length > 0; };
        }
        if (!String.prototype.capitalize) {
          String.prototype.capitalize = function() {
            return this.length ? this.charAt(0).toUpperCase() + this.slice(1) : '';
          };
        }

        // 异步 HTTP 回调池（每个 Client 请求走 OkHttp 线程池并行执行）
        var _httpSeq = 1;
        var _httpPending = {};
        window.__resolveHttp = function(reqId, ok, payloadJson) {
          var cb = _httpPending[reqId];
          if (!cb) return;
          delete _httpPending[reqId];
          try {
            var parsed = JSON.parse(payloadJson);
            if (ok) cb.resolve(parsed);
            else cb.reject(new Error(parsed.error || 'HTTP 请求失败'));
          } catch (e) {
            cb.reject(e);
          }
        };

        function _normalizeHeaders(raw) {
          if (!raw || typeof raw !== 'object') return {};
          var src = (raw.headers && typeof raw.headers === 'object' && !Array.isArray(raw.headers)) ? raw.headers : raw;
          var out = {};
          var keys = Object.keys(src);
          for (var i = 0; i < keys.length; i++) {
            var k = keys[i];
            var v = src[k];
            if (v !== undefined && v !== null) out[String(k)] = String(v);
          }
          return out;
        }

        function _sendHttp(method, url, headersArg, bodyArg, opts) {
          return new Promise(function(resolve, reject) {
            var reqId = _httpSeq++;
            _httpPending[reqId] = { resolve: resolve, reject: reject };
            var headers = _normalizeHeaders(headersArg);
            var body = '';
            if (bodyArg !== undefined && bodyArg !== null) {
              if (typeof bodyArg === 'string') body = bodyArg;
              else if (typeof bodyArg === 'object') {
                var ctKey = Object.keys(headers).find(function(k) { return k.toLowerCase() === 'content-type'; });
                var ct = ctKey ? String(headers[ctKey]).toLowerCase() : '';
                if (ct.indexOf('x-www-form-urlencoded') >= 0) {
                  body = Object.keys(bodyArg).map(function(k) {
                    return encodeURIComponent(k) + '=' + encodeURIComponent(bodyArg[k] == null ? '' : String(bodyArg[k]));
                  }).join('&');
                } else {
                  body = JSON.stringify(bodyArg);
                }
              } else body = String(bodyArg);
            }
            var followRedirects = !(opts && opts.followRedirects === false);
            try {
              window.ArchiveVideoBridge.httpRequestAsync(reqId, method, String(url || ''), JSON.stringify(headers), body, followRedirects);
            } catch (e) {
              delete _httpPending[reqId];
              reject(e);
            }
          });
        }

        class Client {
          constructor(req) {
            this._opts = req || {};
          }
          get(url, headers) {
            return _sendHttp('GET', url, headers, null, this._opts);
          }
          post(url, headers, body) {
            // 兼容两种调用：post(url, headers, body) 或 post(url, body)
            if (body === undefined && typeof headers === 'string') {
              return _sendHttp('POST', url, {}, headers, this._opts);
            }
            if (body === undefined && headers && typeof headers === 'object' && headers.body !== undefined) {
              return _sendHttp('POST', url, headers.headers || {}, headers.body, this._opts);
            }
            return _sendHttp('POST', url, headers, body, this._opts);
          }
          put(url, headers, body) { return _sendHttp('PUT', url, headers, body, this._opts); }
          delete(url, headers, body) { return _sendHttp('DELETE', url, headers, body, this._opts); }
          head(url, headers) { return _sendHttp('HEAD', url, headers, null, this._opts); }
        }

        // Jsoup DOM 包装器（兼容 Mangayomi Element / Document 全部属性与方法）
        function _makeElement(jobId, handleId) {
          if (!handleId || handleId < 0) return null;
          return new MElement(jobId, handleId);
        }

        class MElement {
          constructor(jobId, handleId) {
            this._jobId = jobId;
            this._id = handleId;
          }
          select(css) {
            var raw = window.ArchiveVideoBridge.domSelect(this._jobId, this._id, String(css || ''));
            var ids = JSON.parse(raw || '[]');
            return ids.map(function(id) { return new MElement(this._jobId, id); }, this);
          }
          selectFirst(css) {
            var id = window.ArchiveVideoBridge.domSelectFirst(this._jobId, this._id, String(css || ''));
            return _makeElement(this._jobId, id);
          }
          xpath(expr) {
            var raw = window.ArchiveVideoBridge.domXpath(this._jobId, this._id, String(expr || ''));
            return JSON.parse(raw || '[]');
          }
          xpathFirst(expr) {
            var list = this.xpath(expr);
            return list.length > 0 ? list[0] : '';
          }
          getElementsByTagName(tag) { return this.select(tag); }
          getElementsByClassName(cls) {
            var sel = String(cls || '').trim().split(/\s+/).filter(Boolean).map(function(c) { return '.' + c; }).join('');
            return sel ? this.select(sel) : [];
          }
          getElementById(id) { return this.selectFirst('#' + id); }
          attr(name) {
            return window.ArchiveVideoBridge.domAttr(this._jobId, this._id, String(name || ''));
          }
          hasAttr(name) {
            return window.ArchiveVideoBridge.domHasAttr(this._jobId, this._id, String(name || ''));
          }
          get text() { return window.ArchiveVideoBridge.domText(this._jobId, this._id); }
          get ownText() { return window.ArchiveVideoBridge.domOwnText(this._jobId, this._id); }
          get innerHtml() { return window.ArchiveVideoBridge.domInnerHtml(this._jobId, this._id); }
          get outerHtml() { return window.ArchiveVideoBridge.domOuterHtml(this._jobId, this._id); }
          get getHref() { return this.attr('href'); }
          get getSrc() { return this.attr('src') || this.attr('data-src') || this.attr('data-original'); }
          get getImg() {
            var img = this.selectFirst('img');
            return img ? img.getSrc : this.getSrc;
          }
          get className() { return this.attr('class'); }
          get id() { return this.attr('id'); }
          get tagName() { return window.ArchiveVideoBridge.domTagName(this._jobId, this._id); }
          get children() {
            var ids = JSON.parse(window.ArchiveVideoBridge.domChildren(this._jobId, this._id) || '[]');
            return ids.map(function(id) { return new MElement(this._jobId, id); }, this);
          }
          get parent() { return _makeElement(this._jobId, window.ArchiveVideoBridge.domParent(this._jobId, this._id)); }
          get nextElementSibling() { return _makeElement(this._jobId, window.ArchiveVideoBridge.domSibling(this._jobId, this._id, true)); }
          get previousElementSibling() { return _makeElement(this._jobId, window.ArchiveVideoBridge.domSibling(this._jobId, this._id, false)); }
        }

        class MProvider {
          constructor() {
            this.source = {};
          }
          get supportsLatest() { return true; }
          getHeaders(url) { return {}; }
          async getPopular(page) { return { list: [], hasNextPage: false }; }
          async getLatestUpdates(page) { return { list: [], hasNextPage: false }; }
          async search(query, page, filters) { return { list: [], hasNextPage: false }; }
          async getDetail(url) { return { name: '', chapters: [] }; }
          async getVideoList(url) { return []; }
          getFilterList() { return []; }
          getSourcePreferences() { return []; }
        }

        // Dean Edwards p,a,c,k,e,d 通用解包器
        function unpackJs(code) {
          var s = String(code || '');
          var m = /eval\(function\(p,a,c,k,e,[dr]\)\{[\s\S]*?return p\}\('([\s\S]*?)',\s*(\d+),\s*(\d+),\s*'([\s\S]*?)'\.split\('\|'\)/.exec(s);
          if (!m) return s;
          try {
            var p = m[1].replace(/\\'/g, "'").replace(/\\\\/g, '\\');
            var a = parseInt(m[2], 10);
            var c = parseInt(m[3], 10);
            var k = m[4].split('|');
            var enc = function(n) {
              return (n < a ? '' : enc(Math.floor(n / a))) + ((n = n % a) > 35 ? String.fromCharCode(n + 29) : n.toString(36));
            };
            while (c--) {
              if (k[c]) p = p.replace(new RegExp('\\b' + enc(c) + '\\b', 'g'), k[c]);
            }
            return p;
          } catch (_) {
            return s;
          }
        }

        function decryptAESCryptoJS(cipher, pass) {
          return window.ArchiveVideoBridge.decryptAesCryptoJs(String(cipher || ''), String(pass || ''));
        }
        function encryptAESCryptoJS(plain, pass) {
          return window.ArchiveVideoBridge.encryptAesCryptoJs(String(plain || ''), String(pass || ''));
        }
        function cryptoHandler(str, iv, key, encrypt) {
          return window.ArchiveVideoBridge.aesCbcTransform(String(str || ''), String(key || ''), String(iv || ''), !!encrypt);
        }
        function aesDecrypt(str, key, iv) {
          return window.ArchiveVideoBridge.aesCbcTransform(String(str || ''), String(key || ''), String(iv || ''), false);
        }
        function aesEncrypt(str, key, iv) {
          return window.ArchiveVideoBridge.aesCbcTransform(String(str || ''), String(key || ''), String(iv || ''), true);
        }
        function deobfuscateJsPassword(input) { return String(input || ''); }
        function parseDates(values, format, locale) {
          if (!Array.isArray(values)) return [];
          return values.map(function(v) {
            var t = Date.parse(String(v || ''));
            return isNaN(t) ? String(Date.now()) : String(t);
          });
        }
        function sortMapList(list, key, type) {
          if (!Array.isArray(list)) return [];
          return list.slice().sort(function(a, b) {
            var va = (a && a[key]) || '';
            var vb = (b && b[key]) || '';
            return type === 1 ? String(vb).localeCompare(String(va)) : String(va).localeCompare(String(vb));
          });
        }
        function getMapValue(str, key, encode) {
          try {
            var obj = typeof str === 'string' ? JSON.parse(str) : str;
            var val = obj && obj[key] != null ? String(obj[key]) : '';
            return encode ? encodeURIComponent(val) : val;
          } catch (_) { return ''; }
        }

        // 每次任务在独立 Function 闭包内执行，避免不同扩展的 `const mangayomiSources` 冲突
        window.__runMangayomiJob = async function(jobId, sourceCode, sourceJson, methodName, argsJson, prefsJson) {
          var logs = [];
          try {
            var srcObj = JSON.parse(sourceJson || '{}');
            var prefs = JSON.parse(prefsJson || '{}');
            var args = JSON.parse(argsJson || '[]');
            var srcId = String(srcObj._archiveSourceId || srcObj.id || srcObj.name || '');

            class Document extends MElement {
              constructor(html) {
                var hid = window.ArchiveVideoBridge.domParse(jobId, String(html || ''), String(srcObj.baseUrl || ''));
                super(jobId, hid);
              }
            }

            class SharedPreferences {
              get(key) {
                var k = String(key || '');
                if (Object.prototype.hasOwnProperty.call(prefs, k)) {
                  var raw = prefs[k];
                  if (raw === 'true') return true;
                  if (raw === 'false') return false;
                  return raw;
                }
                return null;
              }
              getString(key, defVal) {
                var v = this.get(key);
                return v === null || v === undefined ? (defVal !== undefined ? defVal : '') : String(v);
              }
              set(key, val) {
                var k = String(key || '');
                var s = val === undefined || val === null ? '' : String(val);
                prefs[k] = s;
                try { window.ArchiveVideoBridge.savePref(srcId, k, s); } catch (_) {}
              }
            }

            var jobConsole = {
              log: function() { if (logs.length < 20) logs.push(Array.prototype.slice.call(arguments).join(' ')); },
              warn: function() { if (logs.length < 20) logs.push(Array.prototype.slice.call(arguments).join(' ')); },
              error: function() { if (logs.length < 20) logs.push(Array.prototype.slice.call(arguments).join(' ')); },
            };

            // 兼容扩展内 `getPreference(key)` 与 `window.fetch`
            var getPreference = function(k) { return new SharedPreferences().get(k); };
            var safeFetch = function(url, init) {
              var m = (init && init.method) ? String(init.method).toUpperCase() : 'GET';
              return _sendHttp(m, url, (init && init.headers) || {}, init ? init.body : null, {}).then(function(r) {
                return {
                  ok: r.statusCode >= 200 && r.statusCode < 300,
                  status: r.statusCode,
                  url: (r.request && r.request.url) || url,
                  headers: r.headers || {},
                  text: function() { return Promise.resolve(r.body || ''); },
                  json: function() { return Promise.resolve(JSON.parse(r.body || '{}')); },
                };
              });
            };

            var factory = new Function(
              'MProvider', 'Client', 'Document', 'SharedPreferences',
              'unpackJs', 'decryptAESCryptoJS', 'encryptAESCryptoJS', 'cryptoHandler',
              'aesDecrypt', 'aesEncrypt', 'deobfuscateJsPassword',
              'parseDates', 'sortMapList', 'getMapValue', 'getPreference',
              'console', 'fetch',
              sourceCode + '\n;return (typeof DefaultExtension !== "undefined") ? new DefaultExtension() : null;'
            );

            var ext = factory(
              MProvider, Client, Document, SharedPreferences,
              unpackJs, decryptAESCryptoJS, encryptAESCryptoJS, cryptoHandler,
              aesDecrypt, aesEncrypt, deobfuscateJsPassword,
              parseDates, sortMapList, getMapValue, getPreference,
              jobConsole, safeFetch
            );

            if (!ext) throw new Error('扩展未导出 DefaultExtension 类');
            ext.source = srcObj;

            var fn = ext[methodName];
            if (typeof fn !== 'function') {
              throw new Error('扩展缺少方法: ' + methodName);
            }

            var out = await fn.apply(ext, args);
            window.ArchiveVideoBridge.onJobComplete(jobId, true, JSON.stringify({ data: out === undefined ? null : out, logs: logs }));
          } catch (err) {
            var msg = (err && err.message) ? String(err.message) : String(err || '未知 JS 错误');
            window.ArchiveVideoBridge.onJobComplete(jobId, false, JSON.stringify({ error: msg, logs: logs }));
          } finally {
            try { window.ArchiveVideoBridge.domReleaseJob(jobId); } catch (_) {}
          }
        };
        window.__mangayomiReady = true;
      })();
      </script>
      </body></html>
    """.trimIndent()
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private val jobSeq = AtomicInteger(1)
  private val domSeq = AtomicInteger(1)

  private val pendingJobs = ConcurrentHashMap<Int, CompletableDeferred<String>>()
  private val domStore = ConcurrentHashMap<Int, ConcurrentHashMap<Int, Element>>()
  private val activeCalls = ConcurrentHashMap<Int, Call>()

  @Volatile
  private var webView: WebView? = null
  @Volatile
  private var readyDeferred: CompletableDeferred<Unit>? = null

  private suspend fun ensureWebViewReady(): WebView {
    val ctx = appContext ?: throw IllegalStateException("当前环境不支持 WebView JS 运行时")
    webView?.let { existing ->
      readyDeferred?.await()
      return existing
    }
    val deferred = CompletableDeferred<Unit>()
    val created = withContext(Dispatchers.Main) {
      webView?.let {
        readyDeferred?.let { d -> if (d.isCompleted) deferred.complete(Unit) }
        return@withContext it
      }
      readyDeferred = deferred
      createSandboxWebView(ctx, deferred).also { webView = it }
    }
    withTimeout(8_000L) { readyDeferred?.await() }
    return created
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun createSandboxWebView(ctx: Context, ready: CompletableDeferred<Unit>): WebView {
    val wv = WebView(ctx.applicationContext)
    wv.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = false
      allowFileAccess = false
      allowContentAccess = false
      blockNetworkImage = true
      blockNetworkLoads = true // 所有网络请求统一经 OkHttp 桥接，杜绝直连泄露与 CORS 拦截
      cacheMode = WebSettings.LOAD_NO_CACHE
    }
    wv.addJavascriptInterface(Bridge(), "ArchiveVideoBridge")
    wv.webViewClient = object : WebViewClient() {
      override fun onPageFinished(view: WebView?, url: String?) {
        if (!ready.isCompleted) ready.complete(Unit)
      }
    }
    wv.loadDataWithBaseURL("https://archive.local/", buildHostHtml(), "text/html", "utf-8", null)
    return wv
  }

  /**
   * 调用 Mangayomi 扩展实例上的指定方法（支持 `async` Promise），返回 JSON 文本。
   */
  suspend fun invokeMethod(
    source: VideoSource,
    sourceCode: String,
    methodName: String,
    argsJson: String = "[]",
    timeoutMs: Long = 22_000L,
  ): JsonElement {
    val wv = ensureWebViewReady()
    val jobId = jobSeq.getAndIncrement()
    val deferred = CompletableDeferred<String>()
    pendingJobs[jobId] = deferred

    val sourceJson = buildSourceObjectJson(source)
    val prefsJson = buildPrefsJson(source.preferences)
    val callExpr = "window.__runMangayomiJob(" +
      "$jobId, " +
      "${quoteJsString(sourceCode)}, " +
      "${quoteJsString(sourceJson)}, " +
      "${quoteJsString(methodName)}, " +
      "${quoteJsString(argsJson)}, " +
      "${quoteJsString(prefsJson)});"

    mainHandler.post {
      runCatching { wv.evaluateJavascript(callExpr, null) }
        .onFailure { err ->
          pendingJobs.remove(jobId)?.completeExceptionally(err)
        }
    }

    return try {
      val payload = withTimeout(timeoutMs) { deferred.await() }
      val root = json.parseToJsonElement(payload).jsonObject
      root["data"] ?: JsonNull
    } finally {
      pendingJobs.remove(jobId)
      domStore.remove(jobId)
    }
  }

  private fun buildSourceObjectJson(source: VideoSource): String {
    val numericId = source.id.removePrefix("my:").toLongOrNull() ?: source.id.hashCode().toLong()
    val fields = linkedMapOf(
      "_archiveSourceId" to quoteJsString(source.id),
      "id" to numericId.toString(),
      "name" to quoteJsString(source.name),
      "baseUrl" to quoteJsString(source.baseUrl),
      "apiUrl" to quoteJsString(source.apiUrl.ifBlank { source.baseUrl }),
      "lang" to quoteJsString(source.lang),
      "typeSource" to quoteJsString(source.typeSource),
      "iconUrl" to quoteJsString(source.iconUrl.orEmpty()),
      "dateFormat" to quoteJsString(source.dateFormat),
      "dateFormatLocale" to quoteJsString(source.dateFormatLocale),
      "isNsfw" to source.isNsfw.toString(),
      "hasCloudflare" to source.hasCloudflare.toString(),
      "isManga" to (source.itemType == 0).toString(),
      "itemType" to source.itemType.toString(),
      "version" to quoteJsString(source.version),
      "additionalParams" to quoteJsString(source.additionalParams),
      "headers" to "{}",
    )
    return "{${fields.entries.joinToString(",") { "\"${it.key}\":${it.value}" }}}"
  }

  private fun buildPrefsJson(prefs: Map<String, String>): String {
    if (prefs.isEmpty()) return "{}"
    return "{${prefs.entries.joinToString(",") { "${quoteJsString(it.key)}:${quoteJsString(it.value)}" }}}"
  }

  fun release() {
    pendingJobs.values.forEach { it.cancel() }
    pendingJobs.clear()
    activeCalls.values.forEach { runCatching { it.cancel() } }
    activeCalls.clear()
    domStore.clear()
    val wv = webView ?: return
    webView = null
    readyDeferred = null
    mainHandler.post {
      runCatching {
        wv.removeJavascriptInterface("ArchiveVideoBridge")
        wv.stopLoading()
        wv.destroy()
      }
    }
  }

  private inner class Bridge {

    @JavascriptInterface
    fun onJobComplete(jobId: Int, ok: Boolean, payloadJson: String) {
      val deferred = pendingJobs.remove(jobId) ?: return
      if (ok) {
        deferred.complete(payloadJson)
      } else {
        val msg = runCatching {
          json.parseToJsonElement(payloadJson).jsonObject["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: "扩展执行异常"
        deferred.completeExceptionally(IllegalStateException(msg))
      }
    }

    @JavascriptInterface
    fun savePref(sourceId: String, key: String, value: String) {
      if (sourceId.isNotBlank() && key.isNotBlank()) {
        onPreferenceUpdated(sourceId, key, value)
      }
    }

    @JavascriptInterface
    fun httpRequestAsync(
      reqId: Int,
      method: String,
      url: String,
      headersJson: String,
      body: String,
      followRedirects: Boolean,
    ) {
      val cleanUrl = url.trim()
      if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
        deliverHttp(reqId, false, """{"error":"无效 URL: ${escapeJson(cleanUrl)}"}""")
        return
      }
      val headersMap = runCatching {
        val obj = json.parseToJsonElement(headersJson).jsonObject
        obj.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
      }.getOrDefault(emptyMap())

      val reqBuilder = Request.Builder().url(cleanUrl)
      val hasUa = headersMap.keys.any { it.equals("User-Agent", ignoreCase = true) }
      if (!hasUa) {
        reqBuilder.header("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT)
      }
      headersMap.forEach { (k, v) ->
        val safeVal = if (k.equals("Referer", ignoreCase = true)) {
          BookSourceEngine.sanitizeReferer(v)
        } else {
          BookSourceEngine.sanitizeHeaderValue(v)
        }
        if (safeVal != null) runCatching { reqBuilder.header(k, safeVal) }
      }

      val upperMethod = method.uppercase()
      val ct = headersMap.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
      when (upperMethod) {
        "POST" -> reqBuilder.post(body.toRequestBody((ct ?: if (body.trimStart().startsWith("{")) "application/json; charset=utf-8" else "application/x-www-form-urlencoded; charset=utf-8").toMediaTypeOrNull()))
        "PUT" -> reqBuilder.put(body.toRequestBody((ct ?: "application/json; charset=utf-8").toMediaTypeOrNull()))
        "DELETE" -> if (body.isEmpty()) reqBuilder.delete() else reqBuilder.delete(body.toRequestBody((ct ?: "application/json").toMediaTypeOrNull()))
        "HEAD" -> reqBuilder.head()
        else -> reqBuilder.get()
      }

      val clientToUse = if (followRedirects) httpClient else httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

      val call = clientToUse.newCall(reqBuilder.build())
      activeCalls[reqId] = call
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          activeCalls.remove(reqId)
          deliverHttp(reqId, false, """{"error":${quoteJsString(e.message ?: "网络连接失败")}}""")
        }

        override fun onResponse(call: Call, response: Response) {
          activeCalls.remove(reqId)
          try {
            response.use { resp ->
              val bytes = resp.body?.byteStream()?.let { readBounded(it, MAX_HTTP_BODY_BYTES) } ?: ByteArray(0)
              val respText = String(bytes, Charsets.UTF_8)
              val respHeaders = LinkedHashMap<String, String>()
              for (i in 0 until resp.headers.size) {
                val name = resp.headers.name(i).lowercase()
                val value = resp.headers.value(i)
                respHeaders[name] = if (respHeaders.containsKey(name)) "${respHeaders[name]}; $value" else value
              }
              val headerPairs = respHeaders.entries.joinToString(",") {
                "${quoteJsString(it.key)}:${quoteJsString(it.value)}"
              }
              val finalUrl = resp.request.url.toString()
              val payload = """{"body":${quoteJsString(respText)},"statusCode":${resp.code},"headers":{$headerPairs},"request":{"url":${quoteJsString(finalUrl)}}}"""
              deliverHttp(reqId, true, payload)
            }
          } catch (t: Throwable) {
            deliverHttp(reqId, false, """{"error":${quoteJsString(t.message ?: "响应读取失败")}}""")
          }
        }
      })
    }

    private fun deliverHttp(reqId: Int, ok: Boolean, payloadJson: String) {
      val wv = webView ?: return
      val js = "window.__resolveHttp($reqId, $ok, ${quoteJsString(payloadJson)});"
      mainHandler.post { runCatching { wv.evaluateJavascript(js, null) } }
    }

    // region Jsoup DOM 桥接

    private fun bucket(jobId: Int): ConcurrentHashMap<Int, Element> =
      domStore.computeIfAbsent(jobId) { ConcurrentHashMap() }

    private fun putEl(jobId: Int, el: Element): Int {
      val map = bucket(jobId)
      if (map.size > 16_000) return -1
      val id = domSeq.getAndIncrement()
      map[id] = el
      return id
    }

    @JavascriptInterface
    fun domParse(jobId: Int, html: String, baseUrl: String): Int =
      runCatching { putEl(jobId, Jsoup.parse(html, baseUrl)) }.getOrDefault(-1)

    @JavascriptInterface
    fun domSelect(jobId: Int, handleId: Int, css: String): String {
      val el = domStore[jobId]?.get(handleId) ?: return "[]"
      return runCatching {
        val ids = el.select(css).map { putEl(jobId, it) }.filter { it >= 0 }
        "[${ids.joinToString(",")}]"
      }.getOrDefault("[]")
    }

    @JavascriptInterface
    fun domSelectFirst(jobId: Int, handleId: Int, css: String): Int {
      val el = domStore[jobId]?.get(handleId) ?: return -1
      return runCatching { el.selectFirst(css)?.let { putEl(jobId, it) } ?: -1 }.getOrDefault(-1)
    }

    @JavascriptInterface
    fun domXpath(jobId: Int, handleId: Int, expr: String): String {
      val el = domStore[jobId]?.get(handleId) ?: return "[]"
      return runCatching {
        val jx = if (el is Document) JXDocument.create(el) else JXDocument.create(Elements(listOf(el)))
        val strs = jx.selN(expr).map { node ->
          if (node.isElement) node.asElement().outerHtml() else node.asString().orEmpty()
        }
        "[${strs.joinToString(",") { quoteJsString(it) }}]"
      }.getOrDefault("[]")
    }

    @JavascriptInterface
    fun domAttr(jobId: Int, handleId: Int, name: String): String =
      domStore[jobId]?.get(handleId)?.attr(name).orEmpty()

    @JavascriptInterface
    fun domHasAttr(jobId: Int, handleId: Int, name: String): Boolean =
      domStore[jobId]?.get(handleId)?.hasAttr(name) == true

    @JavascriptInterface
    fun domText(jobId: Int, handleId: Int): String =
      domStore[jobId]?.get(handleId)?.text().orEmpty()

    @JavascriptInterface
    fun domOwnText(jobId: Int, handleId: Int): String =
      domStore[jobId]?.get(handleId)?.ownText().orEmpty()

    @JavascriptInterface
    fun domInnerHtml(jobId: Int, handleId: Int): String =
      domStore[jobId]?.get(handleId)?.html().orEmpty()

    @JavascriptInterface
    fun domOuterHtml(jobId: Int, handleId: Int): String =
      domStore[jobId]?.get(handleId)?.outerHtml().orEmpty()

    @JavascriptInterface
    fun domTagName(jobId: Int, handleId: Int): String =
      domStore[jobId]?.get(handleId)?.tagName().orEmpty()

    @JavascriptInterface
    fun domChildren(jobId: Int, handleId: Int): String {
      val el = domStore[jobId]?.get(handleId) ?: return "[]"
      val ids = el.children().map { putEl(jobId, it) }.filter { it >= 0 }
      return "[${ids.joinToString(",")}]"
    }

    @JavascriptInterface
    fun domParent(jobId: Int, handleId: Int): Int =
      domStore[jobId]?.get(handleId)?.parent()?.let { putEl(jobId, it) } ?: -1

    @JavascriptInterface
    fun domSibling(jobId: Int, handleId: Int, next: Boolean): Int {
      val el = domStore[jobId]?.get(handleId) ?: return -1
      val target = if (next) el.nextElementSibling() else el.previousElementSibling()
      return target?.let { putEl(jobId, it) } ?: -1
    }

    @JavascriptInterface
    fun domReleaseJob(jobId: Int) {
      domStore.remove(jobId)
    }

    // endregion

    // region 加解密桥接

    @JavascriptInterface
    fun decryptAesCryptoJs(cipher: String, pass: String): String =
      MangayomiJsRuntime.decryptAesCryptoJs(cipher, pass)

    @JavascriptInterface
    fun encryptAesCryptoJs(plain: String, pass: String): String =
      MangayomiJsRuntime.encryptAesCryptoJs(plain, pass)

    @JavascriptInterface
    fun aesCbcTransform(input: String, key: String, iv: String, encrypt: Boolean): String =
      MangayomiJsRuntime.aesCbcTransform(input, key, iv, encrypt)

    // endregion
  }

  private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
    val buf = ByteArray(8192)
    val out = ByteArrayOutputStream()
    var total = 0
    while (true) {
      val r = input.read(buf)
      if (r <= 0) break
      val n = r.coerceAtMost(maxBytes - total)
      out.write(buf, 0, n)
      total += n
      if (total >= maxBytes) break
    }
    return out.toByteArray()
  }

  private fun escapeJson(raw: String): String =
    raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "")
}
