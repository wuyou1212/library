package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sujuan.archive.data.engine.TtsUiState
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.ReaderPaperTheme
import com.sujuan.archive.ui.components.ChapterFastScrollbar
import com.sujuan.archive.ui.state.ReaderUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveType
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 沉浸式小说阅读器（v3 · 含 TTS 语音朗读）：
 * - 轻触屏幕任意处唤出 / 隐藏极简顶栏与底栏
 * - 支持字号、行距、页边距与 6 种护眼纸色（素纸 / 宣纸 / 青纸 / 冷灰 / 夜墨 / 子夜）
 * - 内置 Android 原生 TTS 语音朗读：当前段落高亮 + 平滑自动滚屏跟随 + 点段跳播 + 语速/音调/定时关闭/自动连播下章/系统音色选择
 * - 遇到登录 / 人机验证报错时支持一键打开可见 WebView 窗口验证
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelReaderScreen(
  state: ReaderUiState,
  settings: ArchiveSettings,
  ttsState: TtsUiState = TtsUiState(),
  onSelectChapter: (Int) -> Unit,
  onSetFontSize: (Float) -> Unit,
  onSetLineHeight: (Float) -> Unit,
  onSetPaddingDp: (Int) -> Unit,
  onSetPaperTheme: (ReaderPaperTheme) -> Unit,
  onStartTts: (fromIndex: Int?) -> Unit = {},
  onToggleTtsPlayPause: () -> Unit = {},
  onStopTts: () -> Unit = {},
  onTtsPrevParagraph: () -> Unit = {},
  onTtsNextParagraph: () -> Unit = {},
  onTtsJumpParagraph: (Int) -> Unit = {},
  onSetTtsRate: (Float) -> Unit = {},
  onSetTtsPitch: (Float) -> Unit = {},
  onSetTtsAutoNext: (Boolean) -> Unit = {},
  onSelectTtsVoice: (String) -> Unit = {},
  onSetTtsSleepMinutes: (Int) -> Unit = {},
  onOpenSwitchSource: () -> Unit,
  onOpenVerify: (url: String, sourceName: String, reason: String?) -> Unit = { _, _, _ -> },
  onRetry: () -> Unit,
  onBack: () -> Unit,
  initialShowTtsPanel: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val paper = settings.readerPaperTheme
  val bgColor = Color(paper.bgHex)
  val fgColor = Color(paper.textHex)
  val secondaryColor = Color(paper.secondaryHex)
  val panelColor = if (paper.isDark) Color(0xFF1A1B1D) else Color(0xFFFAF9F5)
  val hairline = fgColor.copy(alpha = 0.11f)
  val highlightBg = fgColor.copy(alpha = if (paper.isDark) 0.10f else 0.065f)

  var showChrome by remember { mutableStateOf(false) }
  var showTocSheet by remember { mutableStateOf(false) }
  var showTypographyPanel by remember { mutableStateOf(false) }
  var showTtsControlsExpanded by remember(initialShowTtsPanel) { mutableStateOf(initialShowTtsPanel) }
  var showVoiceSheet by remember { mutableStateOf(false) }

  val listState = rememberLazyListState()

  // 切章时回到顶部
  LaunchedEffect(state.currentChapterIndex) {
    listState.scrollToItem(0)
  }

  // TTS 朗读段落推进时平滑滚动跟随（第 0 项为章节标题头，正文段落偏移 +1）
  LaunchedEffect(ttsState.isActive, ttsState.currentParagraphIndex) {
    if (ttsState.isActive && ttsState.currentParagraphIndex >= 0) {
      val targetListIndex = ttsState.currentParagraphIndex + 1
      val visible = listState.layoutInfo.visibleItemsInfo
      val isComfortablyVisible = visible.any { item ->
        item.index == targetListIndex && item.offset >= 40 &&
          item.offset + item.size < listState.layoutInfo.viewportEndOffset - 180
      }
      if (!isComfortablyVisible) {
        runCatching { listState.animateScrollToItem(targetListIndex, scrollOffset = -120) }
      }
    }
  }

  // 退出阅读器时自动停止 TTS 释放音频焦点
  DisposableEffect(Unit) {
    onDispose {
      onStopTts()
    }
  }

  val book = state.book
  val paragraphs = state.content?.paragraphs.orEmpty()
  val currentTitle = state.content?.chapterTitle
    ?: state.chapters.getOrNull(state.currentChapterIndex)?.title
    ?: ""

  // 实时计算本章当前视觉页码（current/total）与全书阅读百分比（右下角极简纯数字展示）
  val readerFooterStats by remember(listState, paragraphs.size, state.currentChapterIndex, state.chapters.size) {
    derivedStateOf {
      val layoutInfo = listState.layoutInfo
      val totalItems = (paragraphs.size + 2).coerceAtLeast(1)
      val visibleItems = layoutInfo.visibleItemsInfo
      val avgItemPx = if (visibleItems.isNotEmpty()) {
        (visibleItems.sumOf { it.size }.toFloat() / visibleItems.size).coerceAtLeast(1f)
      } else {
        120f
      }
      val viewportPx = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
      val totalContentPx = (totalItems * avgItemPx).coerceAtLeast(viewportPx.toFloat())
      val totalPages = ceil(totalContentPx / viewportPx.toFloat()).toInt().coerceAtLeast(1)
      val scrolledPx = (listState.firstVisibleItemIndex * avgItemPx + listState.firstVisibleItemScrollOffset)
        .coerceAtLeast(0f)
      val maxScrollPx = (totalContentPx - viewportPx).coerceAtLeast(1f)
      val chapterFrac = if (totalPages <= 1) {
        1f
      } else {
        (scrolledPx / maxScrollPx).coerceIn(0f, 1f)
      }
      val currentPage = (chapterFrac * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1) + 1
      val totalChapters = state.chapters.size.coerceAtLeast(1)
      val bookPercent = (((state.currentChapterIndex + chapterFrac) / totalChapters.toFloat()) * 100f)
        .coerceIn(0f, 100f)
      Triple(currentPage, totalPages, bookPercent)
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(bgColor),
  ) {
    // 正文阅读区
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
        ) {
          showChrome = !showChrome
          if (!showChrome) showTypographyPanel = false
        },
    ) {
      // 极轻页眉（书名 + 听书指示 + 章节序号）
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = settings.novelHorizontalPaddingDp.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = book?.title.orEmpty(),
          style = ArchiveType.indexMeta,
          color = secondaryColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (ttsState.isActive) {
          Spacer(modifier = Modifier.width(8.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(highlightBg)
              .clickable { showTtsControlsExpanded = !showTtsControlsExpanded }
              .padding(horizontal = 6.dp, vertical = 2.dp),
          ) {
            Icon(ArchiveIcons.VolumeUp, contentDescription = null, tint = fgColor, modifier = Modifier.size(11.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = if (ttsState.isPlaying) "朗读中" else "已暂停",
              style = ArchiveType.indexMeta,
              color = fgColor,
            )
          }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
          text = String.format("%02d / %02d", state.currentChapterIndex + 1, state.chapters.size.coerceAtLeast(1)),
          style = ArchiveType.indexMeta,
          color = secondaryColor,
        )
      }

      when {
        state.isLoading -> {
          Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = fgColor, strokeWidth = 1.6.dp, modifier = Modifier.size(22.dp))
          }
        }
        state.error != null -> {
          Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Text(text = state.error, style = ArchiveType.body, color = secondaryColor)
            Spacer(modifier = Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              val verifyTarget = state.verificationUrl
                ?: state.chapters.getOrNull(state.currentChapterIndex)?.url?.substringBefore(",{")?.takeIf { it.startsWith("http") }
                ?: book?.bookUrl?.substringBefore(",{")?.takeIf { it.startsWith("http") }
              if (verifyTarget != null && book?.isLocal != true) {
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.85.dp, hairline, RoundedCornerShape(8.dp))
                    .clickable { onOpenVerify(verifyTarget, book?.sourceName.orEmpty(), state.error) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Text(if (state.verificationUrl != null) "登录 / 验证" else "网页验证", style = ArchiveType.caption, color = fgColor)
                }
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .border(0.85.dp, hairline, RoundedCornerShape(8.dp))
                  .clickable(onClick = onRetry)
                  .padding(horizontal = 14.dp, vertical = 8.dp),
              ) {
                Text("重试", style = ArchiveType.caption, color = fgColor)
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(fgColor)
                  .clickable(onClick = onOpenSwitchSource)
                  .padding(horizontal = 16.dp, vertical = 8.dp),
              ) {
                Text("精准换源", style = ArchiveType.caption, color = bgColor)
              }
            }
          }
        }
        else -> {
          val bottomInset = when {
            ttsState.isActive && showTtsControlsExpanded -> 252.dp
            ttsState.isActive -> 104.dp
            else -> 56.dp
          }
          LazyColumn(
            state = listState,
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth(),
            contentPadding = PaddingValues(
              start = settings.novelHorizontalPaddingDp.dp,
              end = settings.novelHorizontalPaddingDp.dp,
              top = 12.dp,
              bottom = bottomInset,
            ),
          ) {
            item(key = "chapter_title") {
              Column {
                Text(
                  text = currentTitle,
                  fontFamily = FontFamily.Serif,
                  fontWeight = FontWeight.Medium,
                  fontSize = (settings.novelFontSizeSp + 4.5f).sp,
                  lineHeight = (settings.novelFontSizeSp + 12f).sp,
                  color = fgColor,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Box(modifier = Modifier.width(44.dp).height(1.dp).background(hairline))
                  Spacer(modifier = Modifier.width(6.dp))
                  Box(modifier = Modifier.size(3.5.dp).background(secondaryColor))
                }
                Spacer(modifier = Modifier.height(22.dp))
              }
            }

            itemsIndexed(
              items = paragraphs,
              key = { idx, _ -> "p_${state.currentChapterIndex}_$idx" },
            ) { idx, para ->
              val isSpoken = ttsState.isActive && ttsState.currentParagraphIndex == idx
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .then(
                    if (ttsState.isActive) {
                      Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                      ) { onTtsJumpParagraph(idx) }
                    } else Modifier,
                  ),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .then(
                      if (isSpoken) {
                        Modifier
                          .clip(RoundedCornerShape(6.dp))
                          .background(highlightBg)
                          .padding(horizontal = 8.dp, vertical = 6.dp)
                      } else Modifier,
                    ),
                ) {
                  if (isSpoken) {
                    Box(
                      modifier = Modifier
                        .padding(top = 6.dp)
                        .width(2.5.dp)
                        .height((settings.novelFontSizeSp * 1.15f).dp)
                        .background(fgColor)
                        .align(Alignment.Top),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                  }
                  Text(
                    text = "　　$para",
                    fontFamily = FontFamily.Serif,
                    fontWeight = if (isSpoken) FontWeight.Medium else FontWeight.Normal,
                    fontSize = settings.novelFontSizeSp.sp,
                    lineHeight = (settings.novelFontSizeSp * settings.novelLineHeightMultiplier).sp,
                    color = if (ttsState.isActive && !isSpoken) fgColor.copy(alpha = 0.72f) else fgColor,
                  )
                }
                Spacer(modifier = Modifier.height(settings.novelParagraphSpacingDp.dp))
              }
            }

            item(key = "chapter_footer") {
              Column {
                Spacer(modifier = Modifier.height(22.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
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
                    Text(
                      text = "上一章",
                      style = ArchiveType.caption,
                      color = if (hasPrev) fgColor else secondaryColor.copy(alpha = 0.4f),
                    )
                  }
                  Box(
                    modifier = Modifier
                      .weight(1f)
                      .height(42.dp)
                      .clip(RoundedCornerShape(8.dp))
                      .background(if (hasNext) fgColor else Color.Transparent)
                      .border(0.8.dp, hairline, RoundedCornerShape(8.dp))
                      .clickable(enabled = hasNext) { onSelectChapter(state.currentChapterIndex + 1) },
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = if (hasNext) "下一章" else "已是末章",
                      style = ArchiveType.caption,
                      color = if (hasNext) bgColor else secondaryColor.copy(alpha = 0.45f),
                    )
                  }
                }
              }
            }
          }
        }
      }

      // 极简常驻页脚（左侧章名 + 右下角纯数字：章内页/总页 + 全书百分比，无冗余解释文字；TTS 面板展开时自动让位避免透字）
      if (!state.isLoading && state.error == null && !ttsState.isActive) {
        val (curPage, totPages, bookPct) = readerFooterStats
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = settings.novelHorizontalPaddingDp.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = currentTitle,
            style = ArchiveType.indexMeta,
            fontSize = 10.sp,
            color = secondaryColor.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Text(
            text = String.format("%d/%d  %.1f%%", curPage, totPages, bookPct),
            style = ArchiveType.indexMeta,
            fontSize = 10.sp,
            color = secondaryColor.copy(alpha = 0.85f),
            maxLines = 1,
            softWrap = false,
          )
        }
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
          .background(panelColor.copy(alpha = 0.96f))
          .border(0.75.dp, hairline)
          .statusBarsPadding()
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(onClick = onBack),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.ArrowBack, contentDescription = "返回", tint = fgColor, modifier = Modifier.size(19.dp))
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(book?.title.orEmpty(), style = ArchiveType.cardTitle, color = fgColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(currentTitle, style = ArchiveType.indexMeta, color = secondaryColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (book?.isLocal != true) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
              .clickable(onClick = onOpenSwitchSource)
              .padding(horizontal = 10.dp, vertical = 5.dp),
          ) {
            Text("换源", style = ArchiveType.caption, color = fgColor)
          }
        }
      }
    }

    // ★ TTS 语音朗读悬浮面板（激活且未遮挡主设置栏时显示）
    AnimatedVisibility(
      visible = ttsState.isActive && !showChrome,
      enter = slideInVertically { it } + fadeIn(),
      exit = slideOutVertically { it } + fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      TtsFloatingPlayerPanel(
        ttsState = ttsState,
        expanded = showTtsControlsExpanded,
        panelColor = panelColor,
        fgColor = fgColor,
        bgColor = bgColor,
        secondaryColor = secondaryColor,
        hairline = hairline,
        onToggleExpand = { showTtsControlsExpanded = !showTtsControlsExpanded },
        onTogglePlayPause = onToggleTtsPlayPause,
        onPrev = onTtsPrevParagraph,
        onNext = onTtsNextParagraph,
        onSetRate = onSetTtsRate,
        onSetPitch = onSetTtsPitch,
        onToggleAutoNext = { onSetTtsAutoNext(!ttsState.autoNextChapter) },
        onSetSleepMinutes = onSetTtsSleepMinutes,
        onOpenVoices = { showVoiceSheet = true },
        onClose = {
          showTtsControlsExpanded = false
          onStopTts()
        },
      )
    }

    // 浮层底栏 + 排版设置面板
    AnimatedVisibility(
      visible = showChrome,
      enter = slideInVertically { it } + fadeIn(),
      exit = slideOutVertically { it } + fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(panelColor.copy(alpha = 0.97f))
          .border(0.75.dp, hairline)
          .navigationBarsPadding()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
      ) {
        AnimatedVisibility(visible = showTypographyPanel) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = ArchiveSpacing.md),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("字号", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(42.dp))
              ReaderStepperButton("A−", fgColor, hairline) { onSetFontSize(settings.novelFontSizeSp - 1f) }
              Text(
                text = "${settings.novelFontSizeSp.toInt()}sp",
                style = ArchiveType.indexMeta,
                color = fgColor,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
              ReaderStepperButton("A+", fgColor, hairline) { onSetFontSize(settings.novelFontSizeSp + 1f) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("行距", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(42.dp))
              ReaderStepperButton("紧", fgColor, hairline) { onSetLineHeight(settings.novelLineHeightMultiplier - 0.12f) }
              Text(
                text = String.format("%.2f", settings.novelLineHeightMultiplier),
                style = ArchiveType.indexMeta,
                color = fgColor,
                modifier = Modifier.padding(horizontal = 14.dp),
              )
              ReaderStepperButton("松", fgColor, hairline) { onSetLineHeight(settings.novelLineHeightMultiplier + 0.12f) }
              Spacer(modifier = Modifier.width(12.dp))
              ReaderStepperButton("边距 ${settings.novelHorizontalPaddingDp}", fgColor, hairline) {
                val next = when {
                  settings.novelHorizontalPaddingDp < 20 -> 24
                  settings.novelHorizontalPaddingDp < 28 -> 32
                  else -> 16
                }
                onSetPaddingDp(next)
              }
            }
            // 6 种护眼纸色横滑选择
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            ) {
              Text("纸色", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(34.dp))
              ReaderPaperTheme.entries.forEach { preset ->
                val active = preset == paper
                Box(
                  modifier = Modifier
                    .width(56.dp)
                    .height(32.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(preset.bgHex))
                    .border(
                      width = if (active) 1.5.dp else 0.75.dp,
                      color = if (active) fgColor else hairline,
                      shape = RoundedCornerShape(6.dp),
                    )
                    .clickable { onSetPaperTheme(preset) },
                  contentAlignment = Alignment.Center,
                ) {
                  Text(preset.label, style = ArchiveType.caption, color = Color(preset.textHex))
                }
              }
            }
            Box(modifier = Modifier.fillMaxWidth().height(0.75.dp).background(hairline))
          }
        }

        if (state.chapters.size > 1) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              text = "上一章",
              style = ArchiveType.caption,
              color = if (state.currentChapterIndex > 0) fgColor else secondaryColor.copy(alpha = 0.4f),
              modifier = Modifier.clickable(enabled = state.currentChapterIndex > 0) {
                onSelectChapter(state.currentChapterIndex - 1)
              },
            )
            Slider(
              value = state.currentChapterIndex.toFloat(),
              onValueChange = { onSelectChapter(it.toInt()) },
              valueRange = 0f..state.chapters.lastIndex.toFloat(),
              colors = SliderDefaults.colors(
                thumbColor = fgColor,
                activeTrackColor = fgColor,
                inactiveTrackColor = hairline,
              ),
              modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            Text(
              text = "下一章",
              style = ArchiveType.caption,
              color = if (state.currentChapterIndex < state.chapters.lastIndex) fgColor else secondaryColor.copy(alpha = 0.4f),
              modifier = Modifier.clickable(enabled = state.currentChapterIndex < state.chapters.lastIndex) {
                onSelectChapter(state.currentChapterIndex + 1)
              },
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.SpaceAround,
        ) {
          ReaderActionItem(ArchiveIcons.MenuLines, "目录", fgColor) { showTocSheet = true }
          ReaderActionItem(
            icon = ArchiveIcons.Headphones,
            label = if (ttsState.isActive) "听书中" else "听书",
            tint = fgColor,
          ) {
            showChrome = false
            showTypographyPanel = false
            showTtsControlsExpanded = true
            if (!ttsState.isActive) {
              val firstPara = (listState.firstVisibleItemIndex - 1).coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
              onStartTts(firstPara)
            }
          }
          ReaderActionItem(ArchiveIcons.TextTune, "排版", fgColor) { showTypographyPanel = !showTypographyPanel }
          ReaderActionItem(
            if (paper.isDark) ArchiveIcons.Sun else ArchiveIcons.Moon,
            if (paper.isDark) "日间" else "夜墨",
            fgColor,
          ) {
            onSetPaperTheme(if (paper.isDark) ReaderPaperTheme.ARCHIVAL else ReaderPaperTheme.INK)
          }
        }
      }
    }
  }

  // 目录抽屉（带右侧快速定位滑块 Fast Scroller + 自动定位当前章 + 正倒序 + 搜索过滤）
  if (showTocSheet) {
    val tocSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tocReverse by remember { mutableStateOf(false) }
    var tocQuery by remember { mutableStateOf("") }
    val tocScope = rememberCoroutineScope()
    val displayChapters = remember(state.chapters, tocReverse, tocQuery) {
      val base = if (tocReverse) state.chapters.asReversed() else state.chapters
      val q = tocQuery.trim()
      if (q.isEmpty()) base else base.filter { it.title.contains(q, ignoreCase = true) || "${it.index + 1}".contains(q) }
    }
    val initialScrollPos = remember(displayChapters, state.currentChapterIndex) {
      displayChapters.indexOfFirst { it.index == state.currentChapterIndex }.coerceAtLeast(0)
    }
    val tocListState = rememberLazyListState(initialFirstVisibleItemIndex = (initialScrollPos - 2).coerceAtLeast(0))

    ModalBottomSheet(
      onDismissRequest = { showTocSheet = false },
      sheetState = tocSheetState,
      containerColor = panelColor,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 340.dp, max = 560.dp)
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("目录 · ${state.chapters.size} 章", style = ArchiveType.featuredBookTitle, color = fgColor)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
                .clickable {
                  val pos = displayChapters.indexOfFirst { it.index == state.currentChapterIndex }
                  if (pos >= 0) tocScope.launch { tocListState.scrollToItem((pos - 2).coerceAtLeast(0)) }
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
              Text("定位当前", style = ArchiveType.indexMeta, color = fgColor)
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
                .clickable { tocReverse = !tocReverse }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
              Text(if (tocReverse) "↓ 倒序" else "↑ 正序", style = ArchiveType.indexMeta, color = fgColor)
            }
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(fgColor.copy(alpha = 0.05f))
            .border(0.6.dp, hairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(ArchiveIcons.Search, contentDescription = null, tint = secondaryColor, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(6.dp))
          BasicTextField(
            value = tocQuery,
            onValueChange = { tocQuery = it },
            singleLine = true,
            textStyle = ArchiveType.caption.copy(color = fgColor),
            cursorBrush = SolidColor(fgColor),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
              if (tocQuery.isEmpty()) Text("筛选章节名或序号…", style = ArchiveType.caption, color = secondaryColor)
              inner()
            },
          )
          if (tocQuery.isNotEmpty()) {
            Text(
              text = "清空",
              style = ArchiveType.indexMeta,
              color = secondaryColor,
              modifier = Modifier.clickable { tocQuery = "" },
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        ) {
          LazyColumn(
            state = tocListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(end = 22.dp, bottom = 24.dp),
          ) {
            items(displayChapters, key = { it.index }) { ch ->
              val current = ch.index == state.currentChapterIndex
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
                  text = String.format("%04d", ch.index + 1),
                  style = ArchiveType.indexMeta,
                  color = if (current) fgColor else secondaryColor,
                  modifier = Modifier.width(42.dp),
                )
                Text(
                  text = ch.title,
                  style = ArchiveType.body,
                  fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                  color = if (current) fgColor else secondaryColor,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (current) Box(modifier = Modifier.size(5.dp).background(fgColor))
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
            thumbColor = fgColor,
            trackColor = hairline,
            bubbleBg = fgColor,
            bubbleFg = bgColor,
            bubbleBorder = hairline,
            modifier = Modifier.align(Alignment.CenterEnd),
          )
        }
      }
    }
  }

  // TTS 音色选择抽屉
  if (showVoiceSheet) {
    ModalBottomSheet(
      onDismissRequest = { showVoiceSheet = false },
      containerColor = panelColor,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 200.dp, max = 420.dp)
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Text("选择朗读音色", style = ArchiveType.featuredBookTitle, color = fgColor)
        Spacer(modifier = Modifier.height(4.dp))
        Text("来自系统已安装的文字转语音（TTS）引擎", style = ArchiveType.indexMeta, color = secondaryColor)
        Spacer(modifier = Modifier.height(12.dp))
        if (ttsState.availableVoices.isEmpty()) {
          Text(
            text = "当前系统引擎仅提供默认音色，可在手机「设置 → 无障碍 → 文字转语音」中下载更多中文语音包。",
            style = ArchiveType.caption,
            color = secondaryColor,
            modifier = Modifier.padding(vertical = 20.dp),
          )
        } else {
          LazyColumn(contentPadding = PaddingValues(bottom = 28.dp)) {
            items(ttsState.availableVoices, key = { it.id }) { voice ->
              val selected = voice.id == ttsState.selectedVoiceId
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    onSelectTtsVoice(voice.id)
                    showVoiceSheet = false
                  }
                  .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = voice.displayName,
                  style = ArchiveType.body,
                  color = if (selected) fgColor else secondaryColor,
                  modifier = Modifier.weight(1f),
                )
                Text(
                  text = voice.localeLabel,
                  style = ArchiveType.indexMeta,
                  color = secondaryColor,
                )
                if (selected) {
                  Spacer(modifier = Modifier.width(8.dp))
                  Box(modifier = Modifier.size(6.dp).background(fgColor))
                }
              }
              Box(modifier = Modifier.fillMaxWidth().height(0.6.dp).background(hairline))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TtsFloatingPlayerPanel(
  ttsState: TtsUiState,
  expanded: Boolean,
  panelColor: Color,
  fgColor: Color,
  bgColor: Color,
  secondaryColor: Color,
  hairline: Color,
  onToggleExpand: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onSetRate: (Float) -> Unit,
  onSetPitch: (Float) -> Unit,
  onToggleAutoNext: () -> Unit,
  onSetSleepMinutes: (Int) -> Unit,
  onOpenVoices: () -> Unit,
  onClose: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .background(panelColor.copy(alpha = 0.97f))
      .border(0.75.dp, hairline)
      .navigationBarsPadding()
      .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 顶部主播控行（可折叠展开参数）
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier
          .weight(1f)
          .clickable(role = Role.Button, onClick = onToggleExpand),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(ArchiveIcons.Headphones, contentDescription = null, tint = fgColor, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = when {
              ttsState.isInitializing -> "正在启动语音引擎…"
              ttsState.isPlaying -> "TTS 语音朗读"
              else -> "朗读已暂停"
            },
            style = ArchiveType.cardTitle,
            color = fgColor,
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (expanded) "收起" else "调节",
            style = ArchiveType.indexMeta,
            color = secondaryColor,
          )
        }
        Spacer(modifier = Modifier.height(2.dp))
        val progressText = buildString {
          val cur = (ttsState.currentParagraphIndex + 1).coerceAtLeast(0)
          append("$cur / ${ttsState.totalParagraphs} 段")
          append(" · ${String.format("%.2fx", ttsState.speechRate)}")
          if (ttsState.sleepRemainingSeconds > 0) {
            val m = ttsState.sleepRemainingSeconds / 60
            val s = ttsState.sleepRemainingSeconds % 60
            append(String.format(" · %02d:%02d后停", m, s))
          }
        }
        Text(text = progressText, style = ArchiveType.indexMeta, color = secondaryColor)
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .border(0.75.dp, hairline, CircleShape)
            .clickable(role = Role.Button, onClick = onPrev),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.SkipPrevious, contentDescription = "上一段", tint = fgColor, modifier = Modifier.size(16.dp))
        }
        Box(
          modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(fgColor)
            .clickable(role = Role.Button, onClick = onTogglePlayPause),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (ttsState.isPlaying) ArchiveIcons.Pause else ArchiveIcons.Play,
            contentDescription = if (ttsState.isPlaying) "暂停" else "播放",
            tint = bgColor,
            modifier = Modifier.size(17.dp),
          )
        }
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .border(0.75.dp, hairline, CircleShape)
            .clickable(role = Role.Button, onClick = onNext),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.SkipNext, contentDescription = "下一段", tint = fgColor, modifier = Modifier.size(16.dp))
        }
        Box(
          modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClose),
          contentAlignment = Alignment.Center,
        ) {
          Icon(ArchiveIcons.Close, contentDescription = "退出听书", tint = secondaryColor, modifier = Modifier.size(15.dp))
        }
      }
    }

    if (!ttsState.errorMessage.isNullOrBlank()) {
      Text(
        text = ttsState.errorMessage,
        style = ArchiveType.caption,
        color = Color(0xFFB54A4A),
      )
    }

    AnimatedVisibility(visible = expanded) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.fillMaxWidth().height(0.6.dp).background(hairline))

        // 语速 + 音调
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("语速", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(34.dp))
            ReaderStepperButton("−", fgColor, hairline) { onSetRate(ttsState.speechRate - 0.1f) }
            Text(
              text = String.format("%.2fx", ttsState.speechRate),
              style = ArchiveType.indexMeta,
              color = fgColor,
              modifier = Modifier.padding(horizontal = 8.dp),
            )
            ReaderStepperButton("+", fgColor, hairline) { onSetRate(ttsState.speechRate + 0.1f) }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("音调", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(34.dp))
            ReaderStepperButton("−", fgColor, hairline) { onSetPitch(ttsState.pitch - 0.05f) }
            Text(
              text = String.format("%.2f", ttsState.pitch),
              style = ArchiveType.indexMeta,
              color = fgColor,
              modifier = Modifier.padding(horizontal = 7.dp),
            )
            ReaderStepperButton("+", fgColor, hairline) { onSetPitch(ttsState.pitch + 0.05f) }
          }
        }

        // 定时关闭芯片行
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text("定时", style = ArchiveType.caption, color = secondaryColor, modifier = Modifier.width(34.dp))
          listOf(0 to "关", 15 to "15分", 30 to "30分", 60 to "60分").forEach { (mins, label) ->
            val active = ttsState.sleepMinutesSelected == mins && (mins == 0 || ttsState.sleepRemainingSeconds > 0)
            Box(
              modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) fgColor else Color.Transparent)
                .border(0.7.dp, hairline, RoundedCornerShape(6.dp))
                .clickable(role = Role.Button) { onSetSleepMinutes(mins) },
              contentAlignment = Alignment.Center,
            ) {
              Text(label, style = ArchiveType.indexMeta, color = if (active) bgColor else fgColor)
            }
          }
        }

        // 自动下一章 + 音色选择 + 轻点段落提示
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (ttsState.autoNextChapter) fgColor else Color.Transparent)
                .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onToggleAutoNext)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text(
                text = if (ttsState.autoNextChapter) "自动连播下章：开" else "自动连播下章：关",
                style = ArchiveType.indexMeta,
                color = if (ttsState.autoNextChapter) bgColor else fgColor,
              )
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(0.75.dp, hairline, RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onOpenVoices)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text("系统音色 ›", style = ArchiveType.indexMeta, color = fgColor)
            }
          }
          Text("点正文可跳播", style = ArchiveType.indexMeta, color = secondaryColor)
        }
      }
    }
  }
}

@Composable
private fun ReaderStepperButton(
  label: String,
  fg: Color,
  border: Color,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .height(28.dp)
      .clip(RoundedCornerShape(6.dp))
      .border(0.75.dp, border, RoundedCornerShape(6.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = ArchiveType.caption, color = fg)
  }
}

@Composable
private fun ReaderActionItem(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  tint: Color,
  onClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
    Spacer(modifier = Modifier.height(3.dp))
    Text(label, style = ArchiveType.navLabel, color = tint)
  }
}
