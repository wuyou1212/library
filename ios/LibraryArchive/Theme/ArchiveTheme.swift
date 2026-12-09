import SwiftUI

/// 图书馆（Library Archive）8 套低饱和档案美学主题预设（与 Android 版色彩体系完全对齐）
enum ArchiveThemePreset: String, CaseIterable, Codable, Identifiable {
    case paperMono = "PAPER_MONO"
    case warmLinen = "WARM_LINEN"
    case sageStudio = "SAGE_STUDIO"
    case slateMist = "SLATE_MIST"
    case roseParchment = "ROSE_PARCHMENT"
    case charcoalInk = "CHARCOAL_INK"
    case espressoNight = "ESPRESSO_NIGHT"
    case midnightPrussian = "MIDNIGHT_PRUSSIAN"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .paperMono: return "素笺纸白"
        case .warmLinen: return "旧书宣纸"
        case .sageStudio: return "青瓷松烟"
        case .slateMist: return "静岚冷灰"
        case .roseParchment: return "绯霞藏纸"
        case .charcoalInk: return "炭墨暗夜"
        case .espressoNight: return "胡桃深焙"
        case .midnightPrussian: return "子夜靛蓝"
        }
    }

    var isDark: Bool {
        switch self {
        case .charcoalInk, .espressoNight, .midnightPrussian: return true
        default: return false
        }
    }

    var palette: ArchivePalette {
        switch self {
        case .paperMono:
            return ArchivePalette(
                background: Color(hex: 0xF5F4F0),
                surface: Color(hex: 0xFAF9F6),
                surfaceSubtle: Color(hex: 0xECEAE3),
                surfaceRaised: Color(hex: 0xFFFFFF),
                inkPrimary: Color(hex: 0x161614),
                inkSecondary: Color(hex: 0x4E4D47),
                inkMuted: Color(hex: 0x85837A),
                hairline: Color(hex: 0xE1DED5),
                borderStrong: Color(hex: 0xCFCBC0),
                primaryButtonBg: Color(hex: 0x181816),
                primaryButtonFg: Color(hex: 0xF8F7F4),
                statusOk: Color(hex: 0x2F6B48),
                statusWarn: Color(hex: 0x9A6B22),
                statusError: Color(hex: 0xA83A32),
                gridLine: Color(hex: 0x161614).opacity(0.035)
            )
        case .warmLinen:
            return ArchivePalette(
                background: Color(hex: 0xF2ECE1),
                surface: Color(hex: 0xF9F4EB),
                surfaceSubtle: Color(hex: 0xE7DFD0),
                surfaceRaised: Color(hex: 0xFFFBF3),
                inkPrimary: Color(hex: 0x241E17),
                inkSecondary: Color(hex: 0x5B4F41),
                inkMuted: Color(hex: 0x8F8271),
                hairline: Color(hex: 0xDDD3C2),
                borderStrong: Color(hex: 0xC8BBA6),
                primaryButtonBg: Color(hex: 0x2D241B),
                primaryButtonFg: Color(hex: 0xFAF5EC),
                statusOk: Color(hex: 0x3A6B4A),
                statusWarn: Color(hex: 0xA16921),
                statusError: Color(hex: 0xA93E35),
                gridLine: Color(hex: 0x241E17).opacity(0.038)
            )
        case .sageStudio:
            return ArchivePalette(
                background: Color(hex: 0xEDF1EC),
                surface: Color(hex: 0xF5F8F4),
                surfaceSubtle: Color(hex: 0xE1E8DF),
                surfaceRaised: Color(hex: 0xFBFDFB),
                inkPrimary: Color(hex: 0x17211A),
                inkSecondary: Color(hex: 0x48584D),
                inkMuted: Color(hex: 0x7A8B7F),
                hairline: Color(hex: 0xD3DDD1),
                borderStrong: Color(hex: 0xBAC8B8),
                primaryButtonBg: Color(hex: 0x1E2D23),
                primaryButtonFg: Color(hex: 0xF4F7F3),
                statusOk: Color(hex: 0x2B6F4C),
                statusWarn: Color(hex: 0x9A6B22),
                statusError: Color(hex: 0xA83A32),
                gridLine: Color(hex: 0x17211A).opacity(0.035)
            )
        case .slateMist:
            return ArchivePalette(
                background: Color(hex: 0xEEF0F2),
                surface: Color(hex: 0xF6F7F9),
                surfaceSubtle: Color(hex: 0xE3E6EA),
                surfaceRaised: Color(hex: 0xFFFFFF),
                inkPrimary: Color(hex: 0x181C21),
                inkSecondary: Color(hex: 0x4C545E),
                inkMuted: Color(hex: 0x808892),
                hairline: Color(hex: 0xD7DCE2),
                borderStrong: Color(hex: 0xC1C8D0),
                primaryButtonBg: Color(hex: 0x1E242B),
                primaryButtonFg: Color(hex: 0xF6F7F9),
                statusOk: Color(hex: 0x2E6C4D),
                statusWarn: Color(hex: 0x9B6B24),
                statusError: Color(hex: 0xAC3C34),
                gridLine: Color(hex: 0x181C21).opacity(0.035)
            )
        case .roseParchment:
            return ArchivePalette(
                background: Color(hex: 0xF4EEEB),
                surface: Color(hex: 0xFAF6F4),
                surfaceSubtle: Color(hex: 0xEAE1DC),
                surfaceRaised: Color(hex: 0xFFFDFC),
                inkPrimary: Color(hex: 0x261A18),
                inkSecondary: Color(hex: 0x5E4B47),
                inkMuted: Color(hex: 0x927E7A),
                hairline: Color(hex: 0xE0D4CE),
                borderStrong: Color(hex: 0xCCBDBA),
                primaryButtonBg: Color(hex: 0x33221F),
                primaryButtonFg: Color(hex: 0xFAF5F2),
                statusOk: Color(hex: 0x356A4A),
                statusWarn: Color(hex: 0x9D6924),
                statusError: Color(hex: 0xAF3931),
                gridLine: Color(hex: 0x261A18).opacity(0.035)
            )
        case .charcoalInk:
            return ArchivePalette(
                background: Color(hex: 0x131312),
                surface: Color(hex: 0x1B1B19),
                surfaceSubtle: Color(hex: 0x242421),
                surfaceRaised: Color(hex: 0x2A2A27),
                inkPrimary: Color(hex: 0xEAE8E1),
                inkSecondary: Color(hex: 0xB2AFA6),
                inkMuted: Color(hex: 0x7E7B73),
                hairline: Color(hex: 0x2E2E2A),
                borderStrong: Color(hex: 0x3F3E39),
                primaryButtonBg: Color(hex: 0xEAE8E1),
                primaryButtonFg: Color(hex: 0x141412),
                statusOk: Color(hex: 0x62B082),
                statusWarn: Color(hex: 0xD4A24E),
                statusError: Color(hex: 0xDF6A62),
                gridLine: Color.white.opacity(0.03)
            )
        case .espressoNight:
            return ArchivePalette(
                background: Color(hex: 0x16120F),
                surface: Color(hex: 0x201A16),
                surfaceSubtle: Color(hex: 0x29221D),
                surfaceRaised: Color(hex: 0x312822),
                inkPrimary: Color(hex: 0xEEE6DC),
                inkSecondary: Color(hex: 0xB8AA9B),
                inkMuted: Color(hex: 0x86786A),
                hairline: Color(hex: 0x342B24),
                borderStrong: Color(hex: 0x473B32),
                primaryButtonBg: Color(hex: 0xEEE6DC),
                primaryButtonFg: Color(hex: 0x171310),
                statusOk: Color(hex: 0x67B385),
                statusWarn: Color(hex: 0xD8A452),
                statusError: Color(hex: 0xE06D64),
                gridLine: Color.white.opacity(0.03)
            )
        case .midnightPrussian:
            return ArchivePalette(
                background: Color(hex: 0x0E131B),
                surface: Color(hex: 0x151C27),
                surfaceSubtle: Color(hex: 0x1D2634),
                surfaceRaised: Color(hex: 0x232E3F),
                inkPrimary: Color(hex: 0xE4EBF5),
                inkSecondary: Color(hex: 0xA4B2C6),
                inkMuted: Color(hex: 0x718197),
                hairline: Color(hex: 0x263244),
                borderStrong: Color(hex: 0x36465E),
                primaryButtonBg: Color(hex: 0xE4EBF5),
                primaryButtonFg: Color(hex: 0x0F151E),
                statusOk: Color(hex: 0x62B58A),
                statusWarn: Color(hex: 0xD8AA57),
                statusError: Color(hex: 0xE27068),
                gridLine: Color.white.opacity(0.03)
            )
        }
    }
}

struct ArchivePalette {
    let background: Color
    let surface: Color
    let surfaceSubtle: Color
    let surfaceRaised: Color
    let inkPrimary: Color
    let inkSecondary: Color
    let inkMuted: Color
    let hairline: Color
    let borderStrong: Color
    let primaryButtonBg: Color
    let primaryButtonFg: Color
    let statusOk: Color
    let statusWarn: Color
    let statusError: Color
    let gridLine: Color
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}

/// 档案微细方格背景（克制呈现纸墨质感）
struct ArchiveGridBackground<Content: View>: View {
    let palette: ArchivePalette
    let showGrid: Bool
    @ViewBuilder let content: () -> Content

    var body: some View {
        ZStack {
            palette.background.ignoresSafeArea()
            if showGrid {
                Canvas { context, size in
                    let step: CGFloat = 24
                    var path = Path()
                    var x: CGFloat = 0
                    while x <= size.width {
                        path.move(to: CGPoint(x: x, y: 0))
                        path.addLine(to: CGPoint(x: x, y: size.height))
                        x += step
                    }
                    var y: CGFloat = 0
                    while y <= size.height {
                        path.move(to: CGPoint(x: 0, y: y))
                        path.addLine(to: CGPoint(x: size.width, y: y))
                        y += step
                    }
                    context.stroke(path, with: .color(palette.gridLine), lineWidth: 0.5)
                }
                .ignoresSafeArea()
                .allowsHitTesting(false)
            }
            content()
        }
    }
}
