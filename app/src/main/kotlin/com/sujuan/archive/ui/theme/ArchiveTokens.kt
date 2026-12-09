package com.sujuan.archive.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.ArchiveThemePreset

/**
 * 图书馆（Library · Reading Archive）设计 Token。
 *
 * 严格遵循：
 * - /unslop 4px 栅格与嵌套圆角计算（inner = outer - padding）
 * - 8 套低饱和档案纸色阶（4 浅色 + 4 深色），避免高饱和霓虹/紫蓝渐变，彩色书籍封面始终是整屏唯一高光焦点
 */
object ArchiveSpacing {
  val xxs = 4.dp
  val xs = 8.dp
  val sm = 12.dp
  val md = 16.dp
  val lg = 20.dp
  val xl = 24.dp
  val xxl = 32.dp
  val pageHorizontal = 20.dp
  val dockBottomPadding = 16.dp
  val dockClearance = 104.dp
}

object ArchiveRadius {
  val tag = 4.dp
  val control = 10.dp
  val card = 12.dp
  val panel = 16.dp
  val dockOuter = 33.dp
  val dockPadding = 6.dp
  /** 嵌套圆角：33 - 6 = 27dp */
  val dockInnerCapsule = 27.dp
}

@Immutable
data class ArchivePalette(
  val isDark: Boolean,
  /** 暖白档案底纸 / 夜间深炭底 */
  val background: Color,
  /** 顶/底微渐变边缘过渡色 */
  val backgroundEdge: Color,
  /** 卡片 / 下拉条 / 抬升面板 */
  val surface: Color,
  /** 圆形按钮 / 轻量激活态 */
  val surfaceRaised: Color,
  /** 柔和输入框/标签底 */
  val surfaceSubtle: Color,
  /** 主墨色（17:1+ 极高可读性） */
  val inkPrimary: Color,
  /** 次墨色（作者、正文副信息） */
  val inkSecondary: Color,
  /** 辅墨色（档案编号、图标默认态、计数） */
  val inkMuted: Color,
  /** 极细分隔线（约 8% 主墨色） */
  val hairline: Color,
  /** 强细线（按钮/输入框描边） */
  val borderStrong: Color,
  /** 背景方格线 */
  val gridLine: Color,
  /** 3D 书盒正面纸板 */
  val bookBoardFront: Color,
  /** 3D 书盒书脊（略深 2–3% 强化折角立体感） */
  val bookBoardSpine: Color,
  /** 3D 书盒顶部纸页 */
  val bookPageTop: Color,
  /** 3D 书盒描边 */
  val bookEdge: Color,
  /** 3D 书盒地面接触投影 */
  val bookShadow: Color,
  /** 反色主按钮底 */
  val primaryButtonBg: Color,
  /** 反色主按钮字 */
  val primaryButtonFg: Color,
  /** 语义状态色（仅用于书源连通校验，低饱和克制） */
  val statusOk: Color,
  val statusWarn: Color,
  val statusError: Color,
)

val LightArchivePalette = ArchivePalette(
  isDark = false,
  background = Color(0xFFF6F6F2),
  backgroundEdge = Color(0xFFEBEBE6),
  surface = Color(0xFFFDFDFB),
  surfaceRaised = Color(0xFFEDEDEA),
  surfaceSubtle = Color(0xFFF1F1EC),
  inkPrimary = Color(0xFF171715),
  inkSecondary = Color(0xFF575651),
  inkMuted = Color(0xFF7B7971),
  hairline = Color(0x16171715),
  borderStrong = Color(0x24171715),
  gridLine = Color(0x0A171715),
  bookBoardFront = Color(0xFFFEFEFC),
  bookBoardSpine = Color(0xFFF3F3EE),
  bookPageTop = Color(0xFFEAE9E2),
  bookEdge = Color(0xFFD6D4CB),
  bookShadow = Color(0x16171715),
  primaryButtonBg = Color(0xFF171715),
  primaryButtonFg = Color(0xFFF8F8F4),
  statusOk = Color(0xFF2B6F4B),
  statusWarn = Color(0xFF8A6518),
  statusError = Color(0xFF9B3232),
)

val DarkArchivePalette = ArchivePalette(
  isDark = true,
  background = Color(0xFF141413),
  backgroundEdge = Color(0xFF0E0E0D),
  surface = Color(0xFF1C1C1A),
  surfaceRaised = Color(0xFF252522),
  surfaceSubtle = Color(0xFF20201E),
  inkPrimary = Color(0xFFECEBE5),
  inkSecondary = Color(0xFFA8A69E),
  inkMuted = Color(0xFF7D7B73),
  hairline = Color(0x18ECEBE5),
  borderStrong = Color(0x2AECEBE5),
  gridLine = Color(0x0AECEBE5),
  bookBoardFront = Color(0xFF262623),
  bookBoardSpine = Color(0xFF1E1E1B),
  bookPageTop = Color(0xFF2F2F2B),
  bookEdge = Color(0xFF3E3D38),
  bookShadow = Color(0x52000000),
  primaryButtonBg = Color(0xFFECEBE5),
  primaryButtonFg = Color(0xFF141413),
  statusOk = Color(0xFF58B080),
  statusWarn = Color(0xFFC89F48),
  statusError = Color(0xFFD36868),
)

/** 旧书宣纸：温润亚麻古籍纸 + 胡桃深墨 */
val WarmLinenPalette = ArchivePalette(
  isDark = false,
  background = Color(0xFFF3EDE1),
  backgroundEdge = Color(0xFFE7DEC9),
  surface = Color(0xFFFAF6EE),
  surfaceRaised = Color(0xFFE9E0D0),
  surfaceSubtle = Color(0xFFEEE6D8),
  inkPrimary = Color(0xFF28211A),
  inkSecondary = Color(0xFF615549),
  inkMuted = Color(0xFF887A6A),
  hairline = Color(0x1828211A),
  borderStrong = Color(0x2828211A),
  gridLine = Color(0x0B28211A),
  bookBoardFront = Color(0xFFFDFBF5),
  bookBoardSpine = Color(0xFFEFE7D7),
  bookPageTop = Color(0xFFE5DAC6),
  bookEdge = Color(0xFFD0C2AB),
  bookShadow = Color(0x1828211A),
  primaryButtonBg = Color(0xFF3A2D21),
  primaryButtonFg = Color(0xFFFAF6EE),
  statusOk = Color(0xFF2F6D48),
  statusWarn = Color(0xFF93661A),
  statusError = Color(0xFF9C3831),
)

/** 青瓷松烟：清雅青灰工作室纸 + 松烟深绿墨 */
val SageStudioPalette = ArchivePalette(
  isDark = false,
  background = Color(0xFFECF0EA),
  backgroundEdge = Color(0xFFDFE6DC),
  surface = Color(0xFFF6F8F4),
  surfaceRaised = Color(0xFFDFE6DC),
  surfaceSubtle = Color(0xFFE5ECE2),
  inkPrimary = Color(0xFF19241D),
  inkSecondary = Color(0xFF4B5C51),
  inkMuted = Color(0xFF708276),
  hairline = Color(0x1619241D),
  borderStrong = Color(0x2619241D),
  gridLine = Color(0x0A19241D),
  bookBoardFront = Color(0xFFFAFBF9),
  bookBoardSpine = Color(0xFFE6ECE4),
  bookPageTop = Color(0xFFDCE4D9),
  bookEdge = Color(0xFFC3CEC0),
  bookShadow = Color(0x1619241D),
  primaryButtonBg = Color(0xFF21362A),
  primaryButtonFg = Color(0xFFF4F7F3),
  statusOk = Color(0xFF266C46),
  statusWarn = Color(0xFF8A671F),
  statusError = Color(0xFF983838),
)

/** 雾蓝晒图：建筑硫酸冷灰纸 + 靛炭墨 */
val MistSlatePalette = ArchivePalette(
  isDark = false,
  background = Color(0xFFECEFF3),
  backgroundEdge = Color(0xFFDFE5EC),
  surface = Color(0xFFF7F9FB),
  surfaceRaised = Color(0xFFDFE5EC),
  surfaceSubtle = Color(0xFFE5EAF0),
  inkPrimary = Color(0xFF161E29),
  inkSecondary = Color(0xFF4A5666),
  inkMuted = Color(0xFF6F7D8F),
  hairline = Color(0x16161E29),
  borderStrong = Color(0x26161E29),
  gridLine = Color(0x0B161E29),
  bookBoardFront = Color(0xFFFBFCFE),
  bookBoardSpine = Color(0xFFE7ECF2),
  bookPageTop = Color(0xFFDCE3EC),
  bookEdge = Color(0xFFC2CCD8),
  bookShadow = Color(0x17161E29),
  primaryButtonBg = Color(0xFF1F2D3F),
  primaryButtonFg = Color(0xFFF5F8FB),
  statusOk = Color(0xFF2A6F55),
  statusWarn = Color(0xFF8C691E),
  statusError = Color(0xFF9C3A3E),
)

/** 子夜靛蓝：深夜书房普鲁士蓝 + 月白字 */
val MidnightPrussianPalette = ArchivePalette(
  isDark = true,
  background = Color(0xFF0F141C),
  backgroundEdge = Color(0xFF0A0E14),
  surface = Color(0xFF161E29),
  surfaceRaised = Color(0xFF1F2A38),
  surfaceSubtle = Color(0xFF1A2330),
  inkPrimary = Color(0xFFE3E9F2),
  inkSecondary = Color(0xFF9BA8BA),
  inkMuted = Color(0xFF6F7E93),
  hairline = Color(0x1BE3E9F2),
  borderStrong = Color(0x2EE3E9F2),
  gridLine = Color(0x0CE3E9F2),
  bookBoardFront = Color(0xFF202B3A),
  bookBoardSpine = Color(0xFF18212E),
  bookPageTop = Color(0xFF2A3648),
  bookEdge = Color(0xFF39485D),
  bookShadow = Color(0x60000000),
  primaryButtonBg = Color(0xFFDCE5F2),
  primaryButtonFg = Color(0xFF0F141C),
  statusOk = Color(0xFF5AB68B),
  statusWarn = Color(0xFFD0A750),
  statusError = Color(0xFFD87074),
)

/** 墨松护眼：低对比深森林绿 + 柔白纸墨 */
val ForestNightPalette = ArchivePalette(
  isDark = true,
  background = Color(0xFF101713),
  backgroundEdge = Color(0xFF0B100D),
  surface = Color(0xFF17211B),
  surfaceRaised = Color(0xFF202E26),
  surfaceSubtle = Color(0xFF1B2720),
  inkPrimary = Color(0xFFE3EBE4),
  inkSecondary = Color(0xFF9BABA0),
  inkMuted = Color(0xFF6F8074),
  hairline = Color(0x1BE3EBE4),
  borderStrong = Color(0x2CE3EBE4),
  gridLine = Color(0x0BE3EBE4),
  bookBoardFront = Color(0xFF212F27),
  bookBoardSpine = Color(0xFF19241E),
  bookPageTop = Color(0xFF2B3B31),
  bookEdge = Color(0xFF3B4F43),
  bookShadow = Color(0x5E000000),
  primaryButtonBg = Color(0xFFDDE8DF),
  primaryButtonFg = Color(0xFF101713),
  statusOk = Color(0xFF62BF8A),
  statusWarn = Color(0xFFCBA652),
  statusError = Color(0xFFD5726E),
)

/** 胡桃暖夜：深焙木质咖啡底 + 羊皮暖白 */
val EspressoAmberPalette = ArchivePalette(
  isDark = true,
  background = Color(0xFF181411),
  backgroundEdge = Color(0xFF110E0B),
  surface = Color(0xFF221C17),
  surfaceRaised = Color(0xFF2D251F),
  surfaceSubtle = Color(0xFF27201A),
  inkPrimary = Color(0xFFF0E8DC),
  inkSecondary = Color(0xFFB5A796),
  inkMuted = Color(0xFF877A6B),
  hairline = Color(0x1BF0E8DC),
  borderStrong = Color(0x2EF0E8DC),
  gridLine = Color(0x0BF0E8DC),
  bookBoardFront = Color(0xFF2F2620),
  bookBoardSpine = Color(0xFF251E18),
  bookPageTop = Color(0xFF3B3028),
  bookEdge = Color(0xFF4D4036),
  bookShadow = Color(0x60000000),
  primaryButtonBg = Color(0xFFEBDCCB),
  primaryButtonFg = Color(0xFF181411),
  statusOk = Color(0xFF63B381),
  statusWarn = Color(0xFFD6A854),
  statusError = Color(0xFFD77269),
)

fun paletteForPreset(preset: ArchiveThemePreset): ArchivePalette = when (preset) {
  ArchiveThemePreset.PAPER_MONO -> LightArchivePalette
  ArchiveThemePreset.WARM_LINEN -> WarmLinenPalette
  ArchiveThemePreset.SAGE_STUDIO -> SageStudioPalette
  ArchiveThemePreset.MIST_SLATE -> MistSlatePalette
  ArchiveThemePreset.CHARCOAL_INK -> DarkArchivePalette
  ArchiveThemePreset.MIDNIGHT_PRUSSIAN -> MidnightPrussianPalette
  ArchiveThemePreset.FOREST_NIGHT -> ForestNightPalette
  ArchiveThemePreset.ESPRESSO_AMBER -> EspressoAmberPalette
}
