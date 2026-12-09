package com.sujuan.archive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 发现页品牌顶栏：极简平面立书徽标 + 「素卷文库」 + Sentence case 副标 + 右侧圆按钮
 */
@Composable
fun DiscoverBrandHeader(
  onSearchClick: () -> Unit,
  onSourceClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BrandSlipcaseMark(modifier = Modifier.size(36.dp))
    Spacer(modifier = Modifier.width(ArchiveSpacing.sm))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = "文库",
        style = ArchiveType.brandTitle,
        color = colors.inkPrimary,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = "图书馆 · 在线书源与馆藏",
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
      )
    }
    CircleIconAction(
      icon = com.sujuan.archive.ui.theme.ArchiveIcons.GlobeSource,
      contentDescription = "书源管理",
      onClick = onSourceClick,
    )
    Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
    CircleIconAction(
      icon = com.sujuan.archive.ui.theme.ArchiveIcons.Search,
      contentDescription = "全网搜索",
      onClick = onSearchClick,
    )
  }
}

/**
 * 标准分页顶栏（复刻视频「书架」「本地」「我的」顶栏布局）
 */
@Composable
fun ArchivePageHeader(
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  actions: @Composable RowScope.() -> Unit = {},
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = ArchiveType.pageTitle,
        color = colors.inkPrimary,
      )
      if (subtitle.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = subtitle,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
      }
    }
    Row(
      horizontalArrangement = Arrangement.spacedBy(ArchiveSpacing.xs),
      verticalAlignment = Alignment.CenterVertically,
      content = actions,
    )
  }
}

/**
 * 招牌细节（Signature）：
 * Sentence case 索引标签 + 贯穿细横线 + 右端 4×4 实心墨点方块 ■，下方紧接分区标题。
 */
@Composable
fun ArchiveSectionHeader(
  indexLabel: String,
  title: String,
  modifier: Modifier = Modifier,
  trailing: (@Composable () -> Unit)? = null,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal),
  ) {
    if (indexLabel.isNotBlank()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = indexLabel,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Spacer(modifier = Modifier.width(ArchiveSpacing.sm))
        Box(
          modifier = Modifier
            .weight(1f)
            .height(0.8.dp)
            .background(colors.hairline),
        )
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        // 招牌 4×4 实心方块收口
        Box(
          modifier = Modifier
            .size(4.dp)
            .background(colors.inkPrimary),
        )
      }
    }
    if (title.isNotEmpty()) {
      Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          style = ArchiveType.sectionTitle,
          color = colors.inkPrimary,
          modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
      }
    }
  }
}

/**
 * 圆形顶栏操作按钮（40×40dp 触控舒适尺寸，克制浅灰底 + 极细边框）
 */
@Composable
fun CircleIconAction(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = modifier
      .size(40.dp)
      .clip(CircleShape)
      .background(colors.surfaceRaised.copy(alpha = 0.86f))
      .border(0.75.dp, colors.hairline, CircleShape)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        role = Role.Button,
        onClick = onClick,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = colors.inkPrimary,
      modifier = Modifier.size(18.dp),
    )
  }
}

/**
 * 极简平面立式书盒品牌标志（纯炭墨实心圆角方块 + 暖白立体书盒线框，无渐变无光晕）
 */
@Composable
fun BrandSlipcaseMark(modifier: Modifier = Modifier) {
  val colors = ArchiveTheme.colors
  val tileBg = colors.primaryButtonBg
  val glyphFg = colors.primaryButtonFg
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(8.dp))
      .background(tileBg),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.size(22.dp)) {
      val w = size.width
      val h = size.height
      // 书脊
      val spine = Path().apply {
        moveTo(w * 0.14f, h * 0.24f)
        lineTo(w * 0.34f, h * 0.30f)
        lineTo(w * 0.34f, h * 0.88f)
        lineTo(w * 0.14f, h * 0.82f)
        close()
      }
      drawPath(spine, color = glyphFg, style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round))
      // 封面
      val cover = Path().apply {
        moveTo(w * 0.34f, h * 0.30f)
        lineTo(w * 0.86f, h * 0.14f)
        lineTo(w * 0.86f, h * 0.72f)
        lineTo(w * 0.34f, h * 0.88f)
        close()
      }
      drawPath(cover, color = glyphFg)
      // 封面内嵌窗格
      val inset = Path().apply {
        moveTo(w * 0.45f, h * 0.37f)
        lineTo(w * 0.75f, h * 0.27f)
        lineTo(w * 0.75f, h * 0.62f)
        lineTo(w * 0.45f, h * 0.72f)
        close()
      }
      drawPath(inset, color = tileBg)
      // 顶部斜边
      val topEdge = Path().apply {
        moveTo(w * 0.14f, h * 0.24f)
        lineTo(w * 0.66f, h * 0.08f)
        lineTo(w * 0.86f, h * 0.14f)
      }
      drawPath(topEdge, color = glyphFg, style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round))
      // 书脊圆孔
      drawCircle(color = glyphFg, radius = 1.dp.toPx(), center = Offset(w * 0.24f, h * 0.74f))
    }
  }
}
