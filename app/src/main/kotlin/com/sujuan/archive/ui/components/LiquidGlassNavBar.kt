package com.sujuan.archive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 主底部导航 5 项：文库 · 影视 · 书架 · 本地 · 我的（≤5 项符合单手触达规范）
 */
enum class ArchiveTab(val label: String, val icon: ImageVector) {
  DISCOVER("文库", ArchiveIcons.Discover),
  VIDEO("影视", ArchiveIcons.FilmReel),
  BOOKSHELF("书架", ArchiveIcons.Bookshelf),
  LOCAL("本地", ArchiveIcons.LocalFolder),
  PROFILE("我的", ArchiveIcons.ProfileCard),
}

/**
 * 悬浮底部菜单栏 —— 液态半透明玻璃滑动胶囊版。
 *
 * 物理与光学细节：
 * 1. **半透明玻璃胶囊底**：多层光学渐变 + 随位置滑动的微弱折射高光带 + 柔和底投影，纯黑白中性玻璃无霓虹污染。
 * 2. **移动中沿移动方向拉长 + 到位弹性回弹**：
 *    采用**双边非对称阻尼弹簧**（`leftEdge` 与 `rightEdge` 独立物理积分）：
 *    - 向右切换时，右前缘弹簧更紧（刚度 `520`）率先冲向目标，左后缘较柔（刚度 `265`）顺势拖拽，自然沿向右方向拉长（同时垂直高度微压扁至 `0.90×` 保持液态体积守恒）；
 *    - 向左切换时，左前缘率先冲出，右后缘追随；
 *    - 抵达目标位时，前缘微过冲回弹、后缘追上形成轻微水平压缩（`~0.94×`）与纵向上挺（`~1.035×`），随后平滑回稳。
 * 3. **边缘一圈细高光**：
 *    360° 环绕细高光描边（`SweepGradient` + 顶部主反光弧 + 底部二次折射反光 + 极细外轮廓线保障暖白纸底清晰辨识度）。
 * 4. **支持点按与手指横向拖滑选 tab**。
 *
 * @param previewStretchBias 仅用于 Compose Preview 静态展示移动中胶囊拉长效果（`0f` 为静止，正数向右拉长，负数向左拉长）。
 */
@Composable
fun LiquidGlassNavBar(
  selectedTab: ArchiveTab,
  onSelectTab: (ArchiveTab) -> Unit,
  modifier: Modifier = Modifier,
  /** 与主页面 HorizontalPager 实时双向联动的连续浮点页码（null 时纯按 selectedTab 弹簧驱动） */
  pagerPosition: Float? = null,
  /** 用户在底栏横向拖滑时通知主页面实时响应，避免拖动结束前界面静止 */
  onScrubTab: ((ArchiveTab) -> Unit)? = null,
  previewStretchBias: Float = 0f,
) {
  val tabs = ArchiveTab.entries
  val tabCount = tabs.size
  val colors = ArchiveTheme.colors
  val isDark = colors.isDark
  val density = LocalDensity.current
  val haptics = LocalHapticFeedback.current

  val selectedIdx = selectedTab.ordinal
  val latestSelectedIdx by rememberUpdatedState(selectedIdx)
  val latestOnSelectTab by rememberUpdatedState(onSelectTab)
  val latestOnScrubTab by rememberUpdatedState(onScrubTab ?: onSelectTab)

  val targetLeft = selectedIdx.toFloat()
  val targetRight = (selectedIdx + 1).toFloat()

  // 双边弹簧状态（单位：Tab 槽位索引，静止时 [i, i + 1]）
  var leftPos by remember { mutableFloatStateOf(targetLeft + if (previewStretchBias < 0f) previewStretchBias * 0.48f else 0f) }
  var leftVel by remember { mutableFloatStateOf(0f) }
  var rightPos by remember { mutableFloatStateOf(targetRight + if (previewStretchBias > 0f) previewStretchBias * 0.48f else 0f) }
  var rightVel by remember { mutableFloatStateOf(0f) }

  // 拖拽态
  var isDragging by remember { mutableStateOf(false) }
  var dragCenter by remember { mutableFloatStateOf(selectedIdx + 0.5f) }
  var dragVelocitySlot by remember { mutableFloatStateOf(0f) }

  // 跟踪主页面 HorizontalPager 滑动状态，仅在滑动或弹簧未静止时运行 120fps 积分（静止零 CPU）
  val latestPagerPos by rememberUpdatedState(pagerPosition)
  var lastPagerPos by remember { mutableFloatStateOf(pagerPosition ?: selectedIdx.toFloat()) }
  val isPagerDragging = pagerPosition != null && abs(pagerPosition - selectedIdx.toFloat()) > 0.003f

  // 实时 120fps 弹簧物理循环（在拖拽、页面滑动或弹簧未静止期间运行，静止后零 CPU 消耗）
  LaunchedEffect(selectedIdx, isDragging, isPagerDragging, previewStretchBias) {
    if (previewStretchBias != 0f) {
      val base = selectedIdx.toFloat()
      if (previewStretchBias > 0f) {
        leftPos = base + previewStretchBias * 0.16f
        rightPos = base + 1f + previewStretchBias * 0.62f
      } else {
        leftPos = base + previewStretchBias * 0.62f
        rightPos = base + 1f + previewStretchBias * 0.16f
      }
      return@LaunchedEffect
    }

    var lastNanos = 0L
    while (true) {
      val frameNanos = withFrameNanos { it }
      if (lastNanos == 0L) {
        lastNanos = frameNanos
        continue
      }
      val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
      lastNanos = frameNanos

      val curPager = latestPagerPos
      val pagerOffsetActive = !isDragging && curPager != null && abs(curPager - curPager.roundToInt()) > 0.003f

      val goalL: Float
      val goalR: Float
      val kL: Float
      val cL: Float
      val kR: Float
      val cR: Float

      if (isDragging) {
        val stretch = (dragVelocitySlot * 0.062f).coerceIn(-0.46f, 0.46f)
        val half = 0.5f
        goalL = (dragCenter - half + min(0f, stretch)).coerceIn(-0.10f, tabCount - 0.85f)
        goalR = (dragCenter + half + max(0f, stretch)).coerceIn(0.85f, tabCount + 0.10f)
        kL = 620f; cL = 31f
        kR = 620f; cR = 31f
        dragVelocitySlot *= 0.82f
      } else if (pagerOffsetActive) {
        val pVel = ((curPager - lastPagerPos) / dt).coerceIn(-10f, 10f)
        lastPagerPos = curPager
        val stretch = (pVel * 0.048f).coerceIn(-0.38f, 0.38f)
        goalL = (curPager + min(0f, stretch)).coerceIn(-0.08f, tabCount - 0.88f)
        goalR = (curPager + 1f + max(0f, stretch)).coerceIn(0.88f, tabCount + 0.08f)
        kL = 680f; cL = 33f
        kR = 680f; cR = 33f
      } else {
        if (curPager != null) lastPagerPos = curPager
        val activeIdx = latestSelectedIdx
        goalL = activeIdx.toFloat()
        goalR = (activeIdx + 1).toFloat()
        val currentCenter = (leftPos + rightPos) * 0.5f
        val targetCenter = activeIdx + 0.5f
        val movingRight = targetCenter > currentCenter + 0.02f
        val movingLeft = targetCenter < currentCenter - 0.02f

        // 非对称刚度 + 欠阻尼系数：前缘快攻过冲，后缘液态拉长追随，到位产生弹性回弹
        when {
          movingRight -> {
            kR = 520f; cR = 23f // 右前缘：更快、带弹性过冲
            kL = 235f; cL = 18.5f // 左后缘：稍慢形成沿移动方向拉长
          }
          movingLeft -> {
            kL = 520f; cL = 23f // 左前缘：更快、带弹性过冲
            kR = 235f; cR = 18.5f // 右后缘：稍慢形成沿移动方向拉长
          }
          else -> {
            kL = 430f; cL = 21.5f
            kR = 430f; cR = 21.5f
          }
        }
      }

      val subDt = dt * 0.5f
      repeat(2) {
        val accL = kL * (goalL - leftPos) - cL * leftVel
        val accR = kR * (goalR - rightPos) - cR * rightVel
        leftVel += accL * subDt
        rightVel += accR * subDt
        leftPos += leftVel * subDt
        rightPos += rightVel * subDt

        val w = rightPos - leftPos
        if (w < 0.88f) {
          val mid = (leftPos + rightPos) * 0.5f
          leftPos = mid - 0.44f
          rightPos = mid + 0.44f
        } else if (w > 1.56f) {
          val mid = (leftPos + rightPos) * 0.5f
          leftPos = mid - 0.78f
          rightPos = mid + 0.78f
        }
      }

      val settled = !isDragging &&
        !pagerOffsetActive &&
        abs(leftPos - goalL) < 0.0008f &&
        abs(rightPos - goalR) < 0.0008f &&
        abs(leftVel) < 0.004f &&
        abs(rightVel) < 0.004f
      if (settled) {
        leftPos = goalL
        rightPos = goalR
        leftVel = 0f
        rightVel = 0f
        break
      }
    }
  }

  val dockShape = RoundedCornerShape(ArchiveRadius.dockOuter)
  val outerShadowColor = if (isDark) Color(0x99000000) else Color(0x28171715)

  BoxWithConstraints(
    modifier = modifier
      .width(340.dp)
      .height(64.dp)
      .shadow(
        elevation = if (isDark) 20.dp else 14.dp,
        shape = dockShape,
        ambientColor = outerShadowColor,
        spotColor = outerShadowColor,
        clip = false,
      ),
  ) {
    val dockPaddingPx = with(density) { ArchiveRadius.dockPadding.toPx() }
    val dockWidthPx = with(density) { maxWidth.toPx() }
    val innerWidthPx = (dockWidthPx - dockPaddingPx * 2f).coerceAtLeast(1f)
    val slotWidthPx = innerWidthPx / tabCount

    // 1. 悬浮外底托 + 液态玻璃滑动胶囊（全在 Canvas 中绘制，支持亚像素高光与 360° 细高光边）
    Canvas(modifier = Modifier.fillMaxSize()) {
      val outerR = size.height * 0.5f

      // 外底托：随当前主题底纸自适应染色的半透明磨砂玻璃底（略收深一阶衬托上层玻璃胶囊与 360° 细高光）
      val dockFillBrush = if (isDark) {
        Brush.verticalGradient(
          colors = listOf(
            colors.surfaceRaised.copy(alpha = 0.91f),
            colors.surface.copy(alpha = 0.88f),
            colors.surfaceSubtle.copy(alpha = 0.90f),
          ),
        )
      } else {
        Brush.verticalGradient(
          colors = listOf(
            colors.surfaceSubtle.copy(alpha = 0.92f),
            colors.backgroundEdge.copy(alpha = 0.89f),
            colors.surfaceRaised.copy(alpha = 0.91f),
          ),
        )
      }
      drawRoundRect(
        brush = dockFillBrush,
        cornerRadius = CornerRadius(outerR, outerR),
      )

      // 外底托微弱内部顶光与细描边
      val dockRimBrush = if (isDark) {
        Brush.linearGradient(
          colors = listOf(
            Color(0x36FFFFFF),
            Color(0x14FFFFFF),
            Color(0x22FFFFFF),
          ),
          start = Offset(0f, 0f),
          end = Offset(size.width * 0.2f, size.height),
        )
      } else {
        Brush.linearGradient(
          colors = listOf(
            Color(0xE6FFFFFF),
            Color(0x55FFFFFF),
            Color(0x1A171715),
          ),
          start = Offset(0f, 0f),
          end = Offset(size.width * 0.15f, size.height),
        )
      }
      drawRoundRect(
        brush = dockRimBrush,
        cornerRadius = CornerRadius(outerR, outerR),
        style = Stroke(width = 1.dp.toPx()),
      )

      // ===== 2. 液态半透明玻璃胶囊 =====
      val rawL = dockPaddingPx + leftPos * slotWidthPx
      val rawR = dockPaddingPx + rightPos * slotWidthPx
      val clampedL = rawL.coerceIn(dockPaddingPx * 0.45f, size.width - dockPaddingPx - slotWidthPx * 0.72f)
      val clampedR = rawR.coerceIn(dockPaddingPx + slotWidthPx * 0.72f, size.width - dockPaddingPx * 0.45f)
      val capW = (clampedR - clampedL).coerceAtLeast(slotWidthPx * 0.72f)

      // 体积守恒：水平拉长时纵向轻压扁，水平回弹微压缩时纵向上挺
      val stretchRatio = capW / slotWidthPx
      val heightScale = (1f / (1f + (stretchRatio - 1f) * 0.34f)).coerceIn(0.86f, 1.045f)
      val baseCapH = size.height - dockPaddingPx * 2f
      val capH = baseCapH * heightScale
      val capTop = (size.height - capH) * 0.5f
      val capRadius = capH * 0.5f
      val capTopLeft = Offset(clampedL, capTop)
      val capSize = Size(capW, capH)

      // 2a. 胶囊下方柔和接触阴影（增强浮起玻璃体块感）
      drawRoundRect(
        color = if (isDark) Color(0x55000000) else Color(0x18171715),
        topLeft = Offset(clampedL + 0.5.dp.toPx(), capTop + 2.2.dp.toPx()),
        size = capSize,
        cornerRadius = CornerRadius(capRadius, capRadius),
      )

      // 2b. 半透明光学玻璃主体填充（随滑动位置微移倾斜反光）
      val progressNorm = ((clampedL + capW * 0.5f) / size.width).coerceIn(0f, 1f)
      val sheenShift = (progressNorm - 0.5f) * capW * 0.55f
      val glassBodyBrush = if (isDark) {
        Brush.verticalGradient(
          colorStops = arrayOf(
            0.0f to Color(0x3DFFFFFF),
            0.42f to Color(0x16FFFFFF),
            0.78f to Color(0x12FFFFFF),
            1.0f to Color(0x2AFFFFFF),
          ),
          startY = capTop,
          endY = capTop + capH,
        )
      } else {
        Brush.verticalGradient(
          colorStops = arrayOf(
            0.0f to Color(0xD8FFFFFF),
            0.46f to Color(0x66FFFFFF),
            0.80f to Color(0x45E2E2DA),
            1.0f to Color(0xB8FFFFFF),
          ),
          startY = capTop,
          endY = capTop + capH,
        )
      }
      drawRoundRect(
        brush = glassBodyBrush,
        topLeft = capTopLeft,
        size = capSize,
        cornerRadius = CornerRadius(capRadius, capRadius),
      )

      // 2c. 随胶囊移动折射滑过的斜向微光带
      val specularBand = Brush.linearGradient(
        colors = listOf(
          Color.Transparent,
          Color.White.copy(alpha = if (isDark) 0.14f else 0.42f),
          Color.Transparent,
        ),
        start = Offset(clampedL + sheenShift, capTop),
        end = Offset(clampedL + capW * 0.72f + sheenShift, capTop + capH),
      )
      drawRoundRect(
        brush = specularBand,
        topLeft = capTopLeft,
        size = capSize,
        cornerRadius = CornerRadius(capRadius, capRadius),
      )

      // 2d. 极细外轮廓暗线（让浅色纸底上的透明玻璃边缘依旧锐利清晰）
      drawRoundRect(
        color = if (isDark) Color(0x52000000) else Color(0x1E171715),
        topLeft = Offset(clampedL - 0.35.dp.toPx(), capTop - 0.35.dp.toPx()),
        size = Size(capW + 0.7.dp.toPx(), capH + 0.7.dp.toPx()),
        cornerRadius = CornerRadius(capRadius + 0.35.dp.toPx(), capRadius + 0.35.dp.toPx()),
        style = Stroke(width = 0.75.dp.toPx()),
      )

      // 2e. ★ 胶囊边缘一圈 360° 精细高光描边（顶部主光弧 + 侧缘折射过渡 + 底部二次反光）
      val center = Offset(clampedL + capW * 0.5f, capTop + capH * 0.5f)
      val rimHighlightBrush = if (isDark) {
        Brush.sweepGradient(
          colorStops = arrayOf(
            0.00f to Color(0x38FFFFFF),
            0.18f to Color(0x66FFFFFF),
            0.34f to Color(0x26FFFFFF),
            0.50f to Color(0x45FFFFFF),
            0.68f to Color(0xB8FFFFFF),
            0.84f to Color(0x88FFFFFF),
            1.00f to Color(0x38FFFFFF),
          ),
          center = center,
        )
      } else {
        Brush.sweepGradient(
          colorStops = arrayOf(
            0.00f to Color(0x96FFFFFF),
            0.16f to Color(0xE8FFFFFF),
            0.32f to Color(0x6CFFFFFF),
            0.50f to Color(0xAAFFFFFF),
            0.66f to Color(0xFFFFFFFF),
            0.84f to Color(0xF5FFFFFF),
            1.00f to Color(0x96FFFFFF),
          ),
          center = center,
        )
      }
      val rimStrokePx = 1.35.dp.toPx()
      drawRoundRect(
        brush = rimHighlightBrush,
        topLeft = Offset(clampedL + rimStrokePx * 0.35f, capTop + rimStrokePx * 0.35f),
        size = Size(capW - rimStrokePx * 0.7f, capH - rimStrokePx * 0.7f),
        cornerRadius = CornerRadius(capRadius - rimStrokePx * 0.35f, capRadius - rimStrokePx * 0.35f),
        style = Stroke(width = rimStrokePx),
      )

      // 2f. 内侧顶部极细玻璃倒角高光线
      val inset = 1.6.dp.toPx()
      val innerTopGlint = Brush.verticalGradient(
        colors = listOf(
          Color.White.copy(alpha = if (isDark) 0.30f else 0.78f),
          Color.Transparent,
        ),
        startY = capTop + inset,
        endY = capTop + capH * 0.44f,
      )
      drawRoundRect(
        brush = innerTopGlint,
        topLeft = Offset(clampedL + inset, capTop + inset),
        size = Size(capW - inset * 2f, capH - inset * 2f),
        cornerRadius = CornerRadius((capRadius - inset).coerceAtLeast(2f), (capRadius - inset).coerceAtLeast(2f)),
        style = Stroke(width = 0.7.dp.toPx()),
      )
    }

    // 3. 交互层（彻底修复闭包捕获旧 selectedIdx 导致拖滑界面不切换的 Bug + 轻触反馈）
    var lastDragReportedIdx by remember { mutableIntStateOf(-1) }
    Row(
      modifier = Modifier
        .fillMaxSize()
        .padding(ArchiveRadius.dockPadding)
        .pointerInput(tabCount, slotWidthPx) {
          detectTapGestures { offset ->
            val idx = (offset.x / slotWidthPx).toInt().coerceIn(0, tabCount - 1)
            if (idx != latestSelectedIdx) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            latestOnSelectTab(tabs[idx])
          }
        }
        .pointerInput(tabCount, slotWidthPx) {
          detectHorizontalDragGestures(
            onDragStart = { startOffset ->
              isDragging = true
              dragCenter = (startOffset.x / slotWidthPx).coerceIn(0.45f, tabCount - 0.45f)
              dragVelocitySlot = 0f
              val startIdx = (dragCenter - 0.5f).roundToInt().coerceIn(0, tabCount - 1)
              lastDragReportedIdx = latestSelectedIdx
              if (startIdx != lastDragReportedIdx) {
                lastDragReportedIdx = startIdx
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                latestOnScrubTab(tabs[startIdx])
              }
            },
            onHorizontalDrag = { change, dragAmount ->
              change.consume()
              val deltaSlot = dragAmount / slotWidthPx
              dragCenter = (dragCenter + deltaSlot).coerceIn(0.38f, tabCount - 0.38f)
              dragVelocitySlot = dragVelocitySlot * 0.52f + deltaSlot * 17f
              val hoverIdx = (dragCenter - 0.5f).roundToInt().coerceIn(0, tabCount - 1)
              if (hoverIdx != lastDragReportedIdx) {
                lastDragReportedIdx = hoverIdx
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                latestOnScrubTab(tabs[hoverIdx])
              }
            },
            onDragEnd = {
              val targetIdx = (dragCenter - 0.5f).roundToInt().coerceIn(0, tabCount - 1)
              isDragging = false
              lastDragReportedIdx = targetIdx
              latestOnSelectTab(tabs[targetIdx])
            },
            onDragCancel = {
              isDragging = false
            },
          )
        },
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val capsuleCenter = (leftPos + rightPos) * 0.5f
      tabs.forEachIndexed { idx, tab ->
        val dist = abs((idx + 0.5f) - capsuleCenter)
        // 图标与文字随玻璃胶囊滑过平滑变深、轻微放大 3%
        val focus = (1f - dist * 1.15f).coerceIn(0f, 1f)
        val tint = lerp(colors.inkMuted, colors.inkPrimary, focus)
        val itemScale = 1f + 0.03f * focus

        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .semantics {
              contentDescription = tab.label
              role = Role.Tab
              selected = idx == selectedIdx
            }
            .graphicsLayer {
              scaleX = itemScale
              scaleY = itemScale
            },
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = tab.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(19.dp),
          )
          Spacer(modifier = Modifier.height(3.dp))
          Text(
            text = tab.label,
            style = ArchiveType.navLabel,
            color = tint,
          )
        }
      }
    }
  }
}
