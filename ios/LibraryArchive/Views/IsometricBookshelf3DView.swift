import SwiftUI
import UIKit

// MARK: - 3D 等轴测立体交互书架（1:1 复刻 Android IsometricBookshelf3D + ProMotion 120Hz 物理弹簧）

struct IsometricBookshelf3DView: View {
    let books: [BookItem]
    let selectedIndex: Int
    let palette: ArchivePalette
    var height: CGFloat = 348
    var emptyTitle: String = "暂无馆藏书籍"
    var emptyHint: String = "可通过全网搜索或导入本地文件添加"
    let onSelectIndex: (Int) -> Void
    let onOpenBook: (BookItem) -> Void

    var body: some View {
        if books.isEmpty {
            VStack(spacing: 6) {
                Text(emptyTitle)
                    .font(.system(size: 14.5, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                Text(emptyHint)
                    .font(.system(size: 12))
                    .foregroundColor(palette.inkMuted)
                    .multilineTextAlignment(.center)
            }
            .padding(.horizontal, 28)
            .padding(.vertical, 24)
            .background(palette.surface.opacity(0.76))
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(palette.hairline, lineWidth: 0.8)
            )
            .padding(.horizontal, 16)
            .frame(maxWidth: .infinity)
            .frame(height: height)
        } else {
            IsometricShelfRepresentable(
                books: books,
                selectedIndex: max(0, min(books.count - 1, selectedIndex)),
                palette: palette,
                onSelectIndex: onSelectIndex,
                onOpenBook: onOpenBook
            )
            .frame(maxWidth: .infinity)
            .frame(height: height)
        }
    }
}

private struct IsometricShelfRepresentable: UIViewRepresentable {
    let books: [BookItem]
    let selectedIndex: Int
    let palette: ArchivePalette
    let onSelectIndex: (Int) -> Void
    let onOpenBook: (BookItem) -> Void

    func makeUIView(context: Context) -> IsometricShelfCanvasUIView {
        let view = IsometricShelfCanvasUIView()
        view.backgroundColor = .clear
        view.isOpaque = false
        view.clipsToBounds = true
        view.onSelectIndex = onSelectIndex
        view.onOpenBook = onOpenBook
        view.apply(books: books, selectedIndex: selectedIndex, palette: palette)
        return view
    }

    func updateUIView(_ uiView: IsometricShelfCanvasUIView, context: Context) {
        uiView.onSelectIndex = onSelectIndex
        uiView.onOpenBook = onOpenBook
        uiView.apply(books: books, selectedIndex: selectedIndex, palette: palette)
    }
}

private struct RenderedBookHit {
    let virtualSlot: Int
    let bookIndex: Int
    let isPrimary: Bool
    let frame: CGRect
}

private final class DisplayLinkProxy: NSObject {
    weak var target: IsometricShelfCanvasUIView?
    init(target: IsometricShelfCanvasUIView) { self.target = target }
    @objc func tick(_ link: CADisplayLink) { target?.stepSpring(link) }
}

private final class IsometricShelfCanvasUIView: UIView, UIGestureRecognizerDelegate {
    var onSelectIndex: ((Int) -> Void)?
    var onOpenBook: ((BookItem) -> Void)?

    private var books: [BookItem] = []
    private var bookIdsSignature: [String] = []
    private var safeSelected: Int = 0
    private var palette: ArchivePalette = ArchiveThemePreset.paperMono.palette

    // 连续滚动位置与二阶弹簧物理状态
    private var scrollPos: CGFloat = 0
    private var targetPos: CGFloat = 0
    private var springVelocity: CGFloat = 0
    private var isDragging: Bool = false
    private var isAnimatingSpring: Bool = false
    private var lastTickSlot: Int = 0
    private var lastFrameTimestamp: CFTimeInterval = 0

    private var hitTargets: [RenderedBookHit] = []
    private var displayLink: CADisplayLink?
    private var prefetchTask: Task<Void, Never>?
    private let haptics = UISelectionFeedbackGenerator()

    private var loopMode: Bool { books.count >= 5 }

    override init(frame: CGRect) {
        super.init(frame: frame)
        setupGestures()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        setupGestures()
    }

    deinit {
        stopDisplayLink()
        prefetchTask?.cancel()
    }

    override func willMove(toWindow newWindow: UIWindow?) {
        super.willMove(toWindow: newWindow)
        if newWindow == nil {
            stopDisplayLink()
            prefetchTask?.cancel()
        }
    }

    private func setupGestures() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        addGestureRecognizer(pan)

        let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
        tap.require(toFail: pan)
        addGestureRecognizer(tap)
    }

    // 仅在水平拖动为主时抢占手势，纵向滑动丝滑放行给外层 ScrollView
    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        if let pan = gestureRecognizer as? UIPanGestureRecognizer {
            let v = pan.velocity(in: self)
            return abs(v.x) > abs(v.y) * 0.9
        }
        return true
    }

    func apply(books newBooks: [BookItem], selectedIndex: Int, palette newPalette: ArchivePalette) {
        let newIds = newBooks.map(\.id)
        let listChanged = newIds != bookIdsSignature
        self.books = newBooks
        self.palette = newPalette

        let count = newBooks.count
        let clampedSelected = count > 0 ? max(0, min(count - 1, selectedIndex)) : 0

        if listChanged {
            self.bookIdsSignature = newIds
            self.safeSelected = clampedSelected
            self.scrollPos = CGFloat(clampedSelected)
            self.targetPos = CGFloat(clampedSelected)
            self.springVelocity = 0
            self.isAnimatingSpring = false
            stopDisplayLink()
            prefetchCovers(for: newBooks)
            setNeedsDisplay()
            return
        }

        if clampedSelected != self.safeSelected && !isDragging {
            self.safeSelected = clampedSelected
            let dest = shortestVirtualTarget(for: clampedSelected, from: scrollPos, count: count)
            if abs(dest - scrollPos) > 0.002 {
                animateSpring(to: dest, initialVelocity: 0)
            }
        }
        setNeedsDisplay()
    }

    private func prefetchCovers(for items: [BookItem]) {
        prefetchTask?.cancel()
        prefetchTask = Task { [weak self] in
            // 优先加载焦点附近封面，随后继续补齐其余全部书目（移除 24 本硬截断）
            let center = max(0, min(items.count - 1, self?.safeSelected ?? 0))
            let indices = Array(0..<items.count).sorted { abs($0 - center) < abs($1 - center) }
            for idx in indices {
                if Task.isCancelled { return }
                let book = items[idx]
                if let lp = book.coverFilePath, !lp.isEmpty {
                    continue
                }
                guard let url = book.coverUrl, !url.isEmpty else { continue }
                if ArchiveImageLoader.cachedImage(for: url) != nil { continue }
                if await ArchiveImageLoader.fetchImage(urlString: url, referer: book.coverReferer) != nil {
                    await MainActor.run { [weak self] in
                        self?.setNeedsDisplay()
                    }
                }
            }
        }
    }

    // MARK: - 手势与 120Hz 阻尼弹簧

    @objc private func handlePan(_ pan: UIPanGestureRecognizer) {
        let count = books.count
        guard count > 0 else { return }

        switch pan.state {
        case .began:
            isDragging = true
            isAnimatingSpring = false
            stopDisplayLink()
            springVelocity = 0
            lastTickSlot = Int(round(scrollPos))
            haptics.prepare()

        case .changed:
            let translation = pan.translation(in: self)
            pan.setTranslation(.zero, in: self)
            let stepPt: CGFloat = count <= 2 ? 120.0 : 46.0
            let next = scrollPos - translation.x / stepPt
            let clamped = loopMode ? next : max(-0.32, min(CGFloat(count - 1) + 0.32, next))
            scrollPos = clamped
            targetPos = clamped

            let nearest = Int(round(clamped))
            if nearest != lastTickSlot {
                lastTickSlot = nearest
                haptics.selectionChanged()
                let realIdx = Self.positiveMod(nearest, count)
                if realIdx != safeSelected {
                    safeSelected = realIdx
                    onSelectIndex?(realIdx)
                }
            }
            setNeedsDisplay()

        case .ended, .cancelled, .failed:
            isDragging = false
            let vx = pan.velocity(in: self).x
            let inertiaSlots: CGFloat
            if abs(vx) < 220 {
                inertiaSlots = 0
            } else {
                inertiaSlots = max(-5.5, min(5.5, -vx / 460.0))
            }
            let rawTarget = Int(round(scrollPos + inertiaSlots))
            let finalVirtual = loopMode ? rawTarget : max(0, min(count - 1, rawTarget))
            let realIdx = Self.positiveMod(finalVirtual, count)
            safeSelected = realIdx
            onSelectIndex?(realIdx)
            let stepPt: CGFloat = count <= 2 ? 120.0 : 46.0
            animateSpring(to: CGFloat(finalVirtual), initialVelocity: -vx / stepPt * 0.35)

        default:
            break
        }
    }

    @objc private func handleTap(_ tap: UITapGestureRecognizer) {
        guard !books.isEmpty else { return }
        let pt = tap.location(in: self)
        guard let hit = hitTargets.reversed().first(where: { $0.frame.contains(pt) }) else { return }

        if hit.isPrimary && hit.bookIndex == safeSelected {
            if hit.bookIndex < books.count {
                onOpenBook?(books[hit.bookIndex])
            }
        } else {
            haptics.selectionChanged()
            safeSelected = hit.bookIndex
            onSelectIndex?(hit.bookIndex)
            animateSpring(to: CGFloat(hit.virtualSlot), initialVelocity: 0)
        }
    }

    private func animateSpring(to dest: CGFloat, initialVelocity: CGFloat) {
        targetPos = dest
        springVelocity = initialVelocity
        isAnimatingSpring = true
        startDisplayLink()
    }

    private func startDisplayLink() {
        if displayLink != nil { return }
        lastFrameTimestamp = CACurrentMediaTime()
        let link = CADisplayLink(target: DisplayLinkProxy(target: self), selector: #selector(DisplayLinkProxy.tick(_:)))
        link.add(to: .main, forMode: .common)
        displayLink = link
    }

    private func stopDisplayLink() {
        displayLink?.invalidate()
        displayLink = nil
    }

    fileprivate func stepSpring(_ link: CADisplayLink) {
        guard isAnimatingSpring else {
            stopDisplayLink()
            return
        }
        let now = link.timestamp
        let dt = CGFloat(min(0.032, max(0.004, now - lastFrameTimestamp)))
        lastFrameTimestamp = now

        // 欠阻尼二阶弹簧（与 Android dampingRatio=0.84, stiffness~200 对齐）
        let stiffness: CGFloat = 195.0
        let damping: CGFloat = 23.5
        let displacement = scrollPos - targetPos
        let accel = -stiffness * displacement - damping * springVelocity
        springVelocity += accel * dt
        scrollPos += springVelocity * dt

        if abs(scrollPos - targetPos) < 0.0015 && abs(springVelocity) < 0.015 {
            scrollPos = targetPos
            springVelocity = 0
            isAnimatingSpring = false
            stopDisplayLink()
        }
        setNeedsDisplay()
    }

    private func shortestVirtualTarget(for targetMod: Int, from current: CGFloat, count: Int) -> CGFloat {
        guard count > 0 else { return 0 }
        if !loopMode { return CGFloat(targetMod) }
        let rounded = Int(round(current))
        let currentMod = Self.positiveMod(rounded, count)
        var delta = targetMod - currentMod
        if delta > count / 2 { delta -= count }
        if delta < -count / 2 { delta += count }
        return CGFloat(rounded + delta)
    }

    // MARK: - CoreGraphics 1:1 像素级绘制（对齐 Android IsometricBookshelf3D.kt）

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext(), !books.isEmpty else { return }
        hitTargets.removeAll(keepingCapacity: true)

        let count = books.count
        let pos = scrollPos
        let canvasW = rect.width
        let canvasH = rect.height

        let scale: CGFloat = count == 1 ? 1.08 : (count == 2 ? 1.03 : 1.0)
        let spineW: CGFloat = 20.5 * scale
        let coverW: CGFloat = 96.0 * scale
        let bookH: CGFloat = 226.0 * scale
        let spineDrop: CGFloat = 4.0 * scale
        let coverRise: CGFloat = 38.0 * scale
        let maxLift: CGFloat = 60.0 * scale

        let baseBottomY = canvasH * 0.91
        let baseTopY = baseBottomY - bookH

        let baseCenterSlot = Int(floor(pos + 0.5))
        let slots: [Int] = loopMode ? Array((baseCenterSlot - 7)...(baseCenterSlot + 7)) : Array(0..<count)

        func activeWeight(_ slot: Int) -> CGFloat {
            let d = abs(CGFloat(slot) - pos)
            if d >= 1.05 { return 0 }
            let t = max(0, min(1, 1 - d / 1.05))
            return t * t * (3 - 2 * t)
        }

        let compactStep: CGFloat
        switch count {
        case 2: compactStep = spineW + coverW * 0.44
        case 3, 4: compactStep = spineW + coverW * 0.30
        default: compactStep = 38.5
        }
        let expandedStep = spineW + coverW + 4.0

        var xPositions: [Int: CGFloat] = [:]
        if count == 1 {
            xPositions[0] = (canvasW - (spineW + coverW)) * 0.5
        } else if count == 2 {
            let centerX = (canvasW - (spineW + coverW)) * 0.5
            let shift: CGFloat = 30.0
            xPositions[0] = centerX - shift * 0.35 + pos * shift * 0.65
            xPositions[1] = centerX + shift * 0.85 - pos * shift * 1.15
        } else if let firstSlot = slots.first, let lastSlot = slots.last {
            var rawX: [Int: CGFloat] = [firstSlot: 0]
            var acc: CGFloat = 0
            for i in 1..<slots.count {
                let prevSlot = slots[i - 1]
                let w = activeWeight(prevSlot)
                acc += compactStep + (expandedStep - compactStep) * w
                rawX[slots[i]] = acc
            }
            let floorSlot = max(firstSlot, min(lastSlot, Int(floor(pos))))
            let ceilSlot = max(firstSlot, min(lastSlot, floorSlot + 1))
            let frac = max(0, min(1, pos - CGFloat(floorSlot)))
            let anchorBookLeft = (rawX[floorSlot] ?? 0) * (1 - frac) + (rawX[ceilSlot] ?? 0) * frac
            let targetCenterLeft = (canvasW - (spineW + coverW)) * 0.49
            let offsetX = targetCenterLeft - anchorBookLeft
            for (slot, rx) in rawX {
                xPositions[slot] = rx + offsetX
            }
        }

        let shadowBaseColor = UIColor(palette.bookShadow)
        let shadowBaseAlpha = shadowBaseColor.cgColor.alpha

        // 1. 柔和地面接触影
        for slot in slots {
            guard let x = xPositions[slot],
                  x + spineW + coverW >= -40, x <= canvasW + 40 else { continue }
            let w = activeWeight(slot)
            let alphaFactor: CGFloat = count == 1 ? 0.55 : (0.30 + 0.50 * w)
            let sy = baseBottomY + spineDrop + 5.0
            let spread = 8.0 + 18.0 * w

            let path = CGMutablePath()
            path.move(to: CGPoint(x: x + 2, y: baseBottomY + 2))
            path.addLine(to: CGPoint(x: x + spineW, y: sy))
            path.addLine(to: CGPoint(x: x + spineW + coverW + spread, y: sy - coverRise * 0.72 + 10.0))
            path.addLine(to: CGPoint(x: x + coverW + spread * 0.6, y: baseBottomY - coverRise * 0.72 + 6.0))
            path.closeSubpath()

            ctx.saveGState()
            let finalAlpha = max(0.03, min(0.35, shadowBaseAlpha * alphaFactor))
            ctx.setFillColor(shadowBaseColor.withAlphaComponent(finalAlpha).cgColor)
            ctx.addPath(path)
            ctx.fillPath()
            ctx.restoreGState()
        }

        // 2. Painter's algorithm：先画未浮出书墙，再按浮出权重从低到高画焦点卷
        let drawOrder: [Int]
        if count <= 2 {
            drawOrder = slots.sorted { activeWeight($0) < activeWeight($1) }
        } else {
            let grounded = slots.filter { activeWeight($0) <= 0.12 }
            let transitioning = slots.filter { activeWeight($0) > 0.12 }.sorted { activeWeight($0) < activeWeight($1) }
            drawOrder = grounded + transitioning
        }

        for slot in drawOrder {
            guard let x = xPositions[slot],
                  x + spineW + coverW >= -52, x <= canvasW + 52 else { continue }
            let bookIdx = Self.positiveMod(slot, count)
            let book = books[bookIdx]
            let w = activeWeight(slot)

            let liftY: CGFloat
            switch count {
            case 1: liftY = maxLift * 0.58
            case 2: liftY = w * maxLift * 1.10 - (1 - w) * 14.0
            default: liftY = w * maxLift
            }
            let topY = baseTopY - liftY

            let edgeDist = abs((x + spineW * 0.5) - canvasW * 0.5) / (canvasW * 0.56)
            let alpha: CGFloat = (loopMode && edgeDist > 0.82) ? max(0.28, min(1.0, 1.0 - (edgeDist - 0.82) * 2.2)) : 1.0

            let img: UIImage?
            if let lp = book.coverFilePath, !lp.isEmpty {
                img = UIImage(contentsOfFile: ArchiveImageLoader.resolveLocalImagePath(lp))
            } else {
                img = ArchiveImageLoader.cachedImage(for: book.coverUrl)
            }
            drawBookVolume(
                ctx: ctx,
                book: book,
                displayNumber: bookIdx + 1,
                image: img,
                x: x,
                y: topY,
                spineW: spineW,
                coverW: coverW,
                bookH: bookH,
                spineDrop: spineDrop,
                coverRise: coverRise,
                alpha: alpha,
                elevationWeight: w
            )

            let hitRight = x + spineW + ((w > 0.45 || count <= 2) ? coverW : max(14.0, compactStep - spineW))
            hitTargets.append(
                RenderedBookHit(
                    virtualSlot: slot,
                    bookIndex: bookIdx,
                    isPrimary: w > 0.55,
                    frame: CGRect(
                        x: x,
                        y: topY - coverRise,
                        width: hitRight - x,
                        height: bookH + spineDrop + coverRise
                    )
                )
            )
        }
    }

    private func drawBookVolume(
        ctx: CGContext,
        book: BookItem,
        displayNumber: Int,
        image: UIImage?,
        x: CGFloat,
        y: CGFloat,
        spineW: CGFloat,
        coverW: CGFloat,
        bookH: CGFloat,
        spineDrop: CGFloat,
        coverRise: CGFloat,
        alpha: CGFloat,
        elevationWeight: CGFloat
    ) {
        let frontFill = UIColor(palette.bookBoardFront).cgColor
        let spineFill = UIColor(palette.bookBoardSpine).cgColor
        let topFill = UIColor(palette.bookPageTop).cgColor
        let edgeStroke = UIColor(palette.bookEdge).cgColor
        let pageLineStroke = UIColor(palette.bookEdge).withAlphaComponent(0.55).cgColor
        let frameStroke = UIColor(palette.hairline).cgColor
        let placeholderFill = UIColor(palette.surfaceSubtle).cgColor
        let shadowColor = UIColor(palette.bookShadow)
        let inkPrimary = UIColor(palette.inkPrimary)
        let inkMuted = UIColor(palette.inkMuted)

        ctx.saveGState()
        if alpha < 0.99 {
            ctx.setAlpha(alpha)
        }

        // 0. 浮出卷柔和悬浮背影
        if elevationWeight > 0.08 {
            let offX = 2.0 + 5.0 * elevationWeight
            let offY = 4.0 + 9.0 * elevationWeight
            let liftPath = CGMutablePath()
            liftPath.move(to: CGPoint(x: x + spineW + offX, y: y + spineDrop + offY))
            liftPath.addLine(to: CGPoint(x: x + spineW + coverW + offX, y: y + spineDrop - coverRise + offY))
            liftPath.addLine(to: CGPoint(x: x + spineW + coverW + offX, y: y + spineDrop - coverRise + bookH + offY))
            liftPath.addLine(to: CGPoint(x: x + spineW + offX, y: y + spineDrop + bookH + offY))
            liftPath.closeSubpath()

            let liftAlpha = ((palette.isDark ? 0.36 : 0.10) * elevationWeight)
            ctx.setFillColor(shadowColor.withAlphaComponent(liftAlpha).cgColor)
            ctx.addPath(liftPath)
            ctx.fillPath()
        }

        // 1. 顶部斜切纸页厚度面
        let topPath = CGMutablePath()
        topPath.move(to: CGPoint(x: x, y: y))
        topPath.addLine(to: CGPoint(x: x + coverW, y: y - coverRise))
        topPath.addLine(to: CGPoint(x: x + spineW + coverW, y: y + spineDrop - coverRise))
        topPath.addLine(to: CGPoint(x: x + spineW, y: y + spineDrop))
        topPath.closeSubpath()

        ctx.setFillColor(topFill)
        ctx.addPath(topPath)
        ctx.fillPath()

        ctx.setStrokeColor(pageLineStroke)
        ctx.setLineWidth(0.55)
        for ratio: CGFloat in [0.34, 0.67] {
            let sx = x + spineW * ratio
            let sy = y + spineDrop * ratio
            ctx.move(to: CGPoint(x: sx, y: sy))
            ctx.addLine(to: CGPoint(x: sx + coverW, y: sy - coverRise))
            ctx.strokePath()
        }

        ctx.setStrokeColor(edgeStroke)
        ctx.setLineWidth(0.85)
        ctx.setLineJoin(.round)
        ctx.addPath(topPath)
        ctx.strokePath()

        // 2. 右侧向上倾斜正面（精准仿射斜切变换）
        ctx.saveGState()
        let frontSkewY = -coverRise / coverW
        let frontTransform = CGAffineTransform(a: 1, b: frontSkewY, c: 0, d: 1, tx: x + spineW, ty: y + spineDrop)
        ctx.concatenate(frontTransform)

        let frontRect = CGRect(x: 0, y: 0, width: coverW, height: bookH)
        ctx.setFillColor(frontFill)
        ctx.fill(frontRect)

        let padX = coverW * 0.056
        let heightRatio = bookH / 226.0
        let metaFont = UIFont.monospacedSystemFont(ofSize: 8.2 * heightRatio, weight: .regular)
        let metaAttrs: [NSAttributedString.Key: Any] = [.font: metaFont, .foregroundColor: inkMuted]
        let topMetaY = bookH * 0.042

        UIGraphicsPushContext(ctx)
        NSString(format: "NO.%03d", displayNumber).draw(at: CGPoint(x: padX, y: topMetaY), withAttributes: metaAttrs)
        if book.mediaType == .comic {
            let tag = "CM" as NSString
            let sz = tag.size(withAttributes: metaAttrs)
            tag.draw(at: CGPoint(x: coverW - padX - sz.width, y: topMetaY), withAttributes: metaAttrs)
        }

        // 内嵌彩色封面窗口
        let artRect = CGRect(
            x: padX,
            y: bookH * 0.118,
            width: coverW - padX * 2,
            height: bookH * (0.888 - 0.118)
        )
        let artPath = UIBezierPath(roundedRect: artRect, cornerRadius: 2.2)

        if let img = image, img.size.width > 0, img.size.height > 0 {
            ctx.saveGState()
            artPath.addClip()
            let drawRect = aspectFillRect(imageSize: img.size, in: artRect)
            img.draw(in: drawRect)
            ctx.restoreGState()
        } else {
            ctx.setFillColor(placeholderFill)
            artPath.fill()
            let pFont = UIFont.systemFont(ofSize: 10.2 * heightRatio, weight: .semibold)
            let pPara = NSMutableParagraphStyle()
            pPara.alignment = .center
            let pAttrs: [NSAttributedString.Key: Any] = [
                .font: pFont,
                .foregroundColor: inkPrimary,
                .paragraphStyle: pPara
            ]
            let shortTitle = String(book.title.prefix(8)) as NSString
            let textBox = CGRect(x: artRect.minX + 4, y: artRect.midY - 14, width: artRect.width - 8, height: 32)
            shortTitle.draw(in: textBox, withAttributes: pAttrs)
        }

        ctx.setStrokeColor(frameStroke)
        ctx.setLineWidth(0.65)
        artPath.stroke()

        // 底部馆藏编号 NV-/CM-
        let codeFont = UIFont.monospacedSystemFont(ofSize: 8.0 * heightRatio, weight: .regular)
        let codePara = NSMutableParagraphStyle()
        codePara.alignment = .center
        let codeAttrs: [NSAttributedString.Key: Any] = [
            .font: codeFont,
            .foregroundColor: inkMuted,
            .paragraphStyle: codePara
        ]
        (book.catalogCode as NSString).draw(
            in: CGRect(x: 0, y: bookH * 0.905, width: coverW, height: 14),
            withAttributes: codeAttrs
        )
        UIGraphicsPopContext()

        // 未选中环境遮蔽
        let aoFactor = max(0, min(1, 1 - elevationWeight))
        if aoFactor > 0.05 {
            let aoAlpha = (palette.isDark ? 0.24 : 0.07) * aoFactor
            ctx.setFillColor(shadowColor.withAlphaComponent(aoAlpha).cgColor)
            ctx.fill(frontRect)
        }

        ctx.setStrokeColor(edgeStroke)
        ctx.setLineWidth(0.85)
        ctx.stroke(frontRect)
        ctx.restoreGState()

        // 3. 左侧竖排书脊面
        ctx.saveGState()
        let spineSkewY = spineDrop / spineW
        let spineTransform = CGAffineTransform(a: 1, b: spineSkewY, c: 0, d: 1, tx: x, ty: y)
        ctx.concatenate(spineTransform)

        let spineRect = CGRect(x: 0, y: 0, width: spineW, height: bookH)
        ctx.setFillColor(spineFill)
        ctx.fill(spineRect)

        let spineScale = bookH / 222.0
        UIGraphicsPushContext(ctx)

        let idxFont = UIFont.monospacedSystemFont(ofSize: 8.4 * spineScale, weight: .regular)
        let idxPara = NSMutableParagraphStyle()
        idxPara.alignment = .center
        let idxAttrs: [NSAttributedString.Key: Any] = [
            .font: idxFont,
            .foregroundColor: inkMuted,
            .paragraphStyle: idxPara
        ]
        NSString(format: "%02d", displayNumber).draw(
            in: CGRect(x: 0, y: bookH * 0.055, width: spineW, height: 14),
            withAttributes: idxAttrs
        )

        drawVerticalSpineTitle(
            ctx: ctx,
            title: book.title,
            centerX: spineW * 0.5,
            topY: bookH * 0.175,
            bottomY: bookH * 0.875,
            fontSize: 9.0 * spineScale,
            color: inkPrimary
        )
        UIGraphicsPopContext()

        // 书脊底部招牌小圆孔 ○
        let r = 2.2 * spineScale
        let circleRect = CGRect(x: spineW * 0.5 - r, y: bookH * 0.936 - r, width: r * 2, height: r * 2)
        ctx.setStrokeColor(inkMuted.withAlphaComponent(0.85).cgColor)
        ctx.setLineWidth(0.85)
        ctx.strokeEllipse(in: circleRect)

        ctx.setStrokeColor(edgeStroke)
        ctx.setLineWidth(0.85)
        ctx.stroke(spineRect)
        ctx.restoreGState()

        ctx.restoreGState()
    }

    private func drawVerticalSpineTitle(
        ctx: CGContext,
        title: String,
        centerX: CGFloat,
        topY: CGFloat,
        bottomY: CGFloat,
        fontSize: CGFloat,
        color: UIColor
    ) {
        let font = UIFont.systemFont(ofSize: fontSize, weight: .regular)
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color]
        let lineAdvance = fontSize * 1.18
        let availH = max(lineAdvance, bottomY - topY)
        let maxChars = max(3, Int(availH / lineAdvance))

        let clean = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let chars: [Character]
        if clean.count > maxChars {
            chars = Array(clean.prefix(maxChars - 1)) + ["…"]
        } else {
            chars = Array(clean)
        }

        let totalH = CGFloat(chars.count) * lineAdvance
        var cursorY = topY + max(0, (availH - totalH) * 0.42)

        for ch in chars {
            let scalarVal = ch.unicodeScalars.first?.value ?? 0
            let isAscii = scalarVal >= 0x20 && scalarVal <= 0x7E
            if ch == "…" || isAscii || ch == "（" || ch == "）" {
                let s = (ch == "…" ? "..." : String(ch)) as NSString
                let sz = s.size(withAttributes: attrs)
                ctx.saveGState()
                ctx.translateBy(x: centerX, y: cursorY + lineAdvance * 0.5)
                ctx.rotate(by: .pi / 2)
                s.draw(at: CGPoint(x: -sz.width * 0.5, y: -sz.height * 0.5), withAttributes: attrs)
                ctx.restoreGState()
            } else if ch == "：" || ch == ":" {
                let midY = cursorY + lineAdvance * 0.5
                let dotR = fontSize * 0.085
                ctx.setFillColor(color.cgColor)
                ctx.fillEllipse(in: CGRect(x: centerX - dotR, y: midY - fontSize * 0.14 - dotR, width: dotR * 2, height: dotR * 2))
                ctx.fillEllipse(in: CGRect(x: centerX - dotR, y: midY + fontSize * 0.14 - dotR, width: dotR * 2, height: dotR * 2))
            } else if ch == "·" {
                let midY = cursorY + lineAdvance * 0.5
                let dotR = fontSize * 0.095
                ctx.setFillColor(color.cgColor)
                ctx.fillEllipse(in: CGRect(x: centerX - dotR, y: midY - dotR, width: dotR * 2, height: dotR * 2))
            } else {
                let s = String(ch) as NSString
                let sz = s.size(withAttributes: attrs)
                s.draw(at: CGPoint(x: centerX - sz.width * 0.5, y: cursorY + (lineAdvance - sz.height) * 0.5), withAttributes: attrs)
            }
            cursorY += lineAdvance
        }
    }

    private func aspectFillRect(imageSize: CGSize, in target: CGRect) -> CGRect {
        let srcRatio = imageSize.width / max(1, imageSize.height)
        let dstRatio = target.width / max(1, target.height)
        if srcRatio > dstRatio {
            let h = target.height
            let w = h * srcRatio
            return CGRect(x: target.midX - w * 0.5, y: target.minY, width: w, height: h)
        } else {
            let w = target.width
            let h = w / srcRatio
            return CGRect(x: target.minX, y: target.midY - h * 0.5, width: w, height: h)
        }
    }

    private static func positiveMod(_ value: Int, _ mod: Int) -> Int {
        guard mod > 0 else { return 0 }
        let r = value % mod
        return r < 0 ? r + mod : r
    }
}

// MARK: - 3D 书架下方无框建筑级信息栏（1:1 复刻 Android SelectedBookMetaBar）

struct SelectedBookMetaBarView: View {
    let book: BookItem?
    let currentIndex: Int
    let totalCount: Int
    let palette: ArchivePalette
    var showSynopsis: Bool = false
    let onPrevious: () -> Void
    let onNext: () -> Void
    let onOpenBook: (BookItem) -> Void

    var body: some View {
        if let active = book {
            VStack(spacing: 4) {
                Button { onOpenBook(active) } label: {
                    HStack(alignment: .center, spacing: 12) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(active.title)
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                            Text("\(active.author.isEmpty ? "佚名" : active.author) · \(active.status.isEmpty ? "连载中" : active.status)")
                                .font(.system(size: 12))
                                .foregroundColor(palette.inkMuted)
                                .lineLimit(1)
                            if showSynopsis && !active.description.isEmpty {
                                Text(active.description)
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkMuted.opacity(0.85))
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                        Image(systemName: "arrow.up.right")
                            .font(.system(size: 17, weight: .medium))
                            .foregroundColor(palette.inkPrimary)
                            .frame(width: 40, height: 40)
                            .background(palette.surface.opacity(0.6))
                            .clipShape(Circle())
                    }
                    .padding(.vertical, 4)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .id(active.id)
                .transition(.opacity.combined(with: .offset(y: 6)))
                .animation(.easeOut(duration: 0.2), value: active.id)

                if totalCount > 1 {
                    HStack(spacing: 6) {
                        Spacer()
                        Button(action: onPrevious) {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 34, height: 34)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)

                        Text(String(format: "%02d  /  %02d", currentIndex + 1, totalCount))
                            .font(.system(size: 11.5, design: .monospaced))
                            .monospacedDigit()
                            .foregroundColor(palette.inkSecondary)

                        Button(action: onNext) {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 34, height: 34)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 16)
        }
    }
}

// MARK: - Android 统一分区标题头（ArchiveSectionHeader 1:1 复刻）

struct ArchiveSectionHeaderView<Trailing: View>: View {
    let indexLabel: String
    let title: String
    let palette: ArchivePalette
    @ViewBuilder let trailing: () -> Trailing

    init(
        indexLabel: String = "",
        title: String,
        palette: ArchivePalette,
        @ViewBuilder trailing: @escaping () -> Trailing = { EmptyView() }
    ) {
        self.indexLabel = indexLabel
        self.title = title
        self.palette = palette
        self.trailing = trailing
    }

    var body: some View {
        HStack(alignment: .bottom, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                if !indexLabel.isEmpty {
                    Text(indexLabel)
                        .font(.system(size: 10.5, weight: .regular, design: .monospaced))
                        .foregroundColor(palette.inkMuted)
                }
                Text(title)
                    .font(.system(size: 20, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
            }
            Spacer()
            trailing()
        }
        .padding(.horizontal, 16)
    }
}
