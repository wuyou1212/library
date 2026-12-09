package com.sujuan.archive.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 统一 1.6dp 细线自绘矢量图标集（24×24 视口，Lucide 风格，复刻参考视频全部核心图标，
 * 避免引入庞大的 material-icons-extended 依赖以大幅加快编译与减小 APK 体积）。
 */
object ArchiveIcons {

  private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
    return ImageVector.Builder(
      name = name,
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f,
    ).apply(block).build()
  }

  private val ink = SolidColor(Color.Black)

  /** 发现（方框内斜罗盘针，严格贴合参考视频底部首项） */
  val Discover: ImageVector by lazy {
    strokeIcon("Discover") {
      path(
        stroke = ink,
        strokeLineWidth = 1.65f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
      ) {
        moveTo(5.5f, 3.5f)
        horizontalLineTo(18.5f)
        curveTo(19.6f, 3.5f, 20.5f, 4.4f, 20.5f, 5.5f)
        verticalLineTo(18.5f)
        curveTo(20.5f, 19.6f, 19.6f, 20.5f, 18.5f, 20.5f)
        horizontalLineTo(5.5f)
        curveTo(4.4f, 20.5f, 3.5f, 19.6f, 3.5f, 18.5f)
        verticalLineTo(5.5f)
        curveTo(3.5f, 4.4f, 4.4f, 3.5f, 5.5f, 3.5f)
        close()
      }
      path(
        stroke = ink,
        strokeLineWidth = 1.6f,
        strokeLineJoin = StrokeJoin.Round,
      ) {
        moveTo(15.8f, 8.2f)
        lineTo(13.5f, 13.5f)
        lineTo(8.2f, 15.8f)
        lineTo(10.5f, 10.5f)
        close()
      }
    }
  }

  /** 书架（三册立书，右册微倾，复刻参考视频底部第二项） */
  val Bookshelf: ImageVector by lazy {
    strokeIcon("Bookshelf") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 19.5f); verticalLineTo(5.5f); horizontalLineTo(7.5f); verticalLineTo(19.5f); close()
        moveTo(9.5f, 19.5f); verticalLineTo(4.5f); horizontalLineTo(13f); verticalLineTo(19.5f); close()
        moveTo(15.2f, 6.2f); lineTo(18.5f, 5.3f); lineTo(21.2f, 18.7f); lineTo(17.9f, 19.5f); close()
        moveTo(3f, 19.5f); horizontalLineTo(21.5f)
      }
    }
  }

  /** 本地（立体档案文件夹，复刻参考视频底部第三项） */
  val LocalFolder: ImageVector by lazy {
    strokeIcon("LocalFolder") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(3.5f, 7f)
        curveTo(3.5f, 5.9f, 4.4f, 5f, 5.5f, 5f)
        horizontalLineTo(9.4f)
        lineTo(11.3f, 7.4f)
        horizontalLineTo(18.5f)
        curveTo(19.6f, 7.4f, 20.5f, 8.3f, 20.5f, 9.4f)
        verticalLineTo(17.5f)
        curveTo(20.5f, 18.6f, 19.6f, 19.5f, 18.5f, 19.5f)
        horizontalLineTo(5.5f)
        curveTo(4.4f, 19.5f, 3.5f, 18.6f, 3.5f, 17.5f)
        close()
      }
      path(stroke = ink, strokeLineWidth = 1.45f, strokeLineCap = StrokeCap.Round) {
        moveTo(6.5f, 11.2f); horizontalLineTo(17.5f)
      }
    }
  }

  /** 我的（档案卡片人像，复刻参考视频底部第四项） */
  val ProfileCard: ImageVector by lazy {
    strokeIcon("ProfileCard") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5.5f, 3.5f); horizontalLineTo(18.5f)
        curveTo(19.3f, 3.5f, 20f, 4.2f, 20f, 5f)
        verticalLineTo(19f)
        curveTo(20f, 19.8f, 19.3f, 20.5f, 18.5f, 20.5f)
        horizontalLineTo(5.5f)
        curveTo(4.7f, 20.5f, 4f, 19.8f, 4f, 19f)
        verticalLineTo(5f)
        curveTo(4f, 4.2f, 4.7f, 3.5f, 5.5f, 3.5f)
        close()
      }
      path(stroke = ink, strokeLineWidth = 1.6f) {
        moveTo(12f, 10.2f)
        moveToRelative(-2.4f, 0f)
        arcToRelative(2.4f, 2.4f, 0f, true, true, 4.8f, 0f)
        arcToRelative(2.4f, 2.4f, 0f, true, true, -4.8f, 0f)
      }
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round) {
        moveTo(7.8f, 17.6f)
        curveTo(8.4f, 15.3f, 10f, 14.3f, 12f, 14.3f)
        curveTo(14f, 14.3f, 15.6f, 15.3f, 16.2f, 17.6f)
      }
    }
  }

  val Search: ImageVector by lazy {
    strokeIcon("Search") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
        moveTo(11f, 11f)
        moveToRelative(-6.5f, 0f)
        arcToRelative(6.5f, 6.5f, 0f, true, true, 13f, 0f)
        arcToRelative(6.5f, 6.5f, 0f, true, true, -13f, 0f)
        moveTo(15.8f, 15.8f); lineTo(20.2f, 20.2f)
      }
    }
  }

  val Clock: ImageVector by lazy {
    strokeIcon("Clock") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(12f, 12f)
        moveToRelative(-8.2f, 0f)
        arcToRelative(8.2f, 8.2f, 0f, true, true, 16.4f, 0f)
        arcToRelative(8.2f, 8.2f, 0f, true, true, -16.4f, 0f)
        moveTo(12f, 7.5f); verticalLineTo(12f); lineTo(15f, 13.8f)
      }
    }
  }

  val FileImport: ImageVector by lazy {
    strokeIcon("FileImport") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6f, 3.5f); horizontalLineTo(14f); lineTo(18.5f, 8f); verticalLineTo(19.5f)
        curveTo(18.5f, 20.1f, 18f, 20.5f, 17.5f, 20.5f)
        horizontalLineTo(6f)
        curveTo(5.4f, 20.5f, 5f, 20.1f, 5f, 19.5f)
        verticalLineTo(4.5f)
        curveTo(5f, 3.9f, 5.4f, 3.5f, 6f, 3.5f)
        close()
        moveTo(13.8f, 3.7f); verticalLineTo(8.2f); horizontalLineTo(18.3f)
        moveTo(12f, 10.5f); verticalLineTo(16.8f)
        moveTo(9.4f, 14.3f); lineTo(12f, 16.9f); lineTo(14.6f, 14.3f)
      }
    }
  }

  val Sliders: ImageVector by lazy {
    strokeIcon("Sliders") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round) {
        moveTo(4f, 7f); horizontalLineTo(20f)
        moveTo(4f, 12f); horizontalLineTo(20f)
        moveTo(4f, 17f); horizontalLineTo(20f)
      }
      path(fill = ink, stroke = ink, strokeLineWidth = 1.4f, pathFillType = PathFillType.NonZero) {
        moveTo(9f, 7f); moveToRelative(-1.4f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, 2.8f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, -2.8f, 0f)
        moveTo(15.5f, 12f); moveToRelative(-1.4f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, 2.8f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, -2.8f, 0f)
        moveTo(10.5f, 17f); moveToRelative(-1.4f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, 2.8f, 0f); arcToRelative(1.4f, 1.4f, 0f, true, true, -2.8f, 0f)
      }
    }
  }

  /** 不对称杂志网格图标（复刻参考视频工具栏最右图标） */
  val LayoutGrid: ImageVector by lazy {
    strokeIcon("LayoutGrid") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 4.5f); horizontalLineTo(10.2f); verticalLineTo(19.5f); horizontalLineTo(4f); close()
        moveTo(13.8f, 4.5f); horizontalLineTo(20f); verticalLineTo(10.8f); horizontalLineTo(13.8f); close()
        moveTo(13.8f, 13.8f); horizontalLineTo(20f); verticalLineTo(19.5f); horizontalLineTo(13.8f); close()
      }
    }
  }

  val LayoutList: ImageVector by lazy {
    strokeIcon("LayoutList") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round) {
        moveTo(4f, 6.5f); horizontalLineTo(20f)
        moveTo(4f, 12f); horizontalLineTo(20f)
        moveTo(4f, 17.5f); horizontalLineTo(16f)
      }
    }
  }

  val ChevronDown: ImageVector by lazy {
    strokeIcon("ChevronDown") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6.5f, 9.2f); lineTo(12f, 14.8f); lineTo(17.5f, 9.2f)
      }
    }
  }

  val ChevronLeft: ImageVector by lazy {
    strokeIcon("ChevronLeft") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(14.5f, 6.5f); lineTo(9f, 12f); lineTo(14.5f, 17.5f)
      }
    }
  }

  val ChevronRight: ImageVector by lazy {
    strokeIcon("ChevronRight") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f)
      }
    }
  }

  val ArrowUpRight: ImageVector by lazy {
    strokeIcon("ArrowUpRight") {
      path(stroke = ink, strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(7f, 17f); lineTo(17f, 7f)
        moveTo(9f, 7f); horizontalLineTo(17f); verticalLineTo(15f)
      }
    }
  }

  val ArrowBack: ImageVector by lazy {
    strokeIcon("ArrowBack") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(19f, 12f); horizontalLineTo(5.5f)
        moveTo(11f, 6.5f); lineTo(5.5f, 12f); lineTo(11f, 17.5f)
      }
    }
  }

  val Close: ImageVector by lazy {
    strokeIcon("Close") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
        moveTo(6f, 6f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(6f, 18f)
      }
    }
  }

  val Plus: ImageVector by lazy {
    strokeIcon("Plus") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
        moveTo(12f, 5f); verticalLineTo(19f)
        moveTo(5f, 12f); horizontalLineTo(19f)
      }
    }
  }

  val Check: ImageVector by lazy {
    strokeIcon("Check") {
      path(stroke = ink, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7.5f)
      }
    }
  }

  val Trash: ImageVector by lazy {
    strokeIcon("Trash") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4.5f, 7f); horizontalLineTo(19.5f)
        moveTo(9.5f, 4.2f); horizontalLineTo(14.5f)
        moveTo(6.5f, 7f); lineTo(7.4f, 19.2f)
        curveTo(7.5f, 19.9f, 8.1f, 20.5f, 8.8f, 20.5f)
        horizontalLineTo(15.2f)
        curveTo(15.9f, 20.5f, 16.5f, 19.9f, 16.6f, 19.2f)
        lineTo(17.5f, 7f)
        moveTo(10f, 11f); verticalLineTo(16.5f)
        moveTo(14f, 11f); verticalLineTo(16.5f)
      }
    }
  }

  val GlobeSource: ImageVector by lazy {
    strokeIcon("GlobeSource") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round) {
        moveTo(12f, 12f)
        moveToRelative(-8.5f, 0f)
        arcToRelative(8.5f, 8.5f, 0f, true, true, 17f, 0f)
        arcToRelative(8.5f, 8.5f, 0f, true, true, -17f, 0f)
        moveTo(3.8f, 12f); horizontalLineTo(20.2f)
        moveTo(12f, 3.5f); curveTo(14.8f, 6.2f, 15.8f, 9f, 15.8f, 12f); curveTo(15.8f, 15f, 14.8f, 17.8f, 12f, 20.5f)
        moveTo(12f, 3.5f); curveTo(9.2f, 6.2f, 8.2f, 9f, 8.2f, 12f); curveTo(8.2f, 15f, 9.2f, 17.8f, 12f, 20.5f)
      }
    }
  }

  val Refresh: ImageVector by lazy {
    strokeIcon("Refresh") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(19.5f, 12f)
        arcToRelative(7.5f, 7.5f, 0f, true, true, -2.2f, -5.3f)
        lineTo(19.5f, 8.8f)
        moveTo(19.5f, 4.5f); verticalLineTo(8.8f); horizontalLineTo(15.2f)
      }
    }
  }

  val Copy: ImageVector by lazy {
    strokeIcon("Copy") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(9f, 9f); horizontalLineTo(19f); verticalLineTo(19f); horizontalLineTo(9f); close()
        moveTo(15f, 9f); verticalLineTo(5f); horizontalLineTo(5f); verticalLineTo(15f); horizontalLineTo(9f)
      }
    }
  }

  val Bookmark: ImageVector by lazy {
    strokeIcon("Bookmark") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6.5f, 4f); horizontalLineTo(17.5f); verticalLineTo(20f); lineTo(12f, 16f); lineTo(6.5f, 20f); close()
      }
    }
  }

  val SwapOrder: ImageVector by lazy {
    strokeIcon("SwapOrder") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(8f, 5f); verticalLineTo(19f); moveTo(5f, 8f); lineTo(8f, 5f); lineTo(11f, 8f)
        moveTo(16f, 19f); verticalLineTo(5f); moveTo(13f, 16f); lineTo(16f, 19f); lineTo(19f, 16f)
      }
    }
  }

  val Moon: ImageVector by lazy {
    strokeIcon("Moon") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(19.4f, 14.5f)
        arcToRelative(7.6f, 7.6f, 0f, true, true, -9.9f, -9.9f)
        arcToRelative(6.2f, 6.2f, 0f, false, false, 9.9f, 9.9f)
        close()
      }
    }
  }

  val Sun: ImageVector by lazy {
    strokeIcon("Sun") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round) {
        moveTo(12f, 12f); moveToRelative(-4f, 0f); arcToRelative(4f, 4f, 0f, true, true, 8f, 0f); arcToRelative(4f, 4f, 0f, true, true, -8f, 0f)
        moveTo(12f, 3.2f); verticalLineTo(5.2f)
        moveTo(12f, 18.8f); verticalLineTo(20.8f)
        moveTo(3.2f, 12f); horizontalLineTo(5.2f)
        moveTo(18.8f, 12f); horizontalLineTo(20.8f)
        moveTo(5.8f, 5.8f); lineTo(7.2f, 7.2f)
        moveTo(16.8f, 16.8f); lineTo(18.2f, 18.2f)
        moveTo(18.2f, 5.8f); lineTo(16.8f, 7.2f)
        moveTo(7.2f, 16.8f); lineTo(5.8f, 18.2f)
      }
    }
  }

  val MenuLines: ImageVector by lazy {
    strokeIcon("MenuLines") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round) {
        moveTo(4.5f, 7f); horizontalLineTo(19.5f)
        moveTo(4.5f, 12f); horizontalLineTo(19.5f)
        moveTo(4.5f, 17f); horizontalLineTo(14.5f)
      }
    }
  }

  val Download: ImageVector by lazy {
    strokeIcon("Download") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(12f, 4.5f); verticalLineTo(15.2f)
        moveTo(7.8f, 11.2f); lineTo(12f, 15.4f); lineTo(16.2f, 11.2f)
        moveTo(5f, 19.2f); horizontalLineTo(19f)
      }
    }
  }

  val Link: ImageVector by lazy {
    strokeIcon("Link") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(10.2f, 13.8f); lineTo(13.8f, 10.2f)
        moveTo(8.5f, 15.5f); lineTo(6.8f, 17.2f)
        arcToRelative(3.5f, 3.5f, 0f, false, true, -5f, -5f)
        lineTo(4.5f, 9.5f); arcToRelative(3.5f, 3.5f, 0f, false, true, 5f, 0f)
        moveTo(15.5f, 8.5f); lineTo(17.2f, 6.8f)
        arcToRelative(3.5f, 3.5f, 0f, false, true, 5f, 5f)
        lineTo(19.5f, 14.5f); arcToRelative(3.5f, 3.5f, 0f, false, true, -5f, 0f)
      }
    }
  }

  val CodeJson: ImageVector by lazy {
    strokeIcon("CodeJson") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(8f, 5.5f); curveTo(6.2f, 5.5f, 5.8f, 6.6f, 5.8f, 8.2f); verticalLineTo(10.2f); curveTo(5.8f, 11.2f, 5f, 12f, 4f, 12f)
        curveTo(5f, 12f, 5.8f, 12.8f, 5.8f, 13.8f); verticalLineTo(15.8f); curveTo(5.8f, 17.4f, 6.2f, 18.5f, 8f, 18.5f)
        moveTo(16f, 5.5f); curveTo(17.8f, 5.5f, 18.2f, 6.6f, 18.2f, 8.2f); verticalLineTo(10.2f); curveTo(18.2f, 11.2f, 19f, 12f, 20f, 12f)
        curveTo(19f, 12f, 18.2f, 12.8f, 18.2f, 13.8f); verticalLineTo(15.8f); curveTo(18.2f, 17.4f, 17.8f, 18.5f, 16f, 18.5f)
      }
    }
  }

  val TextTune: ImageVector by lazy {
    strokeIcon("TextTune") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 17.5f); lineTo(8.5f, 6.5f); lineTo(13f, 17.5f)
        moveTo(5.6f, 13.8f); horizontalLineTo(11.4f)
        moveTo(15.5f, 17.5f); lineTo(18f, 10.5f); lineTo(20.5f, 17.5f)
        moveTo(16.4f, 15.2f); horizontalLineTo(19.6f)
      }
    }
  }

  /** 保存（软盘图标，用于书源编辑器顶栏） */
  val Save: ImageVector by lazy {
    strokeIcon("Save") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 4f); horizontalLineTo(16.2f); lineTo(20f, 7.8f); verticalLineTo(19f)
        curveTo(20f, 19.6f, 19.6f, 20f, 19f, 20f); horizontalLineTo(5f)
        curveTo(4.4f, 20f, 4f, 19.6f, 4f, 19f); verticalLineTo(5f)
        curveTo(4f, 4.4f, 4.4f, 4f, 5f, 4f); close()
        moveTo(8f, 4f); verticalLineTo(9f); horizontalLineTo(15f); verticalLineTo(4f)
        moveTo(7.5f, 20f); verticalLineTo(13.5f); horizontalLineTo(16.5f); verticalLineTo(20f)
      }
    }
  }

  /** 调试（小虫图标，用于书源编辑器顶栏分步调试） */
  val Bug: ImageVector by lazy {
    strokeIcon("Bug") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(8f, 9f); curveTo(8f, 6.8f, 9.8f, 5.2f, 12f, 5.2f); curveTo(14.2f, 5.2f, 16f, 6.8f, 16f, 9f)
        verticalLineTo(14.8f); curveTo(16f, 17.4f, 14.2f, 19.2f, 12f, 19.2f); curveTo(9.8f, 19.2f, 8f, 17.4f, 8f, 14.8f); close()
        moveTo(8f, 10.5f); horizontalLineTo(16f)
        moveTo(9.5f, 5.6f); lineTo(7.8f, 3.8f)
        moveTo(14.5f, 5.6f); lineTo(16.2f, 3.8f)
        moveTo(8f, 12.2f); horizontalLineTo(4.5f)
        moveTo(16f, 12.2f); horizontalLineTo(19.5f)
        moveTo(8f, 15.8f); lineTo(5f, 17.5f)
        moveTo(16f, 15.8f); lineTo(19f, 17.5f)
        moveTo(8f, 9.2f); lineTo(5.2f, 7.6f)
        moveTo(16f, 9.2f); lineTo(18.8f, 7.6f)
      }
    }
  }

  /** 竖排三点更多菜单 */
  val MoreVert: ImageVector by lazy {
    strokeIcon("MoreVert") {
      path(fill = ink, pathFillType = PathFillType.NonZero) {
        moveTo(12f, 6f); moveToRelative(-1.5f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, 3f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, -3f, 0f)
        moveTo(12f, 12f); moveToRelative(-1.5f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, 3f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, -3f, 0f)
        moveTo(12f, 18f); moveToRelative(-1.5f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, 3f, 0f); arcToRelative(1.5f, 1.5f, 0f, true, true, -3f, 0f)
      }
    }
  }

  /** 编辑铅笔 */
  val Edit: ImageVector by lazy {
    strokeIcon("Edit") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 20f); lineTo(5.2f, 15.6f); lineTo(16.4f, 4.4f); lineTo(19.6f, 7.6f); lineTo(8.4f, 18.8f); close()
        moveTo(14.2f, 6.6f); lineTo(17.4f, 9.8f)
      }
    }
  }

  /** 耳机（TTS 语音朗读入口） */
  val Headphones: ImageVector by lazy {
    strokeIcon("Headphones") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 14f)
        verticalLineTo(12f)
        arcToRelative(8f, 8f, 0f, false, true, 16f, 0f)
        verticalLineTo(14f)
        moveTo(4f, 14f)
        horizontalLineTo(6.5f)
        curveTo(7.3f, 14f, 8f, 14.7f, 8f, 15.5f)
        verticalLineTo(18.5f)
        curveTo(8f, 19.3f, 7.3f, 20f, 6.5f, 20f)
        horizontalLineTo(5.5f)
        curveTo(4.7f, 20f, 4f, 19.3f, 4f, 18.5f)
        close()
        moveTo(17.5f, 14f)
        horizontalLineTo(20f)
        verticalLineTo(18.5f)
        curveTo(20f, 19.3f, 19.3f, 20f, 18.5f, 20f)
        horizontalLineTo(17.5f)
        curveTo(16.7f, 20f, 16f, 19.3f, 16f, 18.5f)
        verticalLineTo(15.5f)
        curveTo(16f, 14.7f, 16.7f, 14f, 17.5f, 14f)
        close()
      }
    }
  }

  /** 播放 */
  val Play: ImageVector by lazy {
    strokeIcon("Play") {
      path(fill = ink, pathFillType = PathFillType.NonZero) {
        moveTo(7.5f, 5.5f)
        lineTo(19f, 12f)
        lineTo(7.5f, 18.5f)
        close()
      }
    }
  }

  /** 暂停 */
  val Pause: ImageVector by lazy {
    strokeIcon("Pause") {
      path(stroke = ink, strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round) {
        moveTo(8.5f, 6f); verticalLineTo(18f)
        moveTo(15.5f, 6f); verticalLineTo(18f)
      }
    }
  }

  /** 上一段 */
  val SkipPrevious: ImageVector by lazy {
    strokeIcon("SkipPrevious") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6.5f, 6.5f); verticalLineTo(17.5f)
        moveTo(17.5f, 6.5f); lineTo(10f, 12f); lineTo(17.5f, 17.5f); close()
      }
    }
  }

  /** 下一段 */
  val SkipNext: ImageVector by lazy {
    strokeIcon("SkipNext") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(17.5f, 6.5f); verticalLineTo(17.5f)
        moveTo(6.5f, 6.5f); lineTo(14f, 12f); lineTo(6.5f, 17.5f); close()
      }
    }
  }

  /** 音量 / 朗读中 */
  val VolumeUp: ImageVector by lazy {
    strokeIcon("VolumeUp") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 9.5f); horizontalLineTo(8f); lineTo(12.5f, 5.8f); verticalLineTo(18.2f); lineTo(8f, 14.5f); horizontalLineTo(4f); close()
        moveTo(16f, 9.2f); curveTo(17.3f, 10.6f, 17.3f, 13.4f, 16f, 14.8f)
        moveTo(18.6f, 6.8f); curveTo(21f, 9.5f, 21f, 14.5f, 18.6f, 17.2f)
      }
    }
  }

  /** 前进箭头（WebView 导航） */
  val ArrowForward: ImageVector by lazy {
    strokeIcon("ArrowForward") {
      path(stroke = ink, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 12f); horizontalLineTo(18.5f)
        moveTo(13f, 6.5f); lineTo(18.5f, 12f); lineTo(13f, 17.5f)
      }
    }
  }

  /** 安全验证盾牌（登录 / 人机验证 WebView） */
  val ShieldCheck: ImageVector by lazy {
    strokeIcon("ShieldCheck") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(12f, 3.5f)
        lineTo(19f, 6.4f)
        verticalLineTo(11.8f)
        curveTo(19f, 16.2f, 16f, 19.2f, 12f, 20.6f)
        curveTo(8f, 19.2f, 5f, 16.2f, 5f, 11.8f)
        verticalLineTo(6.4f)
        close()
        moveTo(9f, 12.1f); lineTo(11.2f, 14.3f); lineTo(15.3f, 9.8f)
      }
    }
  }

  /** 调色盘 / 主题图标 */
  val Palette: ImageVector by lazy {
    strokeIcon("Palette") {
      path(stroke = ink, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(12f, 3.5f)
        arcToRelative(8.5f, 8.5f, 0f, true, false, 0f, 17f)
        curveTo(13.2f, 20.5f, 14f, 19.7f, 14f, 18.6f)
        curveTo(14f, 18.1f, 13.8f, 17.6f, 13.5f, 17.3f)
        curveTo(13.2f, 17f, 13f, 16.5f, 13f, 16f)
        curveTo(13f, 15f, 13.8f, 14.2f, 14.8f, 14.2f)
        horizontalLineTo(16.8f)
        curveTo(18.8f, 14.2f, 20.5f, 12.6f, 20.5f, 10.6f)
        curveTo(20.5f, 6.6f, 16.7f, 3.5f, 12f, 3.5f)
        close()
      }
      path(fill = ink, pathFillType = PathFillType.NonZero) {
        moveTo(7.8f, 11.5f); moveToRelative(-1f, 0f); arcToRelative(1f, 1f, 0f, true, true, 2f, 0f); arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
        moveTo(9.8f, 8.2f); moveToRelative(-1f, 0f); arcToRelative(1f, 1f, 0f, true, true, 2f, 0f); arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
        moveTo(14.2f, 8.2f); moveToRelative(-1f, 0f); arcToRelative(1f, 1f, 0f, true, true, 2f, 0f); arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
      }
    }
  }

  /** 影视（35mm 胶片画幅框，用于底部「影视」Tab） */
  val FilmReel: ImageVector by lazy {
    strokeIcon("FilmReel") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 3.8f); horizontalLineTo(19f)
        curveTo(19.9f, 3.8f, 20.6f, 4.5f, 20.6f, 5.4f)
        verticalLineTo(18.6f)
        curveTo(20.6f, 19.5f, 19.9f, 20.2f, 19f, 20.2f)
        horizontalLineTo(5f)
        curveTo(4.1f, 20.2f, 3.4f, 19.5f, 3.4f, 18.6f)
        verticalLineTo(5.4f)
        curveTo(3.4f, 4.5f, 4.1f, 3.8f, 5f, 3.8f); close()
        moveTo(7.4f, 3.8f); verticalLineTo(20.2f)
        moveTo(16.6f, 3.8f); verticalLineTo(20.2f)
        moveTo(3.4f, 8.2f); horizontalLineTo(7.4f)
        moveTo(3.4f, 12f); horizontalLineTo(7.4f)
        moveTo(3.4f, 15.8f); horizontalLineTo(7.4f)
        moveTo(16.6f, 8.2f); horizontalLineTo(20.6f)
        moveTo(16.6f, 12f); horizontalLineTo(20.6f)
        moveTo(16.6f, 15.8f); horizontalLineTo(20.6f)
      }
      path(stroke = ink, strokeLineWidth = 1.5f, strokeLineJoin = StrokeJoin.Round) {
        moveTo(10.6f, 9.6f); lineTo(14.4f, 12f); lineTo(10.6f, 14.4f); close()
      }
    }
  }

  /** 全屏展开 */
  val Fullscreen: ImageVector by lazy {
    strokeIcon("Fullscreen") {
      path(stroke = ink, strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
        moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
        moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
        moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
      }
    }
  }

  /** 退出全屏 */
  val FullscreenExit: ImageVector by lazy {
    strokeIcon("FullscreenExit") {
      path(stroke = ink, strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(9f, 4f); verticalLineTo(9f); horizontalLineTo(4f)
        moveTo(20f, 9f); horizontalLineTo(15f); verticalLineTo(4f)
        moveTo(15f, 20f); verticalLineTo(15f); horizontalLineTo(20f)
        moveTo(4f, 15f); horizontalLineTo(9f); verticalLineTo(20f)
      }
    }
  }

  /** 锁屏 */
  val Lock: ImageVector by lazy {
    strokeIcon("Lock") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6.5f, 10.5f); horizontalLineTo(17.5f)
        curveTo(18.3f, 10.5f, 19f, 11.2f, 19f, 12f)
        verticalLineTo(18.5f)
        curveTo(19f, 19.3f, 18.3f, 20f, 17.5f, 20f)
        horizontalLineTo(6.5f)
        curveTo(5.7f, 20f, 5f, 19.3f, 5f, 18.5f)
        verticalLineTo(12f)
        curveTo(5f, 11.2f, 5.7f, 10.5f, 6.5f, 10.5f); close()
        moveTo(8.5f, 10.5f); verticalLineTo(7.5f)
        arcToRelative(3.5f, 3.5f, 0f, false, true, 7f, 0f)
        verticalLineTo(10.5f)
      }
    }
  }

  /** 解锁 */
  val Unlock: ImageVector by lazy {
    strokeIcon("Unlock") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(6.5f, 10.5f); horizontalLineTo(17.5f)
        curveTo(18.3f, 10.5f, 19f, 11.2f, 19f, 12f)
        verticalLineTo(18.5f)
        curveTo(19f, 19.3f, 18.3f, 20f, 17.5f, 20f)
        horizontalLineTo(6.5f)
        curveTo(5.7f, 20f, 5f, 19.3f, 5f, 18.5f)
        verticalLineTo(12f)
        curveTo(5f, 11.2f, 5.7f, 10.5f, 6.5f, 10.5f); close()
        moveTo(8.5f, 10.5f); verticalLineTo(7.5f)
        arcToRelative(3.5f, 3.5f, 0f, false, true, 6.4f, -1.9f)
      }
    }
  }

  /** 字幕 */
  val Subtitles: ImageVector by lazy {
    strokeIcon("Subtitles") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4.5f, 5.5f); horizontalLineTo(19.5f)
        curveTo(20.3f, 5.5f, 21f, 6.2f, 21f, 7f)
        verticalLineTo(17f)
        curveTo(21f, 17.8f, 20.3f, 18.5f, 19.5f, 18.5f)
        horizontalLineTo(4.5f)
        curveTo(3.7f, 18.5f, 3f, 17.8f, 3f, 17f)
        verticalLineTo(7f)
        curveTo(3f, 6.2f, 3.7f, 5.5f, 4.5f, 5.5f); close()
        moveTo(6.5f, 12.2f); horizontalLineTo(11f)
        moveTo(13.5f, 12.2f); horizontalLineTo(17.5f)
        moveTo(6.5f, 15.2f); horizontalLineTo(14.5f)
      }
    }
  }

  /** 线路 / 清晰度叠层 */
  val Layers: ImageVector by lazy {
    strokeIcon("Layers") {
      path(stroke = ink, strokeLineWidth = 1.65f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(12f, 3.8f); lineTo(20.5f, 8.3f); lineTo(12f, 12.8f); lineTo(3.5f, 8.3f); close()
        moveTo(3.5f, 12.5f); lineTo(12f, 17f); lineTo(20.5f, 12.5f)
        moveTo(3.5f, 16.5f); lineTo(12f, 21f); lineTo(20.5f, 16.5f)
      }
    }
  }
}
