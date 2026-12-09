package com.sujuan.archive.data.engine

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

/**
 * 轻量无头 WebView 渲染抓取器。
 * 仅在书源显式声明 `webView: true` 或页面为未渲染 Vue/React SPA 壳（如含 `{{item.title}}`）时启用。
 * - 通过 Semaphore 限制同时最多 1 个离屏 WebView，彻底杜绝批量并发时 OOM 闪退。
 * - 自动在 finally 中 stopLoading + destroy 释放内存。
 */
object WebViewFetcher {

  private val renderLock = Semaphore(1)

  @SuppressLint("SetJavaScriptEnabled")
  suspend fun fetchRenderedHtml(
    context: Context?,
    url: String,
    headers: Map<String, String> = emptyMap(),
    webJs: String? = null,
    timeoutMs: Long = 9500L,
  ): Pair<String, String>? {
    if (context == null) return null
    val appCtx = context.applicationContext ?: return null

    return renderLock.withPermit {
      withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.Main) {
          var webView: WebView? = null
          try {
            val wv = WebView(appCtx)
            webView = wv
            wv.settings.apply {
              javaScriptEnabled = true
              domStorageEnabled = true
              loadsImagesAutomatically = false
              blockNetworkImage = true
              cacheMode = WebSettings.LOAD_NO_CACHE
              mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
              userAgentString = headers["User-Agent"] ?: BookSourceEngine.DEFAULT_USER_AGENT
            }
            CookieManager.getInstance().setAcceptCookie(true)

            val loadedUrl = suspendCancellableCoroutine<String> { cont ->
              var resumed = false
              wv.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                  if (!resumed && cont.isActive) {
                    resumed = true
                    cont.resume(finishedUrl ?: url)
                  }
                }
              }
              val filteredHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
              wv.loadUrl(url, filteredHeaders)
            }

            // 如果书源提供了 webJs，执行自定义脚本
            if (!webJs.isNullOrBlank()) {
              evalJsString(wv, webJs)
            }

            // 等待 Vue/React SPA 异步接口水合（最多轮询 3 次，每次 650ms）
            var html = ""
            repeat(3) { attempt ->
              delay(if (attempt == 0) 750L else 650L)
              val raw = evalJsString(wv, "document.documentElement ? document.documentElement.outerHTML : ''")
              html = raw
              val stillPlaceholder = html.contains("{{item.") || html.contains("{{ item.") || html.length < 400
              if (!stillPlaceholder) return@repeat
            }
            if (html.isBlank()) null else (html to (wv.url ?: loadedUrl))
          } catch (_: Throwable) {
            null
          } finally {
            runCatching {
              webView?.stopLoading()
              webView?.loadUrl("about:blank")
              webView?.removeAllViews()
              webView?.destroy()
            }
          }
        }
      }
    }
  }

  fun getCookieHeader(url: String): String? {
    return runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
  }

  private suspend fun evalJsString(webView: WebView, script: String): String =
    suspendCancellableCoroutine { cont ->
      webView.evaluateJavascript(script) { value ->
        if (!cont.isActive) return@evaluateJavascript
        if (value == null || value == "null") {
          cont.resume("")
        } else {
          val decoded = runCatching { Json.parseToJsonElement(value).jsonPrimitive.content }.getOrElse {
            value.trim('"')
              .replace("\\u003C", "<")
              .replace("\\u003E", ">")
              .replace("\\n", "\n")
              .replace("\\\"", "\"")
              .replace("\\\\", "\\")
          }
          cont.resume(decoded)
        }
      }
    }
}
