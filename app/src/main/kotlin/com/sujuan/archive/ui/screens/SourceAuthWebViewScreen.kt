package com.sujuan.archive.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 可见交互式书源登录 / 安全验证 WebView 窗口。
 *
 * 严格由用户本人手动完成账号登录或站点人机安全验证；不做任何自动化绕过。
 * 完成后用户点击右上角「完成并重试」，将浏览器 `CookieManager` 中的会话 Cookie 同步到书源引擎并重新加载。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SourceAuthWebViewScreen(
  url: String,
  sourceName: String,
  reason: String?,
  sourceComment: String? = null,
  customUserAgent: String? = null,
  onClearCookies: (String) -> Unit,
  onComplete: (finalUrl: String) -> Unit,
  onClose: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  val isPreview = LocalInspectionMode.current

  var currentUrl by remember(url) { mutableStateOf(url) }
  var pageTitle by remember(sourceName) { mutableStateOf(sourceName.ifBlank { "网页验证" }) }
  var progress by remember { mutableIntStateOf(0) }
  var canGoBack by remember { mutableStateOf(false) }
  var canGoForward by remember { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }

  // 在内置网页内点进多级页面后，按系统返回先回退网页历史；回到第一页或点击左上角 X 时返回上级（如书源管理原位置）
  BackHandler(enabled = canGoBack) {
    webViewRef?.goBack()
  }

  DisposableEffect(Unit) {
    onDispose {
      runCatching { CookieManager.getInstance().flush() }
      runCatching {
        webViewRef?.stopLoading()
        webViewRef?.loadUrl("about:blank")
        webViewRef?.removeAllViews()
        webViewRef?.destroy()
        webViewRef = null
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.background)
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    // 顶部工具栏
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surface)
        .padding(horizontal = ArchiveSpacing.md, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(36.dp)
          .clip(CircleShape)
          .background(colors.surfaceRaised)
          .border(0.75.dp, colors.hairline, CircleShape)
          .clickable(role = Role.Button, onClick = onClose),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = ArchiveIcons.Close,
          contentDescription = "关闭",
          tint = colors.inkPrimary,
          modifier = Modifier.size(16.dp),
        )
      }
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "登录 / 验证 · $pageTitle",
          style = ArchiveType.cardTitle,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = currentUrl,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(modifier = Modifier.width(10.dp))
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.primaryButtonBg)
          .clickable(role = Role.Button) {
            runCatching { CookieManager.getInstance().flush() }
            onComplete(webViewRef?.url ?: currentUrl)
          }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "完成并重试",
          style = ArchiveType.caption,
          color = colors.primaryButtonFg,
        )
      }
    }

    if (progress in 1..99) {
      LinearProgressIndicator(
        progress = { progress / 100f },
        modifier = Modifier
          .fillMaxWidth()
          .height(2.dp),
        color = colors.inkPrimary,
        trackColor = colors.hairline,
      )
    } else {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(0.75.dp)
          .background(colors.hairline),
      )
    }

    // 温和提示条（优先展示书源作者写明的特定操作步骤，例如起点中文的 Cookie 操作指引）
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surfaceSubtle)
        .padding(horizontal = ArchiveSpacing.md, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = ArchiveIcons.ShieldCheck,
          contentDescription = null,
          tint = colors.inkSecondary,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = reason?.takeIf { it.isNotBlank() }?.let { "$it · 完成后请点右上角「完成并重试」同步 Cookie" }
            ?: "请手动完成登录或安全验证，完成后点击右上角「完成并重试」同步会话 Cookie。",
          style = ArchiveType.caption,
          color = colors.inkSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (!sourceComment.isNullOrBlank()) {
        Text(
          text = "书源说明：${sourceComment.trim().replace("\n", " ")}",
          style = ArchiveType.indexMeta,
          color = colors.inkPrimary,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(0.75.dp)
        .background(colors.hairline),
    )

    // 主 WebView 区域
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .background(colors.surface),
      contentAlignment = Alignment.Center,
    ) {
      if (isPreview) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Icon(
            imageVector = ArchiveIcons.ShieldCheck,
            contentDescription = null,
            tint = colors.inkMuted,
            modifier = Modifier.size(32.dp),
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text("内置安全验证浏览器", style = ArchiveType.cardTitle, color = colors.inkPrimary)
          Spacer(modifier = Modifier.height(4.dp))
          Text(url, style = ArchiveType.indexMeta, color = colors.inkMuted)
        }
      } else {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { ctx ->
            val wv = WebView(ctx)
            webViewRef = wv
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
            wv.settings.apply {
              javaScriptEnabled = true
              domStorageEnabled = true
              javaScriptCanOpenWindowsAutomatically = true
              useWideViewPort = true
              loadWithOverviewMode = true
              builtInZoomControls = true
              displayZoomControls = false
              mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
              cacheMode = WebSettings.LOAD_DEFAULT
              userAgentString = customUserAgent?.takeIf { it.isNotBlank() } ?: BookSourceEngine.DEFAULT_USER_AGENT
            }
            wv.webChromeClient = object : WebChromeClient() {
              override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress = newProgress
              }

              override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) pageTitle = title
              }
            }
            wv.webViewClient = object : WebViewClient() {
              override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url?.toString().orEmpty()
                return !(target.startsWith("http://") || target.startsWith("https://"))
              }

              override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                if (!startedUrl.isNullOrBlank()) currentUrl = startedUrl
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
              }

              override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                if (!finishedUrl.isNullOrBlank()) currentUrl = finishedUrl
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                runCatching { CookieManager.getInstance().flush() }
              }
            }
            wv.loadUrl(url)
            wv
          },
        )
      }
    }

    // 底部极简浏览器导航栏
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(0.75.dp)
        .background(colors.hairline),
    )
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(colors.surface)
        .padding(horizontal = ArchiveSpacing.lg, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        WebNavIconButton(
          icon = ArchiveIcons.ArrowBack,
          label = "后退",
          enabled = canGoBack,
          onClick = { webViewRef?.goBack() },
        )
        WebNavIconButton(
          icon = ArchiveIcons.ArrowForward,
          label = "前进",
          enabled = canGoForward,
          onClick = { webViewRef?.goForward() },
        )
        WebNavIconButton(
          icon = ArchiveIcons.Refresh,
          label = "刷新",
          enabled = true,
          onClick = { webViewRef?.reload() },
        )
      }
      Text(
        text = "清除本站 Cookie",
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        modifier = Modifier
          .clip(RoundedCornerShape(ArchiveRadius.tag))
          .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.tag))
          .clickable(role = Role.Button) {
            val target = webViewRef?.url ?: currentUrl
            onClearCookies(target)
            runCatching {
              val cm = CookieManager.getInstance()
              val existing = cm.getCookie(target).orEmpty()
              existing.split(";").forEach { pair ->
                val name = pair.substringBefore("=").trim()
                if (name.isNotEmpty()) {
                  cm.setCookie(target, "$name=; Max-Age=0; path=/")
                }
              }
              cm.flush()
            }
            webViewRef?.reload()
          }
          .padding(horizontal = 10.dp, vertical = 6.dp),
      )
    }
  }
}

@Composable
private fun WebNavIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .size(34.dp)
      .clip(CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = if (enabled) colors.inkPrimary else colors.inkMuted.copy(alpha = 0.4f),
      modifier = Modifier.size(18.dp),
    )
  }
}
