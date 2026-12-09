package com.sujuan.archive.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchivePalette
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 命中测试用：记录每本已绘制书盒的屏幕包围区域（按从后到前绘制顺序存储，命中时倒序检测）。
 */
private data class RenderedBookHit(
  val virtualSlot: Int,
  val bookIndex: Int,
  val isPrimary: Boolean,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
)

/**
 * 高精度复刻参考视频的 3D 等轴测立体书架（Reading Archive 风格）。
 *
 * 视觉与交互特点：
 * - 三面立式硬壳纸板书套：左竖排书脊（编号 `01` + 竖排中文/横转英文书名 + 底部招牌小圆孔 `○`）、
 *   顶部斜切纸页厚度面（含细微装帧页纹）、右侧向上倾斜 `~16°` 正面（`NO.001` + 圆角内嵌彩色封面 + 底部 `NV-/CM-` 编号）。
 * - 选中卷平滑向上浮出，相邻书盒按平滑权重向两侧让开，完整展示整幅插画封面，杜绝底边穿帮截断。
 * - 自动适配三种自然馆藏态：
 *   1) 单册居中展示（复刻视频 `书架 1 本`）
 *   2) 2–4 册错落立架（复刻视频 `本地 2 本`）
 *   3) 5+ 册全幅循环陈列（复刻视频 `发现` 连续书墙）
 * - 支持横向拖拽滑动、惯性切卷、直接点击任意书脊抽出、再次点击已浮出封面直达详情。
 */
@Composable
fun IsometricBookshelf3D(
  books: List<BookItem>,
  selectedIndex: Int,
  onSelectIndex: (Int) -> Unit,
  onOpenBook: (BookItem) -> Unit,
  modifier: Modifier = Modifier,
  height: Dp = 352.dp,
  emptyTitle: String = "暂无馆藏书籍",
  emptyHint: String = "可通过全网搜索或导入本地文件添加",
) {
  val colors = ArchiveTheme.colors
  val context = LocalContext.current
  val isPreview = LocalInspectionMode.current
  val haptics = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()

  if (books.isEmpty()) {
    Box(
      modifier = modifier
        .fillMaxWidth()
        .height(height)
        .padding(horizontal = ArchiveSpacing.pageHorizontal),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
          .clip(RoundedCornerShape(14.dp))
          .background(colors.surface.copy(alpha = 0.72f))
          .border(0.75.dp, colors.hairline, RoundedCornerShape(14.dp))
          .padding(horizontal = 28.dp, vertical = 24.dp),
      ) {
        Text(text = emptyTitle, style = ArchiveType.cardTitle, color = colors.inkPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = emptyHint, style = ArchiveType.caption, color = colors.inkMuted)
      }
    }
    return
  }

  val count = books.size
  val safeSelected = selectedIndex.coerceIn(0, count - 1)
  val loopMode = count >= 5

  // 连续滚动位置（在 loopMode 下允许跨越 0/count 边界实现无缝循环）
  val scrollPos = remember(books.map { it.id }) { Animatable(safeSelected.toFloat()) }
  var bitmapRevision by remember { mutableIntStateOf(0) }
  // 使用普通 ArrayList 避免在 Canvas draw 阶段写入 Compose SnapshotStateList 导致额外重绘/异常
  val hitTargets = remember { ArrayList<RenderedBookHit>(16) }

  // 异步预加载网络封面到内存 Bitmap 缓存（复用 Coil 全局单例 ImageLoader，避免切源泄漏内存）
  if (!isPreview) {
    LaunchedEffect(books.map { it.coverUrl }) {
      val loader = coil.Coil.imageLoader(context)
      books.forEach { book ->
        val url = book.coverUrl ?: return@forEach
        if (LocalBitmapCache.getRemoteBitmap(url) != null) return@forEach
        launch(Dispatchers.IO) {
          val safeReferer = BookSourceEngine.sanitizeReferer(book.coverReferer)
          val req = ImageRequest.Builder(context)
            .data(url.substringBefore(",{").trim())
            .size(480, 720)
            .allowHardware(false)
            .addHeader("User-Agent", BookSourceEngine.DEFAULT_USER_AGENT)
            .apply { if (safeReferer != null) runCatching { addHeader("Referer", safeReferer) } }
            .build()
          val res = runCatching { loader.execute(req) }.getOrNull()
          val bmp = ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
          if (bmp != null) {
            LocalBitmapCache.putRemoteBitmap(url, bmp)
            withContext(Dispatchers.Main) { bitmapRevision++ }
          }
        }
      }
    }
  }

  // 外部通过 < / > 按钮切换 selectedIndex 时，沿最短路径平滑弹簧滚动
  LaunchedEffect(safeSelected, count) {
    val current = scrollPos.value
    val target = if (loopMode) {
      val currentMod = positiveMod(current.roundToInt(), count)
      var delta = safeSelected - currentMod
      if (delta > count / 2) delta -= count
      if (delta < -count / 2) delta += count
      current.roundToInt() + delta.toFloat()
    } else {
      safeSelected.toFloat()
    }
    if (abs(current - target) > 0.002f) {
      scrollPos.animateTo(
        targetValue = target,
        animationSpec = spring(
          dampingRatio = 0.80f,
          stiffness = Spring.StiffnessMediumLow,
        ),
      )
    }
  }

  // 复用 Paint 对象减少每帧分配
  val paints = remember { Book3DPaints() }
  val latestOnSelectIndex by rememberUpdatedState(onSelectIndex)
  val latestOnOpenBook by rememberUpdatedState(onOpenBook)
  val latestBooks by rememberUpdatedState(books)
  val latestSafeSelected by rememberUpdatedState(safeSelected)

  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(height)
      .clipToBounds()
      .pointerInput(count, loopMode) {
        val velocityTracker = VelocityTracker()
        var lastTickSlot = scrollPos.value.roundToInt()
        detectHorizontalDragGestures(
          onDragStart = {
            velocityTracker.resetTracking()
            lastTickSlot = scrollPos.value.roundToInt()
            scope.launch { scrollPos.stop() }
          },
          onHorizontalDrag = { change, dragAmount ->
            change.consume()
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            val stepPx = if (count <= 2) 120.dp.toPx() else 46.dp.toPx()
            val next = scrollPos.value - dragAmount / stepPx
            val clamped = if (loopMode) next else next.coerceIn(-0.32f, (count - 1) + 0.32f)
            val nearest = clamped.roundToInt()
            if (nearest != lastTickSlot) {
              lastTickSlot = nearest
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              val liveIdx = positiveMod(nearest, count)
              latestOnSelectIndex(liveIdx)
            }
            scope.launch { scrollPos.snapTo(clamped) }
          },
          onDragEnd = {
            // 对标参考视频 2：根据甩动速度做多册惯性滑行，再以丝滑阻尼弹簧落位居中
            val vx = velocityTracker.calculateVelocity().x
            val inertiaSlots = when {
              abs(vx) < 260f -> 0f
              else -> (-vx / 480f).coerceIn(-5.5f, 5.5f)
            }
            val rawTarget = (scrollPos.value + inertiaSlots).roundToInt()
            val finalVirtual = if (loopMode) rawTarget else rawTarget.coerceIn(0, count - 1)
            val realIdx = positiveMod(finalVirtual, count)
            latestOnSelectIndex(realIdx)
            scope.launch {
              scrollPos.animateTo(
                targetValue = finalVirtual.toFloat(),
                animationSpec = spring(
                  dampingRatio = 0.84f,
                  stiffness = if (abs(inertiaSlots) > 1.5f) 185f else Spring.StiffnessMediumLow,
                ),
              )
            }
          },
          onDragCancel = {
            val finalVirtual = if (loopMode) scrollPos.value.roundToInt()
            else scrollPos.value.roundToInt().coerceIn(0, count - 1)
            latestOnSelectIndex(positiveMod(finalVirtual, count))
            scope.launch {
              scrollPos.animateTo(
                targetValue = finalVirtual.toFloat(),
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
              )
            }
          },
        )
      }
      .pointerInput(count) {
        detectTapGestures { offset: Offset ->
          // 倒序命中（优先最前景绘制的浮出书籍）
          val hit = hitTargets.asReversed().firstOrNull { r ->
            offset.x in r.left..r.right && offset.y in r.top..r.bottom
          } ?: return@detectTapGestures

          if (hit.isPrimary && hit.bookIndex == latestSafeSelected) {
            latestBooks.getOrNull(hit.bookIndex)?.let { latestOnOpenBook(it) }
          } else {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestOnSelectIndex(hit.bookIndex)
            scope.launch {
              scrollPos.animateTo(
                targetValue = hit.virtualSlot.toFloat(),
                animationSpec = spring(
                  dampingRatio = 0.82f,
                  stiffness = Spring.StiffnessMediumLow,
                ),
              )
            }
          }
        }
      },
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      // 触发网络图片加载完成后的重绘
      @Suppress("UNUSED_VARIABLE")
      val rev = bitmapRevision
      hitTargets.clear()

      val pos = scrollPos.value
      val canvasW = size.width
      val canvasH = size.height

      // 参考视频 2 黄金比例：修长精致文库本（瘦书脊 + 高挑封面 + 充足彩色封面切片露出）
      val scale = when (count) {
        1 -> 1.08f
        2 -> 1.03f
        else -> 1.0f
      }
      val spineW = (20.5f * scale).dp.toPx()
      val coverW = (96f * scale).dp.toPx()
      val bookH = (226f * scale).dp.toPx()
      val spineDrop = (4.0f * scale).dp.toPx()
      val coverRise = (38f * scale).dp.toPx()
      val maxLift = (60f * scale).dp.toPx()

      val baseBottomY = canvasH * 0.91f
      val baseTopY = baseBottomY - bookH

      // 构造更丰富的左右书墙槽位（参考视频 2：一屏展现 11–13 册丰富封面切片）
      val baseCenterSlot = floor(pos + 0.5f).toInt()
      val slots: List<Int> = when {
        loopMode -> ((baseCenterSlot - 7)..(baseCenterSlot + 7)).toList()
        else -> (0 until count).toList()
      }

      // 连续平滑浮出权重 0f..1f（高次余弦窗让抽出与归位更利落，无底部穿帮）
      fun activeWeight(slot: Int): Float {
        val d = abs(slot - pos)
        if (d >= 1.05f) return 0f
        val t = (1f - d / 1.05f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
      }

      // ★ 关键美学提升：compactStep 设为 38.5dp（大于 spineW 20.5dp），让每本非选中书都露出约 18dp 彩色封面切片与 NO.xxx，彻底告别白板多米诺！
      val compactStep = when (count) {
        2 -> spineW + coverW * 0.44f
        3, 4 -> spineW + coverW * 0.30f
        else -> 38.5.dp.toPx()
      }
      val expandedStep = spineW + coverW + 4.dp.toPx()

      // 计算各槽位相对于 pos 的 X 坐标，使当前选中书套（书脊+正面）视觉居中
      val xPositions = HashMap<Int, Float>(slots.size)
      if (count == 1) {
        val totalW = spineW + coverW
        xPositions[0] = (canvasW - totalW) * 0.5f
      } else if (count == 2) {
        val totalW = spineW + coverW
        val centerX = (canvasW - totalW) * 0.5f
        val shift = 30.dp.toPx()
        xPositions[0] = centerX - shift * 0.35f + (pos) * shift * 0.65f
        xPositions[1] = centerX + shift * 0.85f - (pos) * shift * 1.15f
      } else {
        val anchorIdx = slots.first()
        var acc = 0f
        val rawX = LinkedHashMap<Int, Float>(slots.size)
        rawX[anchorIdx] = 0f
        for (i in 1 until slots.size) {
          val prevSlot = slots[i - 1]
          val w = activeWeight(prevSlot)
          val step = compactStep + (expandedStep - compactStep) * w
          acc += step
          rawX[slots[i]] = acc
        }
        val floorSlot = floor(pos).toInt().coerceIn(slots.first(), slots.last())
        val ceilSlot = (floorSlot + 1).coerceIn(slots.first(), slots.last())
        val frac = (pos - floorSlot).coerceIn(0f, 1f)
        val anchorBookLeft = (rawX[floorSlot] ?: 0f) * (1f - frac) + (rawX[ceilSlot] ?: 0f) * frac
        val targetCenterLeft = (canvasW - (spineW + coverW)) * 0.49f
        val offsetX = targetCenterLeft - anchorBookLeft
        rawX.forEach { (slot, rx) -> xPositions[slot] = rx + offsetX }
      }

      // 柔和地面接触影（先画整体阴影层，深色主题自带高级聚光立体感）
      drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        paints.updateForPalette(colors, density)

        slots.forEach { slot ->
          val x = xPositions[slot] ?: return@forEach
          if (x + spineW + coverW < -40f || x > canvasW + 40f) return@forEach
          val w = activeWeight(slot)
          val alphaFactor = if (count == 1) 0.55f else (0.30f + 0.50f * w)
          val shadowPath = AndroidPath().apply {
            val sy = baseBottomY + spineDrop + 5.dp.toPx()
            val spread = (8f + 18f * w).dp.toPx()
            moveTo(x + 2f, baseBottomY + 2f)
            lineTo(x + spineW, sy)
            lineTo(x + spineW + coverW + spread, sy - coverRise * 0.72f + 10.dp.toPx())
            lineTo(x + coverW + spread * 0.6f, baseBottomY - coverRise * 0.72f + 6.dp.toPx())
            close()
          }
          paints.shadowPaint.alpha = (Color(colors.bookShadow.value).alpha * 255f * alphaFactor).toInt().coerceIn(8, 86)
          nc.drawPath(shadowPath, paints.shadowPaint)
        }

        // ★ 精准 Painter's algorithm（对齐视频 2）：
        // 先按从左到右绘制未浮出书墙，再按浮出权重从低到高绘制正在升降的焦点卷，彻底杜绝穿帮截断！
        val drawOrder = if (count <= 2) {
          slots.sortedBy { activeWeight(it) }
        } else {
          val grounded = slots.filter { activeWeight(it) <= 0.12f }
          val transitioning = slots.filter { activeWeight(it) > 0.12f }.sortedBy { activeWeight(it) }
          grounded + transitioning
        }

        drawOrder.forEach { slot ->
          val x = xPositions[slot] ?: return@forEach
          if (x + spineW + coverW < -52f || x > canvasW + 52f) return@forEach
          val bookIdx = positiveMod(slot, count)
          val book = books[bookIdx]
          val w = activeWeight(slot)

          val liftY = when (count) {
            1 -> maxLift * 0.58f
            2 -> w * maxLift * 1.10f - (1f - w) * 14.dp.toPx()
            else -> w * maxLift
          }
          val topY = baseTopY - liftY

          // 两侧远景书脊自然空气透视渐隐（与视频 2 边缘氛围一致）
          val edgeDist = abs((x + spineW * 0.5f) - canvasW * 0.5f) / (canvasW * 0.56f)
          val alpha = if (loopMode && edgeDist > 0.82f) {
            (1f - (edgeDist - 0.82f) * 2.2f).coerceIn(0.28f, 1f)
          } else 1f

          val bitmap = LocalBitmapCache.getDrawableBitmap(context, book.coverDrawableName)
            ?: LocalBitmapCache.getFileBitmap(book.coverFilePath)
            ?: LocalBitmapCache.getRemoteBitmap(book.coverUrl)

          drawIsometricBookVolume(
            nc = nc,
            paints = paints,
            book = book,
            displayNumber = bookIdx + 1,
            bitmap = bitmap,
            x = x,
            y = topY,
            spineW = spineW,
            coverW = coverW,
            bookH = bookH,
            spineDrop = spineDrop,
            coverRise = coverRise,
            density = density,
            alpha = alpha,
            elevationWeight = w,
            colors = colors,
          )

          hitTargets += RenderedBookHit(
            virtualSlot = slot,
            bookIndex = bookIdx,
            isPrimary = w > 0.55f,
            left = x,
            top = topY - coverRise,
            right = x + spineW + if (w > 0.45f || count <= 2) coverW else (compactStep - spineW).coerceAtLeast(14.dp.toPx()),
            bottom = topY + bookH + spineDrop,
          )
        }
      }
    }
  }
}

/**
 * 复用原生 Android 2D 绘图画笔，确保 60/120fps 滑动零 GC 抖动。
 */
private class Book3DPaints {
  val frontFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  val spineFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  val topFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  val edgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeJoin = Paint.Join.ROUND
  }
  val pageLineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
  val coverFrameStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
  val placeholderFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

  val spineIndexText = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.MONOSPACE
    textAlign = Paint.Align.CENTER
  }
  val spineTitleText = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    textAlign = Paint.Align.CENTER
  }
  val spineCircleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

  val coverMetaText = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.MONOSPACE
    textAlign = Paint.Align.LEFT
  }
  val coverCodeText = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.MONOSPACE
    textAlign = Paint.Align.CENTER
  }
  val placeholderTitle = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    textAlign = Paint.Align.CENTER
  }

  val frontMatrix = Matrix()
  val spineMatrix = Matrix()
  val srcRect = Rect()
  val dstRectF = RectF()
  val clipPath = AndroidPath()

  fun updateForPalette(colors: ArchivePalette, density: Float) {
    frontFill.color = colors.bookBoardFront.toArgb()
    spineFill.color = colors.bookBoardSpine.toArgb()
    topFill.color = colors.bookPageTop.toArgb()
    edgeStroke.color = colors.bookEdge.toArgb()
    edgeStroke.strokeWidth = 0.85f * density
    pageLineStroke.color = colors.bookEdge.copy(alpha = 0.55f).toArgb()
    pageLineStroke.strokeWidth = 0.55f * density
    coverFrameStroke.color = colors.hairline.toArgb()
    coverFrameStroke.strokeWidth = 0.65f * density
    placeholderFill.color = colors.surfaceSubtle.toArgb()
    shadowPaint.color = colors.bookShadow.toArgb()

    spineIndexText.color = colors.inkMuted.toArgb()
    spineTitleText.color = colors.inkPrimary.toArgb()
    spineCircleStroke.color = colors.inkMuted.copy(alpha = 0.85f).toArgb()
    spineCircleStroke.strokeWidth = 0.85f * density

    coverMetaText.color = colors.inkMuted.toArgb()
    coverCodeText.color = colors.inkMuted.toArgb()
    placeholderTitle.color = colors.inkPrimary.toArgb()
  }
}

private fun drawIsometricBookVolume(
  nc: android.graphics.Canvas,
  paints: Book3DPaints,
  book: BookItem,
  displayNumber: Int,
  bitmap: Bitmap?,
  x: Float,
  y: Float,
  spineW: Float,
  coverW: Float,
  bookH: Float,
  spineDrop: Float,
  coverRise: Float,
  density: Float,
  alpha: Float,
  elevationWeight: Float,
  colors: ArchivePalette,
) {
  val isElevated = elevationWeight > 0.45f
  val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
  val needLayer = alphaInt < 252
  val saveCount = if (needLayer) {
    nc.saveLayerAlpha(x - 6f, y - coverRise - 6f, x + spineW + coverW + 6f, y + bookH + spineDrop + 6f, alphaInt)
  } else {
    nc.save()
  }

  // 选中浮出卷的柔化悬浮背影（随 elevationWeight 连续渐显，毫无生硬跳变）
  if (elevationWeight > 0.08f) {
    val liftShadow = AndroidPath().apply {
      val offX = (2f + 5f * elevationWeight) * density
      val offY = (4f + 9f * elevationWeight) * density
      moveTo(x + spineW + offX, y + spineDrop + offY)
      lineTo(x + spineW + coverW + offX, y + spineDrop - coverRise + offY)
      lineTo(x + spineW + coverW + offX, y + spineDrop - coverRise + bookH + offY)
      lineTo(x + spineW + offX, y + spineDrop + bookH + offY)
      close()
    }
    paints.shadowPaint.alpha = ((if (colors.isDark) 96f else 24f) * elevationWeight).toInt().coerceIn(0, 110)
    nc.drawPath(liftShadow, paints.shadowPaint)
  }

  // 1. 顶部斜切纸页厚度面
  val topPath = AndroidPath().apply {
    moveTo(x, y)
    lineTo(x + coverW, y - coverRise)
    lineTo(x + spineW + coverW, y + spineDrop - coverRise)
    lineTo(x + spineW, y + spineDrop)
    close()
  }
  nc.drawPath(topPath, paints.topFill)
  // 2 条极细书页装帧纹理线
  for (ratio in floatArrayOf(0.34f, 0.67f)) {
    val sx = x + spineW * ratio
    val sy = y + spineDrop * ratio
    nc.drawLine(sx, sy, sx + coverW, sy - coverRise, paints.pageLineStroke)
  }
  nc.drawPath(topPath, paints.edgeStroke)

  // 2. 右侧向上倾斜正面（使用精确仿射 skewY 矩阵，100% 锐利无透视畸变）
  val frontSkewY = -coverRise / coverW
  paints.frontMatrix.reset()
  paints.frontMatrix.setSkew(0f, frontSkewY)
  paints.frontMatrix.postTranslate(x + spineW, y + spineDrop)

  nc.save()
  nc.concat(paints.frontMatrix)

  // 正面白纸板底
  paints.dstRectF.set(0f, 0f, coverW, bookH)
  nc.drawRect(paints.dstRectF, paints.frontFill)

  // 顶部编号 NO.001（窄边框让未选中书在切片中清晰露出彩图与编号，复刻视频 2 杂志展架质感）
  val padX = coverW * 0.056f
  val topMetaY = bookH * 0.084f
  val heightRatio = bookH / (226f * density)
  paints.coverMetaText.textSize = (8.2f * heightRatio) * density
  nc.drawText(String.format("NO.%03d", displayNumber), padX, topMetaY, paints.coverMetaText)

  // 若为漫画，右上角放置极细小 CM 媒介索引字样（纯单色极克制）
  if (book.mediaType.codePrefix == "CM") {
    val tagW = paints.coverMetaText.measureText("CM")
    nc.drawText("CM", coverW - padX - tagW, topMetaY, paints.coverMetaText)
  }

  // 内嵌彩色封面插画窗口（更大占空比，露出鲜明视觉色彩）
  val artLeft = padX
  val artRight = coverW - padX
  val artTop = bookH * 0.118f
  val artBottom = bookH * 0.888f
  val artRadius = 2.2f * density
  paints.dstRectF.set(artLeft, artTop, artRight, artBottom)

  if (bitmap != null && !bitmap.isRecycled) {
    computeCenterCropRect(bitmap.width, bitmap.height, artRight - artLeft, artBottom - artTop, paints.srcRect)
    nc.save()
    paints.clipPath.reset()
    paints.clipPath.addRoundRect(paints.dstRectF, artRadius, artRadius, AndroidPath.Direction.CW)
    nc.clipPath(paints.clipPath)
    nc.drawBitmap(bitmap, paints.srcRect, paints.dstRectF, paints.bitmapPaint)
    nc.restore()
  } else {
    nc.drawRoundRect(paints.dstRectF, artRadius, artRadius, paints.placeholderFill)
    paints.placeholderTitle.textSize = 10.5f * density
    val shortTitle = book.title.take(6)
    nc.drawText(shortTitle, coverW * 0.5f, (artTop + artBottom) * 0.5f, paints.placeholderTitle)
  }
  // 极细内框线，确保素白底漫画封面（如猫街深夜食堂）仍有精致边界
  nc.drawRoundRect(paints.dstRectF, artRadius, artRadius, paints.coverFrameStroke)

  // 底部馆藏编号（如 NV-01011 / CM-01269）
  paints.coverCodeText.textSize = (8.0f * heightRatio) * density
  nc.drawText(book.catalogCode, coverW * 0.5f, bookH * 0.948f, paints.coverCodeText)

  // 未选中卷正面叠加随权重平滑变化的环境遮蔽，主角卷通透明亮
  val aoFactor = (1f - elevationWeight).coerceIn(0f, 1f)
  if (aoFactor > 0.05f) {
    paints.shadowPaint.alpha = ((if (colors.isDark) 60f else 18f) * aoFactor).toInt().coerceIn(0, 72)
    paints.dstRectF.set(0f, 0f, coverW, bookH)
    nc.drawRect(paints.dstRectF, paints.shadowPaint)
  }

  // 正面外框细线
  paints.dstRectF.set(0f, 0f, coverW, bookH)
  nc.drawRect(paints.dstRectF, paints.edgeStroke)
  nc.restore()

  // 3. 左侧竖排书脊面
  val spineSkewY = spineDrop / spineW
  paints.spineMatrix.reset()
  paints.spineMatrix.setSkew(0f, spineSkewY)
  paints.spineMatrix.postTranslate(x, y)

  nc.save()
  nc.concat(paints.spineMatrix)

  paints.dstRectF.set(0f, 0f, spineW, bookH)
  nc.drawRect(paints.dstRectF, paints.spineFill)

  // 书脊顶部两位编号 `01`
  val spineScale = bookH / (222f * density)
  paints.spineIndexText.textSize = 8.4f * spineScale * density
  nc.drawText(String.format("%02d", displayNumber), spineW * 0.5f, bookH * 0.095f, paints.spineIndexText)

  // 书脊中部竖排书名（中文逐字竖排，ASCII 英文/数字旋转 90° 顺时针贴合日系装帧）
  drawVerticalSpineTitle(
    nc = nc,
    paint = paints.spineTitleText,
    title = book.title,
    centerX = spineW * 0.5f,
    topY = bookH * 0.18f,
    bottomY = bookH * 0.875f,
    textSizePx = 9.0f * spineScale * density,
  )

  // 书脊底部招牌小圆孔印记 `○`
  nc.drawCircle(
    spineW * 0.5f,
    bookH * 0.936f,
    2.2f * spineScale * density,
    paints.spineCircleStroke,
  )

  // 书脊外框细线
  paints.dstRectF.set(0f, 0f, spineW, bookH)
  nc.drawRect(paints.dstRectF, paints.edgeStroke)
  nc.restore()

  nc.restoreToCount(saveCount)
}

private fun drawVerticalSpineTitle(
  nc: android.graphics.Canvas,
  paint: Paint,
  title: String,
  centerX: Float,
  topY: Float,
  bottomY: Float,
  textSizePx: Float,
) {
  paint.textSize = textSizePx
  val lineAdvance = textSizePx * 1.18f
  val availH = max(lineAdvance, bottomY - topY)
  val maxChars = (availH / lineAdvance).toInt().coerceAtLeast(3)

  val clean = title.trim()
  val truncated = clean.length > maxChars
  val chars = if (truncated) clean.take(maxChars - 1) + "…" else clean

  val totalH = chars.length * lineAdvance
  var cursorY = topY + ((availH - totalH) * 0.42f).coerceAtLeast(0f) + textSizePx * 0.85f

  for (ch in chars) {
    val isAscii = ch.code in 0x20..0x7E
    when {
      ch == '…' -> {
        nc.save()
        nc.rotate(90f, centerX, cursorY - textSizePx * 0.35f)
        nc.drawText("...", centerX, cursorY - textSizePx * 0.08f, paint)
        nc.restore()
      }
      isAscii -> {
        nc.save()
        nc.rotate(90f, centerX, cursorY - textSizePx * 0.34f)
        nc.drawText(ch.toString(), centerX, cursorY - textSizePx * 0.05f, paint)
        nc.restore()
      }
      ch == '：' || ch == ':' -> {
        // 竖排居中双墨点，避免横排全角冒号偏左
        val midY = cursorY - textSizePx * 0.34f
        val dotR = textSizePx * 0.085f
        val prevStyle = paint.style
        paint.style = Paint.Style.FILL
        nc.drawCircle(centerX, midY - textSizePx * 0.14f, dotR, paint)
        nc.drawCircle(centerX, midY + textSizePx * 0.14f, dotR, paint)
        paint.style = prevStyle
      }
      ch == '·' -> {
        val midY = cursorY - textSizePx * 0.34f
        val prevStyle = paint.style
        paint.style = Paint.Style.FILL
        nc.drawCircle(centerX, midY, textSizePx * 0.095f, paint)
        paint.style = prevStyle
      }
      ch == '（' || ch == '）' -> {
        nc.save()
        nc.rotate(90f, centerX, cursorY - textSizePx * 0.34f)
        nc.drawText(ch.toString(), centerX, cursorY - textSizePx * 0.06f, paint)
        nc.restore()
      }
      else -> {
        nc.drawText(ch.toString(), centerX, cursorY, paint)
      }
    }
    cursorY += lineAdvance
  }
}

private fun computeCenterCropRect(
  srcW: Int,
  srcH: Int,
  dstW: Float,
  dstH: Float,
  out: Rect,
) {
  val srcRatio = srcW.toFloat() / srcH.coerceAtLeast(1)
  val dstRatio = dstW / dstH.coerceAtLeast(1f)
  if (srcRatio > dstRatio) {
    val cropW = (srcH * dstRatio).roundToInt().coerceIn(1, srcW)
    val left = (srcW - cropW) / 2
    out.set(left, 0, left + cropW, srcH)
  } else {
    val cropH = (srcW / dstRatio).roundToInt().coerceIn(1, srcH)
    val top = (srcH - cropH) / 2
    out.set(0, top, srcW, top + cropH)
  }
}

private fun positiveMod(value: Int, mod: Int): Int {
  if (mod <= 0) return 0
  val r = value % mod
  return if (r < 0) r + mod else r
}

/**
 * 3D 书架下方当前选中书籍的无框建筑级信息行（严格对标视频 2：无笨重外盒、带丝滑切换动效与右对齐 `< 05 / 10 >` 分页器）。
 */
@Composable
fun SelectedBookMetaBar(
  book: BookItem?,
  currentIndex: Int,
  totalCount: Int,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
  onOpenBook: (BookItem) -> Unit,
  modifier: Modifier = Modifier,
  showSynopsis: Boolean = false,
) {
  val colors = ArchiveTheme.colors
  if (book == null) return

  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal),
  ) {
    AnimatedContent(
      targetState = book,
      contentKey = { it.id },
      transitionSpec = {
        val ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
        (slideInVertically(tween(220, easing = ease)) { it / 5 } + fadeIn(tween(190, easing = ease)))
          .togetherWith(slideOutVertically(tween(160)) { -it / 6 } + fadeOut(tween(130)))
      },
      label = "selected_book_meta",
    ) { active ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = { onOpenBook(active) },
          )
          .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = active.title,
            style = ArchiveType.featuredBookTitle,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "${active.author.ifBlank { "佚名" }} · ${active.status.ifBlank { "连载中" }}",
            style = ArchiveType.caption,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (showSynopsis && active.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = active.description,
              style = ArchiveType.caption,
              color = colors.inkMuted.copy(alpha = 0.85f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        Spacer(modifier = Modifier.width(ArchiveSpacing.md))
        Box(
          modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              role = Role.Button,
              onClick = { onOpenBook(active) },
            ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = ArchiveIcons.ArrowUpRight,
            contentDescription = "打开详情",
            tint = colors.inkPrimary,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }

    if (totalCount > 1) {
      Spacer(modifier = Modifier.height(4.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onPrevious, role = Role.Button),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = ArchiveIcons.ChevronLeft,
            contentDescription = "上一本",
            tint = colors.inkSecondary,
            modifier = Modifier.size(15.dp),
          )
        }
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        Text(
          text = String.format("%02d  /  %02d", currentIndex + 1, totalCount),
          style = ArchiveType.indexMeta,
          color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onNext, role = Role.Button),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = ArchiveIcons.ChevronRight,
            contentDescription = "下一本",
            tint = colors.inkSecondary,
            modifier = Modifier.size(15.dp),
          )
        }
      }
    }
  }
}
