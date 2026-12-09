package com.sujuan.archive.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.sujuan.archive.ui.theme.ArchiveType
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 章节目录右侧快速定位滑块（Fast Scroller）：
 * - 支持直接点击轨道或按住上下拖动，千章小说可 0.2 秒直达任意章节
 * - 拖拽时在滑块左侧弹出实时章节预览胶囊（编号 + 标题），松手自动隐去
 * - 自动与 [listState] 双向同步，普通滚动时滑块平滑跟随
 */
@Composable
fun ChapterFastScrollbar(
  listState: LazyListState,
  totalCount: Int,
  labelForIndex: (Int) -> String,
  thumbColor: Color,
  trackColor: Color,
  bubbleBg: Color,
  bubbleFg: Color,
  bubbleBorder: Color,
  modifier: Modifier = Modifier,
  itemIndexOffset: Int = 0,
) {
  if (totalCount < 8) return

  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current

  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var lastTickIndex by remember { mutableIntStateOf(-1) }

  val scrollFraction by remember(listState, totalCount, itemIndexOffset) {
    derivedStateOf {
      val layoutInfo = listState.layoutInfo
      val visibleCount = layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
      val maxFirst = (totalCount - visibleCount).coerceAtLeast(1)
      val adjustedFirst = (listState.firstVisibleItemIndex - itemIndexOffset).coerceIn(0, maxFirst)
      (adjustedFirst.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
    }
  }

  val activeFraction = if (isDragging) dragFraction else scrollFraction
  val activeChapterPos = (activeFraction * (totalCount - 1).coerceAtLeast(0)).roundToInt()
    .coerceIn(0, (totalCount - 1).coerceAtLeast(0))

  BoxWithConstraints(
    modifier = modifier
      .fillMaxHeight()
      .width(28.dp),
    contentAlignment = Alignment.TopEnd,
  ) {
    val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
    val thumbHeightDp = if (totalCount > 400) 40.dp else 48.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
    val usableRangePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val thumbTopPx = (activeFraction * usableRangePx).roundToInt()

    fun jumpToY(yPx: Float) {
      val frac = ((yPx - thumbHeightPx * 0.5f) / usableRangePx).coerceIn(0f, 1f)
      dragFraction = frac
      val targetChapter = (frac * (totalCount - 1).coerceAtLeast(0)).roundToInt()
        .coerceIn(0, (totalCount - 1).coerceAtLeast(0))
      if (targetChapter != lastTickIndex) {
        if (kotlin.math.abs(targetChapter - lastTickIndex) >= (totalCount / 40).coerceAtLeast(1)) {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        lastTickIndex = targetChapter
        scope.launch {
          listState.scrollToItem(itemIndexOffset + targetChapter)
        }
      }
    }

    // 整条透明可触控轨道（增大命中热区至 28dp，防止手指难按到）
    Box(
      modifier = Modifier
        .fillMaxHeight()
        .width(28.dp)
        .pointerInput(totalCount, itemIndexOffset, usableRangePx) {
          detectTapGestures { offset ->
            isDragging = true
            jumpToY(offset.y)
            isDragging = false
          }
        }
        .pointerInput(totalCount, itemIndexOffset, usableRangePx) {
          detectVerticalDragGestures(
            onDragStart = { offset ->
              isDragging = true
              lastTickIndex = -1
              jumpToY(offset.y)
            },
            onVerticalDrag = { change, _ ->
              change.consume()
              jumpToY(change.position.y)
            },
            onDragEnd = { isDragging = false },
            onDragCancel = { isDragging = false },
          )
        },
      contentAlignment = Alignment.TopEnd,
    ) {
      // 极细轨道线
      Box(
        modifier = Modifier
          .padding(end = 5.dp, top = 6.dp, bottom = 6.dp)
          .width(2.dp)
          .fillMaxHeight()
          .clip(RoundedCornerShape(999.dp))
          .background(trackColor),
      )

      // 实体可拖拽滑块
      Box(
        modifier = Modifier
          .offset { IntOffset(0, thumbTopPx) }
          .padding(end = if (isDragging) 2.dp else 3.5.dp)
          .width(if (isDragging) 8.dp else 5.dp)
          .height(thumbHeightDp)
          .clip(RoundedCornerShape(999.dp))
          .background(if (isDragging) thumbColor else thumbColor.copy(alpha = 0.62f)),
      )
    }

    // 拖拽时的左侧实时定位悬浮气泡
    AnimatedVisibility(
      visible = isDragging,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.TopEnd)
        .offset { IntOffset(-with(density) { 36.dp.roundToPx() }, (thumbTopPx - 4).coerceAtLeast(0)) },
    ) {
      Box(
        modifier = Modifier
          .widthIn(min = 96.dp, max = 210.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(bubbleBg)
          .border(0.75.dp, bubbleBorder, RoundedCornerShape(8.dp))
          .padding(horizontal = 10.dp, vertical = 6.dp),
      ) {
        Text(
          text = labelForIndex(activeChapterPos),
          style = ArchiveType.indexMeta,
          color = bubbleFg,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
