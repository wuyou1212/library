package com.sujuan.archive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sujuan.archive.ui.theme.ArchiveTheme

/**
 * 复刻参考视频的日系档案室底纸背景：
 * - 统一暖白宣纸 / 夜间深炭单色底
 * - 极细 60dp 建筑方格线（带极微十字交点刻度）
 * - 顶部与底部柔和同色纸面过渡，避免发灰发浊
 */
@Composable
fun ArchiveGridBackground(
  showGrid: Boolean = true,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = modifier
      .fillMaxSize()
      .background(colors.background),
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      // 顶部极轻纸面影调（复刻视频顶栏上方柔和暖灰过渡）
      val topBandHeight = 160.dp.toPx().coerceAtMost(size.height * 0.24f)
      drawRect(
        brush = Brush.verticalGradient(
          colors = listOf(colors.backgroundEdge.copy(alpha = 0.72f), Color.Transparent),
          startY = 0f,
          endY = topBandHeight,
        ),
        size = size.copy(height = topBandHeight),
      )

      if (showGrid) {
        val cell = 60.dp.toPx()
        val stroke = 0.75.dp.toPx()
        var x = cell * 0.5f
        while (x < size.width) {
          drawLine(
            color = colors.gridLine,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = stroke,
          )
          x += cell
        }
        var y = 104.dp.toPx()
        while (y < size.height) {
          drawLine(
            color = colors.gridLine,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = stroke,
          )
          y += cell
        }
      }

      // 底部极轻影调，衬托悬浮液态玻璃底栏
      val bottomBandHeight = 156.dp.toPx().coerceAtMost(size.height * 0.24f)
      drawRect(
        brush = Brush.verticalGradient(
          colors = listOf(Color.Transparent, colors.backgroundEdge.copy(alpha = 0.78f)),
          startY = size.height - bottomBandHeight,
          endY = size.height,
        ),
        topLeft = Offset(0f, size.height - bottomBandHeight),
        size = size.copy(height = bottomBandHeight),
      )
    }
    content()
  }
}
