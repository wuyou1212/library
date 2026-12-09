package com.sujuan.archive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 放映室海报 / 银幕剧照组件：
 * - 优先加载内置无字电影档案 drawable（支持 Compose Preview 离线高清渲染）
 * - 网络海报自动附带经 `sanitizeReferer` 清洗的 Referer 与 User-Agent，杜绝非法头闪退
 * - 缺图或加载失败时显示克制单色档案片盒占位
 */
@Composable
fun VideoPosterImage(
  item: VideoItem,
  preferHero: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val drawableName = if (preferHero) {
    item.heroDrawableName ?: item.posterDrawableName
  } else {
    item.posterDrawableName
  }
  val resId = remember(drawableName) {
    if (drawableName.isNullOrBlank()) 0
    else context.resources.getIdentifier(drawableName, "drawable", context.packageName)
  }

  when {
    resId != 0 -> {
      Image(
        painter = painterResource(resId),
        contentDescription = item.title,
        contentScale = ContentScale.Crop,
        modifier = modifier,
      )
    }
    !item.posterUrl.isNullOrBlank() -> {
      val cleanUrl = remember(item.posterUrl) { item.posterUrl.substringBefore(",{").trim() }
      val safeRef = remember(item.posterReferer) { BookSourceEngine.sanitizeReferer(item.posterReferer) }
      val request = remember(cleanUrl, safeRef) {
        ImageRequest.Builder(context)
          .data(cleanUrl)
          .crossfade(180)
          .apply {
            runCatching { addHeader("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT) }
            if (safeRef != null) runCatching { addHeader("Referer", safeRef) }
          }
          .build()
      }
      SubcomposeAsyncImage(
        model = request,
        contentDescription = item.title,
        contentScale = ContentScale.Crop,
        modifier = modifier,
        loading = { VideoPosterFallback(item = item, compact = true) },
        error = { VideoPosterFallback(item = item, compact = false) },
      )
    }
    else -> VideoPosterFallback(item = item, compact = false)
  }
}

@Composable
private fun VideoPosterFallback(item: VideoItem, compact: Boolean) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.surfaceSubtle)
      .border(0.5.dp, colors.hairline)
      .padding(10.dp),
  ) {
    if (compact) {
      Icon(
        imageVector = ArchiveIcons.FilmReel,
        contentDescription = null,
        tint = colors.inkMuted.copy(alpha = 0.45f),
        modifier = Modifier
          .align(Alignment.Center)
          .size(22.dp),
      )
    } else {
      Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = item.catalogCode,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
        )
        Text(
          text = item.title,
          style = ArchiveType.caption,
          color = colors.inkPrimary,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
      }
    }
  }
}

/**
 * 放映室标志性细节（Signature Detail）：极细 35mm 胶片齿孔刻线标尺。
 * 与主应用 4×4 墨方印记呼应，用于 Hero 银幕框的上下边沿。
 */
@Composable
fun FilmSprocketStrip(
  modifier: Modifier = Modifier,
) {
  val lineColor = ArchiveTheme.colors.inkPrimary.copy(alpha = 0.14f)
  val holeColor = ArchiveTheme.colors.inkPrimary.copy(alpha = 0.22f)
  Canvas(
    modifier = modifier
      .fillMaxWidth()
      .height(10.dp),
  ) {
    val holeW = 6.dp.toPx()
    val holeH = 3.5.dp.toPx()
    val step = 15.dp.toPx()
    val topY = (size.height - holeH) * 0.5f
    drawLine(
      color = lineColor,
      start = Offset(0f, 0f),
      end = Offset(size.width, 0f),
      strokeWidth = 0.6.dp.toPx(),
    )
    var x = 6.dp.toPx()
    while (x + holeW < size.width - 4.dp.toPx()) {
      drawRoundRect(
        color = holeColor,
        topLeft = Offset(x, topY),
        size = Size(holeW, holeH),
        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
      )
      x += step
    }
    drawLine(
      color = lineColor,
      start = Offset(0f, size.height),
      end = Offset(size.width, size.height),
      strokeWidth = 0.6.dp.toPx(),
    )
  }
}

/** 将毫秒格式化为 `MM:SS` 或 `H:MM:SS`（等宽数字显示） */
fun formatVideoDuration(ms: Long): String {
  val totalSec = (ms.coerceAtLeast(0L) / 1000L)
  val h = totalSec / 3600L
  val m = (totalSec % 3600L) / 60L
  val s = totalSec % 60L
  return if (h > 0L) String.format("%d:%02d:%02d", h, m, s)
  else String.format("%02d:%02d", m, s)
}
