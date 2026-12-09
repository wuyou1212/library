package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.ComicPage
import com.sujuan.archive.data.model.ComicReadingMode
import com.sujuan.archive.ui.components.ChapterFastScrollbar
import com.sujuan.archive.ui.components.LocalBitmapCache
import com.sujuan.archive.ui.components.resolveCoverDrawableId
import com.sujuan.archive.ui.state.ReaderUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 沉浸式漫画阅读器：
 * - 支持「条漫连续 / 左右翻页 / 日漫右翻」三种模式
 * - 支持双指缩放（翻页模式）与防盗链 Referer 网络高清图页加载
 * - 支持本地 CBZ/ZIP 解压图页与离线印刷分镜示范页
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicReaderScreen(
  state: ReaderUiState,
  settings: ArchiveSettings,
  onSelectChapter: (Int) -> Unit,
  onSetReadingMode: (ComicReadingMode) -> Unit,
  onOpenSwitchSource: () -> Unit,
  onOpenVerify: (url: String, sourceName: String, reason: String?) -> Unit = { _, _, _ -> },
  onRetry: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bg = Color(0xFF111110)
  val panel = Color(0xEE1B1B19)
  val fg = Color(0xFFECEBE5)
  val muted = Color(0xFF9C9A92)
  val hairline = Color(0x22ECEBE5)

  var showChrome by remember { mutableStateOf(false) }
  var showTocSheet by remember { mutableStateOf(false) }

  val pages = state.content?.comicPages.orEmpty()
  val listState = rememberLazyListState()
  val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })

  val currentPageIndex by remember(settings.comicReadingMode, pages.size) {
    derivedStateOf {
      if (settings.comicReadingMode == ComicReadingMode.VERTICAL_STRIP) {
        listState.firstVisibleItemIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
      } else {
        pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
      }
    }
  }

  val book = state.book
  val currentTitle = state.content?.chapterTitle
    ?: state.chapters.getOrNull(state.currentChapterIndex)?.title
    ?: ""

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(bg)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) { showChrome = !showChrome },
  ) {
    when {
      state.isLoading -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = fg, strokeWidth = 1.6.dp, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.height(10.dp))
            Text("正在加载漫画图页…", style = ArchiveType.caption, color = muted)
          }
        }
      }
      state.error != null -> {
        Column(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Text(state.error, style = ArchiveType.body, color = muted)
          Spacer(modifier = Modifier.height(14.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val verifyTarget = state.verificationUrl
              ?: state.chapters.getOrNull(state.currentChapterIndex)?.url?.substringBefore(",{")?.takeIf { it.startsWith("http") }
              ?: book?.bookUrl?.substringBefore(",{")?.takeIf { it.startsWith("http") }
            if (verifyTarget != null && book?.isLocal != true) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                  .clickable { onOpenVerify(verifyTarget, book?.sourceName.orEmpty(), state.error) }
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              ) {
                Text(if (state.verificationUrl != null) "登录 / 验证" else "网页验证", style = ArchiveType.caption, color = fg)
              }
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                .clickable(onClick = onRetry)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
              Text("重试", style = ArchiveType.caption, color = fg)
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(fg)
                .clickable(onClick = onOpenSwitchSource)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
              Text("精准换源", style = ArchiveType.caption, color = bg)
            }
          }
        }
      }
      pages.isEmpty() -> {
        Column(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Text("本话暂无可用图片页", style = ArchiveType.body, color = muted)
          Spacer(modifier = Modifier.height(12.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                .clickable(onClick = onRetry)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            ) { Text("重试", style = ArchiveType.caption, color = fg) }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(fg)
                .clickable(onClick = onOpenSwitchSource)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            ) { Text("换源", style = ArchiveType.caption, color = bg) }
          }
        }
      }
      settings.comicReadingMode == ComicReadingMode.VERTICAL_STRIP -> {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          item { Spacer(modifier = Modifier.statusBarsPadding()) }
          items(pages, key = { it.index }) { page ->
            ComicPageRenderer(page = page, fillFullWidth = true)
          }
          item {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 28.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              val hasPrev = state.currentChapterIndex > 0
              val hasNext = state.currentChapterIndex < state.chapters.lastIndex
              Box(
                modifier = Modifier
                  .weight(1f)
                  .height(42.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                  .clickable(enabled = hasPrev) { onSelectChapter(state.currentChapterIndex - 1) },
                contentAlignment = Alignment.Center,
              ) {
                Text("上一话", style = ArchiveType.caption, color = if (hasPrev) fg else muted.copy(alpha = 0.4f))
              }
              Box(
                modifier = Modifier
                  .weight(1f)
                  .height(42.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (hasNext) fg else Color.Transparent)
                  .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                  .clickable(enabled = hasNext) { onSelectChapter(state.currentChapterIndex + 1) },
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = if (hasNext) "下一话" else "已是最新话",
                  style = ArchiveType.caption,
                  color = if (hasNext) bg else muted.copy(alpha = 0.45f),
                )
              }
            }
          }
        }
      }
      else -> {
        val rtl = settings.comicReadingMode == ComicReadingMode.HORIZONTAL_RTL
        HorizontalPager(
          state = pagerState,
          reverseLayout = rtl,
          modifier = Modifier.fillMaxSize(),
        ) { pageIdx ->
          var zoom by remember(pageIdx) { mutableFloatStateOf(1f) }
          val transformState = rememberTransformableState { zoomChange, _, _ ->
            zoom = (zoom * zoomChange).coerceIn(1f, 3f)
          }
          Box(
            modifier = Modifier
              .fillMaxSize()
              .transformable(state = transformState)
              .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
              },
            contentAlignment = Alignment.Center,
          ) {
            ComicPageRenderer(page = pages[pageIdx], fillFullWidth = true)
          }
        }
      }
    }

    // 右下角极简纯数字角标（当前图片页/总图片数 + 整本阅读百分比，无解释文字）
    if (settings.comicShowPageNumber && pages.isNotEmpty() && !showChrome) {
      val totalCh = state.chapters.size.coerceAtLeast(1)
      val pageFrac = ((currentPageIndex + 1).toFloat() / pages.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
      val bookPercent = (((state.currentChapterIndex + pageFrac) / totalCh.toFloat()) * 100f).coerceIn(0f, 100f)
      Box(
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .navigationBarsPadding()
          .padding(12.dp)
          .clip(RoundedCornerShape(4.dp))
          .background(Color(0x99141413))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = String.format("%d/%d  %.1f%%", currentPageIndex + 1, pages.size, bookPercent),
          style = ArchiveType.indexMeta,
          fontSize = 10.sp,
          color = fg.copy(alpha = 0.88f),
        )
      }
    }

    // 浮层顶栏
    AnimatedVisibility(
      visible = showChrome,
      enter = slideInVertically { -it } + fadeIn(),
      exit = slideOutVertically { -it } + fadeOut(),
      modifier = Modifier.align(Alignment.TopCenter),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .background(panel)
          .border(0.75.dp, hairline)
          .statusBarsPadding()
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onBack),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.ArrowBack, contentDescription = "返回", tint = fg, modifier = Modifier.size(19.dp))
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(book?.title.orEmpty(), style = ArchiveType.cardTitle, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            text = "$currentTitle · ${currentPageIndex + 1}/${pages.size.coerceAtLeast(1)} 页",
            style = ArchiveType.indexMeta,
            color = muted,
            maxLines = 1,
          )
        }
        if (book?.isLocal != true) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
              .clickable(onClick = onOpenSwitchSource)
              .padding(horizontal = 10.dp, vertical = 5.dp),
          ) {
            Text("换源", style = ArchiveType.caption, color = fg)
          }
        }
      }
    }

    // 浮层底栏
    AnimatedVisibility(
      visible = showChrome,
      enter = slideInVertically { it } + fadeIn(),
      exit = slideOutVertically { it } + fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(panel)
          .border(0.75.dp, hairline)
          .navigationBarsPadding()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // 阅读方向切换
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          ComicReadingMode.entries.forEach { mode ->
            val active = mode == settings.comicReadingMode
            Box(
              modifier = Modifier
                .weight(1f)
                .height(32.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) fg else Color.Transparent)
                .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
                .clickable { onSetReadingMode(mode) },
              contentAlignment = Alignment.Center,
            ) {
              Text(mode.label, style = ArchiveType.caption, color = if (active) bg else fg)
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val hasPrev = state.currentChapterIndex > 0
          val hasNext = state.currentChapterIndex < state.chapters.lastIndex
          Text(
            text = "‹ 上一话",
            style = ArchiveType.caption,
            color = if (hasPrev) fg else muted.copy(alpha = 0.4f),
            modifier = Modifier.clickable(enabled = hasPrev) { onSelectChapter(state.currentChapterIndex - 1) }.padding(8.dp),
          )
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .clickable { showTocSheet = true }
              .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(ArchiveIcons.MenuLines, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("话目 (${state.chapters.size})", style = ArchiveType.caption, color = fg)
          }
          Text(
            text = "下一话 ›",
            style = ArchiveType.caption,
            color = if (hasNext) fg else muted.copy(alpha = 0.4f),
            modifier = Modifier.clickable(enabled = hasNext) { onSelectChapter(state.currentChapterIndex + 1) }.padding(8.dp),
          )
        }
      }
    }
  }

  if (showTocSheet) {
    val tocSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tocReverse by remember { mutableStateOf(false) }
    val displayChapters = remember(state.chapters, tocReverse) {
      if (tocReverse) state.chapters.asReversed() else state.chapters
    }
    val initialIdx = remember(displayChapters, state.currentChapterIndex) {
      displayChapters.indexOfFirst { it.index == state.currentChapterIndex }.coerceAtLeast(0)
    }
    val tocListState = rememberLazyListState(initialFirstVisibleItemIndex = (initialIdx - 2).coerceAtLeast(0))

    ModalBottomSheet(
      onDismissRequest = { showTocSheet = false },
      sheetState = tocSheetState,
      containerColor = Color(0xFF1B1B19),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 320.dp, max = 520.dp)
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("话目 · ${state.chapters.size} 话", style = ArchiveType.featuredBookTitle, color = fg)
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
              .clickable { tocReverse = !tocReverse }
              .padding(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text(if (tocReverse) "↓ 倒序" else "↑ 正序", style = ArchiveType.indexMeta, color = fg)
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
          LazyColumn(
            state = tocListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(end = 22.dp, bottom = 24.dp),
          ) {
            items(displayChapters, key = { it.index }) { ch ->
              val active = ch.index == state.currentChapterIndex
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    showTocSheet = false
                    onSelectChapter(ch.index)
                  }
                  .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = String.format("%03d", ch.index + 1),
                  style = ArchiveType.indexMeta,
                  color = if (active) fg else muted,
                  modifier = Modifier.width(38.dp),
                )
                Text(
                  text = ch.title,
                  style = ArchiveType.body,
                  color = if (active) fg else muted,
                  modifier = Modifier.weight(1f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (ch.wordHint.isNotBlank()) Text(ch.wordHint, style = ArchiveType.indexMeta, color = muted)
              }
              Box(modifier = Modifier.fillMaxWidth().height(0.6.dp).background(hairline))
            }
          }
          ChapterFastScrollbar(
            listState = tocListState,
            totalCount = displayChapters.size,
            labelForIndex = { idx ->
              val ch = displayChapters.getOrNull(idx)
              if (ch != null) "${ch.index + 1} · ${ch.title}" else "${idx + 1}"
            },
            thumbColor = fg,
            trackColor = hairline,
            bubbleBg = fg,
            bubbleFg = bg,
            bubbleBorder = hairline,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }
    }
  }
}

@Composable
private fun ComicPageRenderer(
  page: ComicPage,
  fillFullWidth: Boolean,
) {
  val context = LocalContext.current
  val drawableId = resolveCoverDrawableId(page.drawableName)

  when {
    drawableId != null -> {
      Column(modifier = Modifier.fillMaxWidth()) {
        Image(
          painter = painterResource(drawableId),
          contentDescription = page.demoCaption,
          contentScale = ContentScale.FillWidth,
          modifier = Modifier.fillMaxWidth(),
        )
        if (!page.demoCaption.isNullOrBlank()) {
          Text(
            text = page.demoCaption,
            style = ArchiveType.indexMeta,
            color = Color(0xFFB3B1A8),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }
      }
    }
    !page.localPath.isNullOrBlank() -> {
      val bmp = remember(page.localPath) { LocalBitmapCache.getFileBitmap(page.localPath) }
      if (bmp != null) {
        Image(
          bitmap = bmp.asImageBitmap(),
          contentDescription = "第 ${page.index + 1} 页",
          contentScale = ContentScale.FillWidth,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
    !page.imageUrl.isNullOrBlank() -> {
      val req = remember(page.imageUrl, page.referer) {
        val safeReferer = BookSourceEngine.sanitizeReferer(page.referer)
        ImageRequest.Builder(context)
          .data(page.imageUrl.substringBefore(",{").trim())
          .addHeader("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT)
          .apply { if (safeReferer != null) runCatching { addHeader("Referer", safeReferer) } }
          .crossfade(true)
          .build()
      }
      Column(modifier = Modifier.fillMaxWidth()) {
        SubcomposeAsyncImage(
          model = req,
          contentDescription = "第 ${page.index + 1} 页",
          contentScale = if (fillFullWidth) ContentScale.FillWidth else ContentScale.Fit,
          modifier = Modifier.fillMaxWidth(),
          loading = {
            Box(
              modifier = Modifier.fillMaxWidth().aspectRatio(0.72f).background(Color(0xFF1A1A18)),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = String.format("%02d", page.index + 1),
                style = ArchiveType.statFigure,
                color = Color(0xFF4F4E49),
              )
            }
          },
          error = {
            Box(
              modifier = Modifier.fillMaxWidth().height(200.dp).background(Color(0xFF1A1A18)),
              contentAlignment = Alignment.Center,
            ) {
              Text("第 ${page.index + 1} 页加载失败", style = ArchiveType.caption, color = Color(0xFF8C8A82))
            }
          },
        )
        if (!page.demoCaption.isNullOrBlank()) {
          Text(
            text = page.demoCaption,
            style = ArchiveType.caption,
            color = Color(0xFFB3B1A8),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
          )
        }
      }
    }
    else -> {
      // 精致印刷感离线漫画分镜示范页（白纸黑框，忠实日漫原稿纸气质）
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 4.dp)
          .background(Color(0xFFF6F5F0))
          .border(1.dp, Color(0xFF2B2B28))
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = page.demoCaption ?: "PAGE ${page.index + 1}",
            style = ArchiveType.indexMeta,
            color = Color(0xFF6B6961),
          )
          Box(modifier = Modifier.size(4.dp).background(Color(0xFF171715)))
        }
        page.demoPanels.forEachIndexed { i, text ->
          val panelHeight = when (i) {
            0 -> 150.dp
            1 -> 130.dp
            else -> 116.dp
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = panelHeight)
              .background(if (i % 2 == 0) Color(0xFFFEFEFC) else Color(0xFFEFEEE9))
              .border(1.2.dp, Color(0xFF171715))
              .padding(16.dp),
            contentAlignment = Alignment.CenterStart,
          ) {
            Text(
              text = text,
              style = ArchiveType.body,
              color = Color(0xFF171715),
            )
          }
        }
      }
    }
  }
}
