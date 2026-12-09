package com.sujuan.archive.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.sujuan.archive.R
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import java.io.File

/**
 * 将预装封面名映射到编译期 R.drawable ID，确保零反射且完美支持 Android Compose Preview。
 */
fun resolveCoverDrawableId(name: String?): Int? = when (name) {
  "cover_nv_01" -> R.drawable.cover_nv_01
  "cover_nv_02" -> R.drawable.cover_nv_02
  "cover_nv_03" -> R.drawable.cover_nv_03
  "cover_nv_04" -> R.drawable.cover_nv_04
  "cover_nv_05" -> R.drawable.cover_nv_05
  "cover_cm_06" -> R.drawable.cover_cm_06
  "cover_cm_07" -> R.drawable.cover_cm_07
  "cover_cm_08" -> R.drawable.cover_cm_08
  else -> null
}

/**
 * 内存轻缓存：供 3D 等轴测 Canvas 同步绘制本地预装/本地文件封面（含 Compose Preview）。
 */
object LocalBitmapCache {
  private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 24
  }

  fun getDrawableBitmap(context: Context, drawableName: String?): Bitmap? {
    val resId = resolveCoverDrawableId(drawableName) ?: return null
    val key = "res:$resId"
    synchronized(cache) { cache[key]?.let { return it } }
    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
    val bmp = runCatching { BitmapFactory.decodeResource(context.resources, resId, opts) }.getOrNull()
    if (bmp != null) synchronized(cache) { cache[key] = bmp }
    return bmp
  }

  fun getFileBitmap(path: String?): Bitmap? {
    if (path.isNullOrBlank()) return null
    val key = "file:$path"
    synchronized(cache) { cache[key]?.let { return it } }
    val f = File(path)
    if (!f.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val sample = ((bounds.outWidth.coerceAtLeast(1)) / 500).coerceAtLeast(1)
    val bmp = runCatching {
      BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
    if (bmp != null) synchronized(cache) { cache[key] = bmp }
    return bmp
  }

  fun putRemoteBitmap(url: String, bitmap: Bitmap) {
    synchronized(cache) { cache["url:$url"] = bitmap }
  }

  fun getRemoteBitmap(url: String?): Bitmap? {
    if (url.isNullOrBlank()) return null
    return synchronized(cache) { cache["url:$url"] }
  }
}

/**
 * 统一封面图片组件：支持本地 drawable、本地解压图片文件、带 Referer 防盗链的网络图片及素纸占位封面。
 */
@Composable
fun BookCoverImage(
  book: BookItem,
  modifier: Modifier = Modifier,
  contentScale: ContentScale = ContentScale.Crop,
) {
  val resId = resolveCoverDrawableId(book.coverDrawableName)
  val context = LocalContext.current

  when {
    resId != null -> {
      Image(
        painter = painterResource(id = resId),
        contentDescription = book.title,
        contentScale = contentScale,
        modifier = modifier,
      )
    }
    !book.coverFilePath.isNullOrBlank() -> {
      val bmp = remember(book.coverFilePath) { LocalBitmapCache.getFileBitmap(book.coverFilePath) }
      if (bmp != null) {
        Image(
          bitmap = bmp.asImageBitmap(),
          contentDescription = book.title,
          contentScale = contentScale,
          modifier = modifier,
        )
      } else {
        ArchivalPlaceholderCover(book = book, modifier = modifier)
      }
    }
    !book.coverUrl.isNullOrBlank() -> {
      val req = remember(book.coverUrl, book.coverReferer) {
        val safeReferer = BookSourceEngine.sanitizeReferer(book.coverReferer)
        ImageRequest.Builder(context)
          .data(book.coverUrl.substringBefore(",{").trim())
          .addHeader("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT)
          .apply {
            if (safeReferer != null) runCatching { addHeader("Referer", safeReferer) }
          }
          .crossfade(true)
          .build()
      }
      SubcomposeAsyncImage(
        model = req,
        contentDescription = book.title,
        contentScale = contentScale,
        modifier = modifier,
        loading = { ArchivalPlaceholderCover(book = book, modifier = Modifier.fillMaxSize()) },
        error = { ArchivalPlaceholderCover(book = book, modifier = Modifier.fillMaxSize()) },
      )
    }
    else -> {
      ArchivalPlaceholderCover(book = book, modifier = modifier)
    }
  }
}

/**
 * 极简素纸印刷感缺省封面（自适应窄缩略图与大图，避免 56dp 列表中文字被截成单字）
 */
@Composable
fun ArchivalPlaceholderCover(
  book: BookItem,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  BoxWithConstraints(
    modifier = modifier
      .background(colors.surfaceSubtle)
      .border(0.6.dp, colors.hairline),
  ) {
    val compact = maxWidth < 72.dp
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(if (compact) 5.dp else 10.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = book.mediaType.codePrefix,
        style = ArchiveType.indexMeta.copy(fontSize = if (compact) 8.sp else 11.sp, lineHeight = if (compact) 10.sp else 14.sp),
        color = colors.inkMuted,
      )
      Column(modifier = Modifier.fillMaxWidth()) {
        Box(
          modifier = Modifier
            .height(0.8.dp)
            .fillMaxWidth(0.42f)
            .background(colors.borderStrong),
        )
        Spacer(modifier = Modifier.height(if (compact) 3.dp else 6.dp))
        Text(
          text = book.title,
          style = ArchiveType.cardTitle.copy(
            fontSize = if (compact) 9.5.sp else 13.sp,
            lineHeight = if (compact) 11.5.sp else 18.sp,
          ),
          color = colors.inkPrimary,
          maxLines = if (compact) 3 else 4,
          overflow = TextOverflow.Ellipsis,
        )
        if (!compact) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = book.author,
            style = ArchiveType.caption,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Box(
        modifier = Modifier.fillMaxWidth().height(1.dp),
        contentAlignment = Alignment.BottomEnd,
      ) {}
    }
  }
}
