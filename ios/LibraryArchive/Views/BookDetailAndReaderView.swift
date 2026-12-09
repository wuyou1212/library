import AVFoundation
import SwiftUI

/// 书籍详情页 + 全网并发换源弹窗 + 沉浸式分页/滚动小说与条漫/翻页漫画阅读器
struct BookDetailView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let book: BookItem
    @Environment(\.dismiss) private var dismiss

    @State private var reverseOrder = false
    @State private var showAltSourceSheet = false
    @State private var showReader = false
    @State private var selectedChapterIdx: Int = 0
    @State private var tocFilterText: String = ""

    private var palette: ArchivePalette { vm.palette }
    private var currentBook: BookItem { vm.openedBook ?? book }
    private var displayedChapters: [ChapterItem] {
        let base = reverseOrder ? Array(vm.openedChapters.reversed()) : vm.openedChapters
        let q = tocFilterText.trimmingCharacters(in: .whitespacesAndNewlines)
        return q.isEmpty ? base : base.filter { $0.title.localizedCaseInsensitiveContains(q) }
    }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        headerMetaCard
                        synopsisSection
                        tocSection
                    }
                    .padding(16)
                }

                // 底部操作条（加入书架 / 开始阅读）
                HStack(spacing: 12) {
                    Button {
                        vm.toggleShelf(currentBook)
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: vm.isBookInShelf(currentBook) ? "checkmark" : "plus")
                            Text(vm.isBookInShelf(currentBook) ? "已在书架" : "加入书架")
                                .font(.system(size: 14.5, weight: .semibold))
                        }
                        .foregroundColor(palette.inkPrimary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 13)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.9))
                    }

                    Button {
                        if vm.openedChapters.isEmpty && !currentBook.isLocal {
                            showAltSourceSheet = true
                            vm.startAltSourceSearch(for: currentBook)
                        } else {
                            selectedChapterIdx = min(max(0, currentBook.lastChapterIndex), max(0, vm.openedChapters.count - 1))
                            vm.openReader(book: currentBook, chapterIndex: selectedChapterIdx)
                            showReader = true
                        }
                    } label: {
                        Text(vm.openedChapters.isEmpty && !currentBook.isLocal ? "全网换源" : (currentBook.lastChapterIndex > 0 ? "继续阅读" : "开始阅读"))
                            .font(.system(size: 14.5, weight: .semibold))
                            .foregroundColor(palette.primaryButtonFg)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(palette.primaryButtonBg)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(palette.surface.ignoresSafeArea(edges: .bottom))
                .overlay(Rectangle().frame(height: 0.6).foregroundColor(palette.hairline), alignment: .top)
            }
        }
        .navigationTitle(currentBook.catalogCode)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if !currentBook.isLocal {
                    Button {
                        vm.openWebAuth(title: currentBook.sourceName, url: currentBook.bookUrl, retrySourceUrl: currentBook.sourceId)
                    } label: {
                        Image(systemName: "globe")
                    }
                }
            }
        }
        .onAppear { vm.openBookDetail(book) }
        .sheet(isPresented: $showAltSourceSheet) {
            AltSourcePickerSheet(book: currentBook)
                .environmentObject(vm)
        }
        .fullScreenCover(isPresented: $showReader) {
            ArchiveReaderView()
                .environmentObject(vm)
        }
    }

    private var headerMetaCard: some View {
        HStack(alignment: .top, spacing: 14) {
            ArchiveCoverView(
                urlString: currentBook.coverUrl,
                referer: currentBook.coverReferer,
                title: currentBook.title,
                code: currentBook.catalogCode,
                badge: currentBook.mediaType.codePrefix,
                palette: palette,
                cornerRadius: 10
            )
            .frame(width: 98)

            VStack(alignment: .leading, spacing: 7) {
                Text(currentBook.title)
                    .font(.system(size: 19, weight: .bold))
                    .foregroundColor(palette.inkPrimary)
                    .lineLimit(2)
                Text(currentBook.author)
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundColor(palette.inkSecondary)
                Text("\(currentBook.mediaType.label) · \(currentBook.status)\(currentBook.wordCount.isEmpty ? "" : " · \(currentBook.wordCount)")")
                    .font(.system(size: 12))
                    .foregroundColor(palette.inkMuted)

                HStack(spacing: 8) {
                    Text("来源：\(currentBook.sourceName)")
                        .font(.system(size: 12))
                        .foregroundColor(palette.inkSecondary)
                        .lineLimit(1)
                    if !currentBook.isLocal {
                        Button {
                            showAltSourceSheet = true
                            vm.startAltSourceSearch(for: currentBook)
                        } label: {
                            Text("换源")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(palette.surfaceSubtle)
                                .clipShape(Capsule())
                        }
                    }
                }
            }
            Spacer()
        }
    }

    private var synopsisSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("01 / SYNOPSIS")
                .font(.system(size: 10, design: .monospaced))
                .foregroundColor(palette.inkMuted)
            Text("作品简介")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(palette.inkPrimary)
            let cleanedIntro = BookSourceEngine.htmlToParagraphs(currentBook.description)
            Text(cleanedIntro.isEmpty ? "暂无作品简介" : cleanedIntro)
                .font(.system(size: 14))
                .foregroundColor(palette.inkSecondary)
                .lineSpacing(5)
        }
    }

    private var tocSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("02 / TABLE OF CONTENTS")
                .font(.system(size: 10, design: .monospaced))
                .foregroundColor(palette.inkMuted)

            HStack {
                Text("目录")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(palette.inkPrimary)
                Spacer()
                Text("\(vm.openedChapters.count) 章")
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundColor(palette.inkMuted)
                Button { reverseOrder.toggle() } label: {
                    Label(reverseOrder ? "倒序" : "正序", systemImage: "arrow.up.arrow.down")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(palette.inkPrimary)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(palette.surface)
                        .clipShape(Capsule())
                        .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                }
            }

            if vm.openedChapters.count > 20 {
                TextField("搜索章节名快速定位...", text: $tocFilterText)
                    .font(.system(size: 13))
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
            }

            if vm.isLoadingBookDetail {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("正在拉取章节目录...")
                        .font(.system(size: 13))
                        .foregroundColor(palette.inkMuted)
                }
                .padding(.vertical, 24)
            } else if vm.openedChapters.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text(vm.bookDetailError ?? "当前书源未返回章节目录")
                        .font(.system(size: 13.5))
                        .foregroundColor(palette.inkSecondary)
                    HStack(spacing: 8) {
                        Button("精准换源") {
                            showAltSourceSheet = true
                            vm.startAltSourceSearch(for: currentBook)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(palette.primaryButtonBg)

                        Button("重试") { vm.openBookDetail(currentBook) }
                            .buttonStyle(.bordered)

                        if !currentBook.isLocal {
                            Button("网页验证") {
                                vm.openWebAuth(title: currentBook.sourceName, url: currentBook.bookUrl, retrySourceUrl: currentBook.sourceId)
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(displayedChapters) { ch in
                        Button {
                            vm.openReader(book: currentBook, chapterIndex: ch.index)
                            showReader = true
                        } label: {
                            HStack {
                                Text(ch.title)
                                    .font(.system(size: 14, weight: ch.index == currentBook.lastChapterIndex ? .semibold : .regular))
                                    .foregroundColor(ch.index == currentBook.lastChapterIndex ? palette.statusOk : palette.inkPrimary)
                                    .lineLimit(1)
                                Spacer()
                                if ch.index == currentBook.lastChapterIndex {
                                    Text("上次读到")
                                        .font(.system(size: 10.5))
                                        .foregroundColor(palette.statusOk)
                                }
                            }
                            .padding(.vertical, 11)
                            .padding(.horizontal, 12)
                        }
                        .buttonStyle(.plain)
                        Divider().background(palette.hairline)
                    }
                }
                .background(palette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
            }
        }
    }
}

// MARK: - 独立全网换源弹窗（详情页与阅读器共用）

struct AltSourcePickerSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let book: BookItem
    @Environment(\.dismiss) private var dismiss

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("匹配「\(book.title)」")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                        Text("进度 \(vm.altSourceChecked)/\(vm.altSourceTotal) 源 · 已找到 \(vm.altSourceResults.count) 条")
                            .font(.system(size: 11.5))
                            .foregroundColor(palette.inkMuted)
                        Text("关闭窗口后将在后台继续搜索并保留结果")
                            .font(.system(size: 11))
                            .foregroundColor(palette.inkMuted)
                    }
                    Spacer()
                    Button {
                        vm.altStrictTitleMatch.toggle()
                        vm.startAltSourceSearch(for: book, forceRestart: true)
                    } label: {
                        Text(vm.altStrictTitleMatch ? "严格同名" : "放宽匹配")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(palette.surfaceSubtle)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                if vm.isSearchingAltSources {
                    ProgressView(value: Double(vm.altSourceChecked), total: Double(max(1, vm.altSourceTotal)))
                        .tint(palette.inkPrimary)
                        .padding(.horizontal, 16)
                }

                List {
                    ForEach(vm.altSourceResults) { cand in
                        Button {
                            vm.applyAltSource(cand)
                            dismiss()
                        } label: {
                            HStack(spacing: 12) {
                                ArchiveCoverView(
                                    urlString: cand.coverUrl,
                                    referer: cand.coverReferer,
                                    title: cand.title,
                                    code: cand.catalogCode,
                                    badge: cand.mediaType.codePrefix,
                                    palette: palette,
                                    cornerRadius: 6
                                )
                                .frame(width: 44)

                                VStack(alignment: .leading, spacing: 4) {
                                    Text(cand.title)
                                        .font(.system(size: 14.5, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                    Text("\(cand.author) · \(cand.sourceName)")
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.inkSecondary)
                                    if !cand.latestChapter.isEmpty {
                                        Text("最新：\(cand.latestChapter)")
                                            .font(.system(size: 11))
                                            .foregroundColor(palette.inkMuted)
                                            .lineLimit(1)
                                    }
                                }
                            }
                        }
                    }
                }
                .listStyle(.plain)
            }
            .navigationTitle("全网换源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if vm.isSearchingAltSources {
                        Button("停止") { vm.stopAltSourceSearch() }
                    } else {
                        Button("重搜") { vm.startAltSourceSearch(for: book, forceRestart: true) }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

// MARK: - 原生后台语音听书控制器（支持 iPhone 静音模式下正常发声 + 锁屏继续播放）

final class ReaderSpeechManager: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    private let synth = AVSpeechSynthesizer()
    @Published var isSpeaking = false

    override init() {
        super.init()
        synth.delegate = self
    }

    func toggleSpeak(_ text: String) {
        if synth.isSpeaking {
            synth.stopSpeaking(at: .immediate)
            isSpeaking = false
        } else {
            let audioSession = AVAudioSession.sharedInstance()
            try? audioSession.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
            try? audioSession.setActive(true)
            let utt = AVSpeechUtterance(string: text)
            utt.voice = AVSpeechSynthesisVoice(language: "zh-CN")
            utt.rate = AVSpeechUtteranceDefaultSpeechRate
            synth.speak(utt)
            isSpeaking = true
        }
    }

    func stop() {
        synth.stopSpeaking(at: .immediate)
        isSpeaking = false
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        DispatchQueue.main.async { self.isSpeaking = false }
    }
}

// MARK: - 沉浸式小说（分页/滚动双模式）与漫画（条漫/翻页+缩放）阅读器

struct ArchiveReaderView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @Environment(\.dismiss) private var dismiss

    @State private var showOverlay = false
    @State private var showTocDrawer = false
    @State private var showStyleSheet = false
    @State private var showAltSheet = false
    @State private var sliderChapterIndex: Double = 0
    @State private var tocQuickJump: Double = 0
    @State private var tocReversed = false

    // 小说分页模式状态（true=仿真左右分页点击翻页，false=连续滚动）
    @State private var pagedMode: Bool = true
    @State private var currentPageIndex: Int = 0
    @State private var pages: [String] = []

    // 漫画翻页与缩放状态
    @State private var comicVerticalStrip: Bool = true
    @State private var comicCurrentImageIndex: Int = 0
    @State private var comicZoomScale: CGFloat = 1.0

    @StateObject private var speech = ReaderSpeechManager()

    private var book: BookItem? { vm.activeReaderBook }
    private var paper: ReaderPaperTheme { vm.settings.readerPaperTheme }
    private var bgColor: Color { Color(hex: paper.bgHex) }
    private var fgColor: Color { Color(hex: paper.fgHex) }

    private var totalChapters: Int { max(1, vm.openedChapters.count) }
    private var chapterTitle: String {
        guard vm.readerChapterIndex < vm.openedChapters.count else { return "" }
        return vm.openedChapters[vm.readerChapterIndex].title
    }

    /// 精确计算全书百分比（精确到章节内页码比例）
    private var wholeBookPercentText: String {
        let chBase = Double(vm.readerChapterIndex)
        let subRatio: Double
        if book?.mediaType == .comic {
            let cnt = max(1, vm.readerComicImages.count)
            subRatio = Double(comicCurrentImageIndex + 1) / Double(cnt)
        } else if pagedMode && !pages.isEmpty {
            subRatio = Double(currentPageIndex + 1) / Double(pages.count)
        } else {
            subRatio = 1.0
        }
        let pct = (chBase + subRatio) / Double(totalChapters) * 100.0
        return String(format: "%.1f%%", min(100.0, max(0.0, pct)))
    }

    private var footerRightNumericText: String {
        if book?.mediaType == .comic {
            let cnt = max(1, vm.readerComicImages.count)
            return "\(min(cnt, comicCurrentImageIndex + 1))/\(cnt)  \(wholeBookPercentText)"
        } else if pagedMode && !pages.isEmpty {
            return "\(min(pages.count, currentPageIndex + 1))/\(pages.count)  \(wholeBookPercentText)"
        } else {
            return "\(vm.readerChapterIndex + 1)/\(totalChapters)  \(wholeBookPercentText)"
        }
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                bgColor.ignoresSafeArea()

                if let b = book, b.mediaType == .comic {
                    comicReaderContent(size: geo.size)
                } else {
                    novelReaderContent(size: geo.size)
                }

                // 底部状态栏（右下角极简数字：页码 + 全书百分比，无多余说明）
                VStack {
                    Spacer()
                    HStack {
                        Text(chapterTitle)
                            .font(.system(size: 10.5))
                            .foregroundColor(fgColor.opacity(0.45))
                            .lineLimit(1)
                        Spacer()
                        Text(footerRightNumericText)
                            .font(.system(size: 10.5, design: .monospaced))
                            .foregroundColor(fgColor.opacity(0.55))
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                }
                .allowsHitTesting(false)

                if showOverlay {
                    readerControlsOverlay
                }
            }
            .onAppear {
                sliderChapterIndex = Double(vm.readerChapterIndex)
                rebuildNovelPages(viewport: geo.size)
            }
            .onChange(of: vm.readerNovelText) { _ in
                currentPageIndex = 0
                rebuildNovelPages(viewport: geo.size)
            }
            .onChange(of: vm.settings.novelFontSize) { _ in
                rebuildNovelPages(viewport: geo.size)
            }
            .onChange(of: vm.settings.novelLineSpacing) { _ in
                rebuildNovelPages(viewport: geo.size)
            }
            .onChange(of: vm.readerChapterIndex) { newVal in
                sliderChapterIndex = Double(newVal)
                comicCurrentImageIndex = 0
            }
        }
        .onDisappear { speech.stop() }
        .sheet(isPresented: $showTocDrawer) { readerTocSheet }
        .sheet(isPresented: $showStyleSheet) { readerStyleSheet }
        .sheet(isPresented: $showAltSheet) {
            if let b = book {
                AltSourcePickerSheet(book: b).environmentObject(vm)
            }
        }
    }

    // MARK: - 小说阅读区（分页点击翻页 + 连续滚动双模式）

    @ViewBuilder
    private func novelReaderContent(size: CGSize) -> some View {
        if vm.isLoadingChapter {
            ProgressView().tint(fgColor)
        } else if let err = vm.chapterError {
            VStack(spacing: 14) {
                Text(err)
                    .font(.system(size: 14))
                    .foregroundColor(fgColor.opacity(0.8))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                HStack(spacing: 10) {
                    Button("重试本章") { vm.loadReaderChapter(index: vm.readerChapterIndex) }
                        .buttonStyle(.borderedProminent)
                    if let b = book, !b.isLocal {
                        Button("换源") {
                            showAltSheet = true
                            vm.startAltSourceSearch(for: b)
                        }
                        .buttonStyle(.bordered)
                    }
                }
            }
        } else if pagedMode {
            let safeIdx = min(max(0, currentPageIndex), max(0, pages.count - 1))
            let pageText = pages.isEmpty ? vm.readerNovelText : pages[safeIdx]
            ZStack {
                VStack(alignment: .leading, spacing: 12) {
                    if safeIdx == 0 {
                        Text(chapterTitle)
                            .font(.system(size: vm.settings.novelFontSize + 3, weight: .bold))
                            .foregroundColor(fgColor)
                            .padding(.top, 18)
                    }
                    Text(pageText)
                        .font(.system(size: vm.settings.novelFontSize))
                        .foregroundColor(fgColor)
                        .lineSpacing(vm.settings.novelLineSpacing)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Spacer()
                }
                .padding(.horizontal, 20)
                .padding(.top, safeIdx == 0 ? 10 : 24)
                .padding(.bottom, 30)

                // 左 / 中 / 右三分区域点击翻页 + 左右滑动翻页
                HStack(spacing: 0) {
                    Color.clear.contentShape(Rectangle())
                        .onTapGesture { turnPreviousPage() }
                    Color.clear.contentShape(Rectangle())
                        .onTapGesture {
                            withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
                        }
                    Color.clear.contentShape(Rectangle())
                        .onTapGesture { turnNextPage() }
                }
            }
            .gesture(
                DragGesture(minimumDistance: 28)
                    .onEnded { val in
                        if val.translation.width < -40 { turnNextPage() }
                        else if val.translation.width > 40 { turnPreviousPage() }
                    }
            )
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(chapterTitle)
                        .font(.system(size: vm.settings.novelFontSize + 4, weight: .bold))
                        .foregroundColor(fgColor)
                        .padding(.top, 20)

                    Text(vm.readerNovelText)
                        .font(.system(size: vm.settings.novelFontSize))
                        .foregroundColor(fgColor)
                        .lineSpacing(vm.settings.novelLineSpacing)

                    HStack(spacing: 12) {
                        Button("上一章") { vm.loadReaderChapter(index: vm.readerChapterIndex - 1) }
                            .disabled(vm.readerChapterIndex <= 0)
                            .buttonStyle(.bordered)
                        Spacer()
                        Button("下一章") { vm.loadReaderChapter(index: vm.readerChapterIndex + 1) }
                            .disabled(vm.readerChapterIndex >= totalChapters - 1)
                            .buttonStyle(.borderedProminent)
                    }
                    .padding(.top, 24)
                    .padding(.bottom, 48)
                }
                .padding(.horizontal, 20)
            }
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
            }
        }
    }

    private func turnNextPage() {
        if currentPageIndex + 1 < pages.count {
            currentPageIndex += 1
        } else if vm.readerChapterIndex + 1 < totalChapters {
            vm.loadReaderChapter(index: vm.readerChapterIndex + 1)
        } else {
            vm.showToast("已是最后一页")
        }
    }

    private func turnPreviousPage() {
        if currentPageIndex > 0 {
            currentPageIndex -= 1
        } else if vm.readerChapterIndex > 0 {
            vm.loadReaderChapter(index: vm.readerChapterIndex - 1)
        } else {
            vm.showToast("已是第一页")
        }
    }

    /// 根据视口尺寸、字号与行距智能按段落估算分页（零卡顿）
    private func rebuildNovelPages(viewport: CGSize) {
        let text = vm.readerNovelText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { pages = []; return }
        let usableW = max(240, viewport.width - 40)
        let usableH = max(360, viewport.height - 96)
        let font = vm.settings.novelFontSize
        let lineHeight = font * 1.32 + vm.settings.novelLineSpacing
        let charsPerLine = max(12, Int(usableW / (font * 1.02)))
        let linesPerPage = max(8, Int(usableH / lineHeight))

        let paragraphs = text.components(separatedBy: .newlines).filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        var out: [String] = []
        var curLines = 3 // 第一页给标题留 3 行空间
        var curBuf: [String] = []

        for p in paragraphs {
            let lineCount = max(1, Int(ceil(Double(p.count + 2) / Double(charsPerLine)))) + 1
            if curLines + lineCount > linesPerPage && !curBuf.isEmpty {
                out.append(curBuf.joined(separator: "\n\n"))
                curBuf = [p]
                curLines = lineCount
            } else {
                curBuf.append(p)
                curLines += lineCount
            }
        }
        if !curBuf.isEmpty { out.append(curBuf.joined(separator: "\n\n")) }
        pages = out.isEmpty ? [text] : out
        currentPageIndex = min(currentPageIndex, max(0, pages.count - 1))
    }

    // MARK: - 漫画阅读区（纵向条漫 / 左右翻页 + 双指缩放）

    @ViewBuilder
    private func comicReaderContent(size: CGSize) -> some View {
        if vm.isLoadingChapter {
            ProgressView().tint(fgColor)
        } else if let err = vm.chapterError {
            VStack(spacing: 12) {
                Text(err).foregroundColor(fgColor.opacity(0.8))
                Button("重试本话") { vm.loadReaderChapter(index: vm.readerChapterIndex) }
                    .buttonStyle(.borderedProminent)
            }
        } else if comicVerticalStrip {
            ScrollView {
                LazyVStack(spacing: 2) {
                    ForEach(Array(vm.readerComicImages.enumerated()), id: \.offset) { idx, imgUrl in
                        ArchiveCoverView(
                            urlString: imgUrl,
                            referer: book?.coverReferer,
                            title: "P\(idx + 1)",
                            code: "\(idx + 1)/\(vm.readerComicImages.count)",
                            badge: "CM",
                            palette: vm.palette,
                            aspectRatio: 0.68,
                            cornerRadius: 0
                        )
                        .onAppear { comicCurrentImageIndex = idx }
                    }
                    HStack(spacing: 12) {
                        Button("上一话") { vm.loadReaderChapter(index: vm.readerChapterIndex - 1) }
                            .disabled(vm.readerChapterIndex <= 0)
                            .buttonStyle(.bordered)
                        Button("下一话") { vm.loadReaderChapter(index: vm.readerChapterIndex + 1) }
                            .disabled(vm.readerChapterIndex >= totalChapters - 1)
                            .buttonStyle(.borderedProminent)
                    }
                    .padding(.vertical, 28)
                }
                .scaleEffect(comicZoomScale)
                .padding(.bottom, 48)
            }
            .gesture(
                MagnificationGesture()
                    .onChanged { comicZoomScale = min(2.8, max(1.0, $0)) }
            )
            .onTapGesture(count: 2) {
                withAnimation { comicZoomScale = comicZoomScale > 1.1 ? 1.0 : 2.0 }
            }
            .onTapGesture(count: 1) {
                withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
            }
        } else {
            TabView(selection: $comicCurrentImageIndex) {
                ForEach(Array(vm.readerComicImages.enumerated()), id: \.offset) { idx, imgUrl in
                    ArchiveCoverView(
                        urlString: imgUrl,
                        referer: book?.coverReferer,
                        title: "P\(idx + 1)",
                        code: "\(idx + 1)/\(vm.readerComicImages.count)",
                        badge: "CM",
                        palette: vm.palette,
                        aspectRatio: 0.68,
                        cornerRadius: 0
                    )
                    .scaleEffect(comicZoomScale)
                    .tag(idx)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .onTapGesture {
                withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
            }
        }
    }

    // MARK: - 顶部与底部呼出菜单

    private var readerControlsOverlay: some View {
        VStack {
            HStack(spacing: 12) {
                Button {
                    speech.stop()
                    dismiss()
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 16, weight: .semibold))
                }
                Spacer()
                Text(book?.title ?? "")
                    .font(.system(size: 15, weight: .semibold))
                    .lineLimit(1)
                Spacer()
                if let b = book, !b.isLocal {
                    Button {
                        showAltSheet = true
                        vm.startAltSourceSearch(for: b)
                    } label: {
                        Image(systemName: "arrow.triangle.2.circlepath")
                    }
                }
                if book?.mediaType == .novel {
                    Button {
                        speech.toggleSpeak(vm.readerNovelText)
                    } label: {
                        Image(systemName: speech.isSpeaking ? "speaker.wave.3.fill" : "headphones")
                    }
                }
            }
            .foregroundColor(vm.palette.inkPrimary)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(.ultraThinMaterial)

            Spacer()

            VStack(spacing: 12) {
                HStack(spacing: 10) {
                    Button("上一章") { vm.loadReaderChapter(index: vm.readerChapterIndex - 1) }
                        .font(.system(size: 12.5))
                        .disabled(vm.readerChapterIndex <= 0)
                    Slider(
                        value: $sliderChapterIndex,
                        in: 0...Double(max(1, totalChapters - 1)),
                        step: 1,
                        onEditingChanged: { editing in
                            if !editing { vm.loadReaderChapter(index: Int(sliderChapterIndex)) }
                        }
                    )
                    Button("下一章") { vm.loadReaderChapter(index: vm.readerChapterIndex + 1) }
                        .font(.system(size: 12.5))
                        .disabled(vm.readerChapterIndex >= totalChapters - 1)
                }

                HStack {
                    Button { showTocDrawer = true } label: {
                        VStack(spacing: 4) {
                            Image(systemName: "list.bullet")
                            Text("目录").font(.system(size: 11))
                        }
                        .frame(maxWidth: .infinity)
                    }

                    if book?.mediaType == .comic {
                        Button { comicVerticalStrip.toggle() } label: {
                            VStack(spacing: 4) {
                                Image(systemName: comicVerticalStrip ? "rectangle.split.1x2" : "rectangle.split.2x1")
                                Text(comicVerticalStrip ? "条漫" : "翻页").font(.system(size: 11))
                            }
                            .frame(maxWidth: .infinity)
                        }
                    } else {
                        Button { pagedMode.toggle() } label: {
                            VStack(spacing: 4) {
                                Image(systemName: pagedMode ? "book.pages" : "scroll")
                                Text(pagedMode ? "分页" : "滚动").font(.system(size: 11))
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }

                    Button { showStyleSheet = true } label: {
                        VStack(spacing: 4) {
                            Image(systemName: "textformat.size")
                            Text("排版").font(.system(size: 11))
                        }
                        .frame(maxWidth: .infinity)
                    }

                    if let b = book, !b.isLocal {
                        Button {
                            vm.openWebAuth(
                                title: b.sourceName,
                                url: vm.openedChapters[safe: vm.readerChapterIndex]?.url ?? b.bookUrl,
                                retrySourceUrl: b.sourceId
                            )
                        } label: {
                            VStack(spacing: 4) {
                                Image(systemName: "globe")
                                Text("原网页").font(.system(size: 11))
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }
            }
            .foregroundColor(vm.palette.inkPrimary)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(.ultraThinMaterial)
        }
    }

    // MARK: - 章节目录抽屉（支持快速滑动跳转 + 倒序）

    private var readerTocSheet: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                VStack(spacing: 0) {
                    // 快速滑动进度条定位
                    if vm.openedChapters.count > 10 {
                        HStack(spacing: 8) {
                            Text("速滑").font(.system(size: 11.5)).foregroundColor(vm.palette.inkMuted)
                            Slider(
                                value: $tocQuickJump,
                                in: 0...Double(max(1, vm.openedChapters.count - 1)),
                                step: 1
                            )
                            .onChange(of: tocQuickJump) { target in
                                let idx = Int(target)
                                if vm.openedChapters.indices.contains(idx) {
                                    proxy.scrollTo(vm.openedChapters[idx].id, anchor: .center)
                                }
                            }
                            Text("#\(Int(tocQuickJump) + 1)")
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundColor(vm.palette.inkMuted)
                                .frame(width: 44, alignment: .trailing)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    }

                    List {
                        let list = tocReversed ? Array(vm.openedChapters.reversed()) : vm.openedChapters
                        ForEach(list) { ch in
                            Button {
                                vm.loadReaderChapter(index: ch.index)
                                showTocDrawer = false
                            } label: {
                                HStack {
                                    Text(ch.title)
                                        .font(.system(size: 14, weight: ch.index == vm.readerChapterIndex ? .bold : .regular))
                                        .foregroundColor(ch.index == vm.readerChapterIndex ? vm.palette.statusOk : vm.palette.inkPrimary)
                                    Spacer()
                                    Text("#\(ch.index + 1)")
                                        .font(.system(size: 11, design: .monospaced))
                                        .foregroundColor(vm.palette.inkMuted)
                                }
                            }
                            .id(ch.id)
                        }
                    }
                    .listStyle(.plain)
                }
                .onAppear {
                    tocQuickJump = Double(vm.readerChapterIndex)
                    if vm.openedChapters.indices.contains(vm.readerChapterIndex) {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            proxy.scrollTo(vm.openedChapters[vm.readerChapterIndex].id, anchor: .center)
                        }
                    }
                }
            }
            .navigationTitle("目录 (\(vm.openedChapters.count) 章)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(tocReversed ? "正序" : "倒序") { tocReversed.toggle() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { showTocDrawer = false }
                }
            }
        }
    }

    private var readerStyleSheet: some View {
        NavigationStack {
            Form {
                Section("纸张色调") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(ReaderPaperTheme.allCases) { t in
                                Button { vm.updateReaderPaperTheme(t) } label: {
                                    VStack(spacing: 5) {
                                        Circle()
                                            .fill(Color(hex: t.bgHex))
                                            .frame(width: 34, height: 34)
                                            .overlay(
                                                Circle().stroke(
                                                    vm.settings.readerPaperTheme == t ? vm.palette.inkPrimary : vm.palette.hairline,
                                                    lineWidth: vm.settings.readerPaperTheme == t ? 2.2 : 0.8
                                                )
                                            )
                                        Text(t.label).font(.system(size: 11.5))
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 6)
                    }
                }
                Section("字号：\(Int(vm.settings.novelFontSize)) pt") {
                    Slider(
                        value: Binding(get: { vm.settings.novelFontSize }, set: { vm.updateNovelFontSize($0) }),
                        in: 13...30,
                        step: 1
                    )
                }
                Section("行距：\(Int(vm.settings.novelLineSpacing)) pt") {
                    Slider(
                        value: Binding(get: { vm.settings.novelLineSpacing }, set: { vm.updateNovelLineSpacing($0) }),
                        in: 4...24,
                        step: 1
                    )
                }
                Section("翻页模式") {
                    Toggle("左右分页翻页（关闭则上下滚动）", isOn: $pagedMode)
                }
            }
            .navigationTitle("阅读排版")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { showStyleSheet = false }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private extension Array {
    subscript(safe index: Int) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}
