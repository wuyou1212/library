import AVFoundation
import SwiftUI

/// 书籍详情页 + 全网并发换源弹窗 + 满血沉浸式小说（分页/滚动 + 逐段 TTS 听书高亮）与漫画（条漫/LTR/RTL 原比例渲染）阅读器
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
                        vm.openWebAuth(
                            title: currentBook.sourceName,
                            url: vm.bookDetailAuthUrl ?? currentBook.bookUrl,
                            hint: "完成验证或登录后点击右上角「完成并重试」，将自动重新解析本书目录。",
                            desktopMode: true,
                            retrySourceUrl: currentBook.sourceId,
                            retryTarget: .bookDetail
                        )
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
                badge: currentBook.isLocal ? currentBook.displayLocalFormat : currentBook.mediaType.codePrefix,
                palette: palette,
                cornerRadius: 10,
                localFilePath: currentBook.coverFilePath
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
                            let countLabel = (vm.altSourceBook?.id == currentBook.id && !vm.altSourceResults.isEmpty)
                                ? "换源(\(vm.altSourceResults.count))" : "换源"
                            Text(countLabel)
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
                                vm.openWebAuth(
                                    title: currentBook.sourceName,
                                    url: vm.bookDetailAuthUrl ?? currentBook.bookUrl,
                                    hint: "过完人机验证后点击「完成并重试」即可自动刷新目录。",
                                    desktopMode: true,
                                    retrySourceUrl: currentBook.sourceId,
                                    retryTarget: .bookDetail
                                )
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
                                if ch.isVolume {
                                    Text("卷")
                                        .font(.system(size: 9.5, weight: .bold))
                                        .foregroundColor(palette.inkMuted)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 2)
                                        .background(palette.surfaceSubtle)
                                        .clipShape(RoundedRectangle(cornerRadius: 4))
                                }
                                Text(ch.title)
                                    .font(.system(size: 14, weight: (ch.index == currentBook.lastChapterIndex || ch.isVolume) ? .semibold : .regular))
                                    .foregroundColor(ch.index == currentBook.lastChapterIndex ? palette.statusOk : palette.inkPrimary)
                                    .lineLimit(1)
                                Spacer()
                                if ch.isVip {
                                    Text("VIP")
                                        .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                                        .foregroundColor(palette.statusWarn)
                                }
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

// MARK: - 独立全网换源弹窗（支持严格同名 / 放宽匹配 / 搜作者，后台续搜保留结果）

struct AltSourcePickerSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let book: BookItem
    @Environment(\.dismiss) private var dismiss

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("匹配「\(book.title)」")
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Text("进度 \(vm.altSourceChecked)/\(vm.altSourceTotal) 源 · 已找到 \(vm.altSourceResults.count) 条")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                        Spacer()
                    }
                    HStack(spacing: 8) {
                        ArchiveChip(title: "严格同名", selected: !vm.altSearchByAuthor && vm.altStrictTitleMatch, palette: palette) {
                            vm.altSearchByAuthor = false
                            vm.altStrictTitleMatch = true
                            vm.startAltSourceSearch(for: book, forceRestart: true)
                        }
                        ArchiveChip(title: "放宽匹配", selected: !vm.altSearchByAuthor && !vm.altStrictTitleMatch, palette: palette) {
                            vm.altSearchByAuthor = false
                            vm.altStrictTitleMatch = false
                            vm.startAltSourceSearch(for: book, forceRestart: true)
                        }
                        ArchiveChip(title: "搜作者", selected: vm.altSearchByAuthor, palette: palette) {
                            vm.altSearchByAuthor = true
                            vm.startAltSourceSearch(for: book, forceRestart: true)
                        }
                        Spacer()
                    }
                    Text("关闭窗口后将在后台继续搜索并保留结果")
                        .font(.system(size: 11))
                        .foregroundColor(palette.inkMuted)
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

// MARK: - 沉浸式小说（分页/滚动 + 逐段 TTS 听书高亮）与漫画（条漫/LTR/RTL 原比例）阅读器

struct ArchiveReaderView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @Environment(\.dismiss) private var dismiss

    @State private var showOverlay = false
    @State private var showTocDrawer = false
    @State private var showStyleSheet = false
    @State private var showTtsSheet = false
    @State private var showAltSheet = false
    @State private var sliderChapterIndex: Double = 0
    @State private var tocQuickJump: Double = 0
    @State private var tocReversed = false

    // 小说分页模式状态
    @State private var currentPageIndex: Int = 0
    @State private var pages: [String] = []
    @State private var pendingJumpToLastPage: Bool = false

    // 漫画翻页与缩放状态
    @State private var comicCurrentImageIndex: Int = 0
    @State private var comicZoomScale: CGFloat = 1.0

    // 满血逐段听书控制器（高亮当前段 + 自动翻章 + 定时 + 音色 + 锁屏控制）
    @StateObject private var tts = NovelTtsController()
    @State private var pendingAutoTtsNextChapter = false

    private var book: BookItem? { vm.activeReaderBook }
    private var paper: ReaderPaperTheme { vm.settings.readerPaperTheme }
    private var bgColor: Color { Color(hex: paper.bgHex) }
    private var fgColor: Color { Color(hex: paper.fgHex) }
    private var pagedMode: Bool { vm.settings.novelPagedMode && !tts.isActive }
    private var comicMode: ComicReadingMode { vm.settings.comicReadingMode }

    private var totalChapters: Int { max(1, vm.openedChapters.count) }
    private var chapterTitle: String {
        guard vm.readerChapterIndex < vm.openedChapters.count else { return "" }
        return vm.openedChapters[vm.readerChapterIndex].title
    }

    private var novelParagraphs: [String] {
        vm.readerNovelText
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    /// 精确计算全书百分比（精确到章节内页码比例）
    private var wholeBookPercentText: String {
        let chBase = Double(vm.readerChapterIndex)
        let subRatio: Double
        if book?.mediaType == .comic {
            let cnt = max(1, vm.readerComicPages.count)
            subRatio = Double(comicCurrentImageIndex + 1) / Double(cnt)
        } else if pagedMode && !pages.isEmpty {
            subRatio = Double(currentPageIndex + 1) / Double(pages.count)
        } else if let pIdx = tts.currentParagraphIndex, !novelParagraphs.isEmpty {
            subRatio = Double(pIdx + 1) / Double(novelParagraphs.count)
        } else {
            subRatio = 1.0
        }
        let pct = (chBase + subRatio) / Double(totalChapters) * 100.0
        return String(format: "%.1f%%", min(100.0, max(0.0, pct)))
    }

    private var footerRightNumericText: String {
        if book?.mediaType == .comic {
            let cnt = max(1, vm.readerComicPages.count)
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
                    .padding(.bottom, tts.isActive ? 74 : 6)
                }
                .allowsHitTesting(false)

                if tts.isActive && !showOverlay {
                    VStack {
                        Spacer()
                        ttsMiniControlBar
                    }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                if showOverlay {
                    readerControlsOverlay
                }
            }
            .onAppear {
                sliderChapterIndex = Double(vm.readerChapterIndex)
                tts.applySettings(
                    rate: vm.settings.ttsSpeechRate,
                    pitch: vm.settings.ttsPitch,
                    voiceId: vm.settings.ttsVoiceId,
                    autoNext: vm.settings.ttsAutoNextChapter
                )
                rebuildNovelPages(viewport: geo.size)
            }
            .onChange(of: vm.readerNovelText) { newText in
                rebuildNovelPages(viewport: geo.size)
                if pendingJumpToLastPage {
                    pendingJumpToLastPage = false
                    currentPageIndex = max(0, pages.count - 1)
                } else {
                    currentPageIndex = 0
                }
                if pendingAutoTtsNextChapter && !newText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    pendingAutoTtsNextChapter = false
                    startTtsFromParagraph(0)
                }
            }
            .onChange(of: vm.settings.novelFontSize) { _ in rebuildNovelPages(viewport: geo.size) }
            .onChange(of: vm.settings.novelLineSpacing) { _ in rebuildNovelPages(viewport: geo.size) }
            .onChange(of: vm.settings.novelHorizontalMargin) { _ in rebuildNovelPages(viewport: geo.size) }
            .onChange(of: vm.readerChapterIndex) { newVal in
                sliderChapterIndex = Double(newVal)
                comicCurrentImageIndex = 0
                if tts.isActive && !pendingAutoTtsNextChapter {
                    tts.stop()
                }
            }
        }
        .onDisappear { tts.stop() }
        .sheet(isPresented: $showTocDrawer) { readerTocSheet }
        .sheet(isPresented: $showStyleSheet) { readerStyleSheet }
        .sheet(isPresented: $showTtsSheet) { readerTtsSettingsSheet }
        .sheet(isPresented: $showAltSheet) {
            if let b = book {
                AltSourcePickerSheet(book: b).environmentObject(vm)
            }
        }
    }

    // MARK: - 小说阅读区（分页翻页 + 连续逐段滚动 + TTS 朗读段落高亮跟随）

    @ViewBuilder
    private func novelReaderContent(size: CGSize) -> some View {
        if vm.isLoadingChapter {
            ProgressView().tint(fgColor)
        } else if let err = vm.chapterError {
            VStack(spacing: 14) {
                Text(err)
                    .font(.system(size: 14))
                    .foregroundColor(fgColor.opacity(0.82))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                HStack(spacing: 10) {
                    Button("重试本章") { vm.loadReaderChapter(index: vm.readerChapterIndex) }
                        .buttonStyle(.borderedProminent)
                    if let b = book, !b.isLocal, let vUrl = vm.chapterAuthUrl {
                        Button("网页验证") {
                            vm.openWebAuth(
                                title: b.sourceName,
                                url: vUrl,
                                hint: "过完人机验证后点击「完成并重试」即可自动拉取本章正文。",
                                desktopMode: true,
                                retrySourceUrl: b.sourceId,
                                retryTarget: .readerChapter
                            )
                        }
                        .buttonStyle(.bordered)
                    }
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
                .padding(.horizontal, vm.settings.novelHorizontalMargin)
                .padding(.top, safeIdx == 0 ? 10 : 24)
                .padding(.bottom, 30)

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
            let paras = novelParagraphs
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: vm.settings.novelParagraphSpacing) {
                        Text(chapterTitle)
                            .font(.system(size: vm.settings.novelFontSize + 4, weight: .bold))
                            .foregroundColor(fgColor)
                            .padding(.top, 20)
                            .padding(.bottom, 4)

                        ForEach(Array(paras.enumerated()), id: \.offset) { idx, para in
                            let isSpeakingThis = tts.isActive && tts.currentParagraphIndex == idx
                            Text(para)
                                .font(.system(size: vm.settings.novelFontSize))
                                .foregroundColor(fgColor)
                                .lineSpacing(vm.settings.novelLineSpacing)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, isSpeakingThis ? 8 : 0)
                                .padding(.vertical, isSpeakingThis ? 6 : 0)
                                .background(
                                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        .fill(isSpeakingThis ? fgColor.opacity(0.10) : Color.clear)
                                )
                                .id(idx)
                                .onTapGesture {
                                    if tts.isActive {
                                        tts.speakParagraph(at: idx)
                                    } else {
                                        withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
                                    }
                                }
                        }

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
                        .padding(.bottom, tts.isActive ? 104 : 48)
                    }
                    .padding(.horizontal, vm.settings.novelHorizontalMargin)
                }
                .onChange(of: tts.currentParagraphIndex) { targetIdx in
                    if let idx = targetIdx {
                        withAnimation(.easeInOut(duration: 0.28)) {
                            proxy.scrollTo(idx, anchor: .center)
                        }
                    }
                }
            }
        }
    }

    private func startTtsFromParagraph(_ index: Int) {
        let paras = novelParagraphs
        guard !paras.isEmpty else {
            vm.showToast("当前章节暂无可朗读正文")
            return
        }
        tts.applySettings(
            rate: vm.settings.ttsSpeechRate,
            pitch: vm.settings.ttsPitch,
            voiceId: vm.settings.ttsVoiceId,
            autoNext: vm.settings.ttsAutoNextChapter
        )
        tts.startChapter(
            bookTitle: book?.title ?? "图书馆",
            chapterTitle: chapterTitle,
            paragraphs: paras,
            startIndex: index
        ) {
            if vm.readerChapterIndex + 1 < totalChapters {
                pendingAutoTtsNextChapter = true
                vm.loadReaderChapter(index: vm.readerChapterIndex + 1)
            } else {
                tts.stop()
                vm.showToast("全书已朗读完毕")
            }
        }
    }

    private var ttsMiniControlBar: some View {
        HStack(spacing: 12) {
            Button { tts.previousParagraph() } label: {
                Image(systemName: "backward.fill").font(.system(size: 14))
            }
            Button { tts.togglePauseResume() } label: {
                Image(systemName: tts.isPaused ? "play.fill" : "pause.fill")
                    .font(.system(size: 16, weight: .bold))
                    .frame(width: 34, height: 34)
                    .background(vm.palette.primaryButtonBg)
                    .foregroundColor(vm.palette.primaryButtonFg)
                    .clipShape(Circle())
            }
            Button { tts.nextParagraph() } label: {
                Image(systemName: "forward.fill").font(.system(size: 14))
            }

            VStack(alignment: .leading, spacing: 2) {
                let pIdx = (tts.currentParagraphIndex ?? 0) + 1
                Text("听书中 · 第 \(pIdx)/\(max(1, novelParagraphs.count)) 段")
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(1)
                if tts.sleepMinutesRemaining > 0 {
                    Text("定时剩余 \(tts.sleepMinutesRemaining) 分钟")
                        .font(.system(size: 10.5))
                        .foregroundColor(vm.palette.inkMuted)
                } else if tts.stopAfterCurrentChapter {
                    Text("读完本章自动停止")
                        .font(.system(size: 10.5))
                        .foregroundColor(vm.palette.inkMuted)
                } else {
                    Text("点击任意段落可立即跳播")
                        .font(.system(size: 10.5))
                        .foregroundColor(vm.palette.inkMuted)
                }
            }
            Spacer()

            Button { showTtsSheet = true } label: {
                Image(systemName: "slider.horizontal.3").font(.system(size: 15))
            }
            Button { tts.stop() } label: {
                Image(systemName: "xmark.circle.fill").font(.system(size: 17))
            }
        }
        .foregroundColor(vm.palette.inkPrimary)
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(.ultraThinMaterial)
        .clipShape(Capsule())
        .overlay(Capsule().stroke(vm.palette.hairline, lineWidth: 0.8))
        .shadow(color: Color.black.opacity(0.12), radius: 10, y: 4)
        .padding(.horizontal, 14)
        .padding(.bottom, 12)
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
            pendingJumpToLastPage = true
            vm.loadReaderChapter(index: vm.readerChapterIndex - 1)
        } else {
            vm.showToast("已是第一页")
        }
    }

    private func rebuildNovelPages(viewport: CGSize) {
        let text = vm.readerNovelText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { pages = []; return }
        let usableW = max(220, viewport.width - vm.settings.novelHorizontalMargin * 2)
        let usableH = max(360, viewport.height - 96)
        let font = vm.settings.novelFontSize
        let lineHeight = font * 1.32 + vm.settings.novelLineSpacing
        let charsPerLine = max(10, Int(usableW / (font * 1.02)))
        let linesPerPage = max(8, Int(usableH / lineHeight))

        let paragraphs = text.components(separatedBy: .newlines).filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        var out: [String] = []
        var curLines = 3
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

    // MARK: - 漫画阅读区（原比例不裁切条漫 / 左右翻页 LTR / 日漫右翻 RTL + 双指缩放）

    @ViewBuilder
    private func comicReaderContent(size: CGSize) -> some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if vm.isLoadingChapter {
                ProgressView().tint(.white)
            } else if let err = vm.chapterError {
                VStack(spacing: 12) {
                    Text(err)
                        .font(.system(size: 14))
                        .foregroundColor(.white.opacity(0.85))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 28)
                    HStack(spacing: 10) {
                        Button("重试本话") { vm.loadReaderChapter(index: vm.readerChapterIndex) }
                            .buttonStyle(.borderedProminent)
                        if let b = book, !b.isLocal, let vUrl = vm.chapterAuthUrl {
                            Button("网页验证") {
                                vm.openWebAuth(
                                    title: b.sourceName,
                                    url: vUrl,
                                    hint: "过完验证后点击「完成并重试」即可重新加载漫画图页。",
                                    desktopMode: true,
                                    retrySourceUrl: b.sourceId,
                                    retryTarget: .readerChapter
                                )
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                }
            } else if comicMode == .verticalStrip {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(vm.readerComicPages) { page in
                            ArchiveComicPageImage(
                                page: page,
                                fallbackReferer: book?.coverReferer,
                                fitScreen: false
                            )
                            .onAppear { comicCurrentImageIndex = page.index }
                        }
                        HStack(spacing: 12) {
                            Button("上一话") { vm.loadReaderChapter(index: vm.readerChapterIndex - 1) }
                                .disabled(vm.readerChapterIndex <= 0)
                                .buttonStyle(.bordered)
                            Button("下一话") { vm.loadReaderChapter(index: vm.readerChapterIndex + 1) }
                                .disabled(vm.readerChapterIndex >= totalChapters - 1)
                                .buttonStyle(.borderedProminent)
                        }
                        .padding(.vertical, 32)
                    }
                    .scaleEffect(comicZoomScale)
                    .padding(.bottom, 48)
                }
                .gesture(
                    MagnificationGesture()
                        .onChanged { comicZoomScale = min(3.0, max(1.0, $0)) }
                )
                .onTapGesture(count: 2) {
                    withAnimation { comicZoomScale = comicZoomScale > 1.1 ? 1.0 : 2.0 }
                }
                .onTapGesture(count: 1) {
                    withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
                }
            } else {
                let orderedPages = comicMode == .horizontalRTL ? Array(vm.readerComicPages.reversed()) : vm.readerComicPages
                TabView(selection: $comicCurrentImageIndex) {
                    ForEach(orderedPages) { page in
                        ArchiveComicPageImage(
                            page: page,
                            fallbackReferer: book?.coverReferer,
                            fitScreen: true
                        )
                        .scaleEffect(comicZoomScale)
                        .tag(page.index)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .gesture(
                    MagnificationGesture()
                        .onChanged { comicZoomScale = min(3.0, max(1.0, $0)) }
                )
                .onTapGesture(count: 2) {
                    withAnimation { comicZoomScale = comicZoomScale > 1.1 ? 1.0 : 2.0 }
                }
                .onTapGesture(count: 1) {
                    withAnimation(.easeInOut(duration: 0.18)) { showOverlay.toggle() }
                }
            }
        }
    }

    // MARK: - 顶部与底部呼出菜单

    private var readerControlsOverlay: some View {
        VStack {
            HStack(spacing: 12) {
                Button {
                    tts.stop()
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
                        if tts.isActive {
                            showTtsSheet = true
                        } else {
                            startTtsFromParagraph(0)
                        }
                    } label: {
                        Image(systemName: tts.isActive ? "speaker.wave.3.fill" : "headphones")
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
                        Button {
                            let all = ComicReadingMode.allCases
                            if let curIdx = all.firstIndex(of: comicMode) {
                                let next = all[(curIdx + 1) % all.count]
                                vm.updateComicReadingMode(next)
                                vm.showToast("已切换至「\(next.label)」")
                            }
                        } label: {
                            VStack(spacing: 4) {
                                Image(systemName: comicMode == .verticalStrip ? "rectangle.split.1x2" : "rectangle.split.2x1")
                                Text(comicMode.label).font(.system(size: 11))
                            }
                            .frame(maxWidth: .infinity)
                        }
                    } else {
                        Button {
                            if tts.isActive {
                                showTtsSheet = true
                            } else {
                                startTtsFromParagraph(0)
                                showOverlay = false
                            }
                        } label: {
                            VStack(spacing: 4) {
                                Image(systemName: tts.isActive ? "speaker.wave.3.fill" : "headphones")
                                Text(tts.isActive ? "听书中" : "听书").font(.system(size: 11))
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
                                hint: "如需登录或验证，完成后点「完成并重试」即可重拉本章。",
                                desktopMode: true,
                                retrySourceUrl: b.sourceId,
                                retryTarget: .readerChapter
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

    // MARK: - 章节目录抽屉（快速滑动进度条 + 倒序）

    private var readerTocSheet: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                VStack(spacing: 0) {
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

    // MARK: - 阅读排版抽屉（6 套纸色 + 边距/段距/字号/行距/翻页全持久化）

    private var readerStyleSheet: some View {
        NavigationStack {
            Form {
                Section("纸张色调（6 套）") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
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
                if book?.mediaType == .comic {
                    Section("漫画阅读方向") {
                        Picker("阅读模式", selection: Binding(
                            get: { vm.settings.comicReadingMode },
                            set: { vm.updateComicReadingMode($0) }
                        )) {
                            ForEach(ComicReadingMode.allCases) { m in
                                Text(m.label).tag(m)
                            }
                        }
                        .pickerStyle(.segmented)
                    }
                } else {
                    Section("字号：\(Int(vm.settings.novelFontSize)) pt") {
                        Slider(
                            value: Binding(get: { vm.settings.novelFontSize }, set: { vm.updateNovelFontSize($0) }),
                            in: 13...30,
                            step: 1
                        )
                    }
                    Section("行距：\(Int(vm.settings.novelLineSpacing)) pt · 段距：\(Int(vm.settings.novelParagraphSpacing)) pt") {
                        Slider(
                            value: Binding(get: { vm.settings.novelLineSpacing }, set: { vm.updateNovelLineSpacing($0) }),
                            in: 4...24,
                            step: 1
                        )
                        Slider(
                            value: Binding(get: { vm.settings.novelParagraphSpacing }, set: { vm.updateNovelParagraphSpacing($0) }),
                            in: 4...28,
                            step: 2
                        )
                    }
                    Section("左右页边距：\(Int(vm.settings.novelHorizontalMargin)) pt") {
                        Slider(
                            value: Binding(get: { vm.settings.novelHorizontalMargin }, set: { vm.updateNovelHorizontalMargin($0) }),
                            in: 10...38,
                            step: 2
                        )
                    }
                    Section("翻页模式") {
                        Toggle("左右分页翻页（关闭则连续上下滚动）", isOn: Binding(
                            get: { vm.settings.novelPagedMode },
                            set: { vm.updateNovelPagedMode($0) }
                        ))
                    }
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
        .presentationDetents([.medium, .large])
    }

    // MARK: - 听书控制与音色定时设置抽屉

    private var readerTtsSettingsSheet: some View {
        NavigationStack {
            Form {
                Section("朗读控制") {
                    HStack {
                        Button(tts.isActive ? (tts.isPaused ? "继续朗读" : "暂停朗读") : "从头开始朗读") {
                            if tts.isActive { tts.togglePauseResume() }
                            else { startTtsFromParagraph(0) }
                        }
                        .buttonStyle(.borderedProminent)
                        Spacer()
                        if tts.isActive {
                            Button("停止听书", role: .destructive) {
                                tts.stop()
                                showTtsSheet = false
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                }

                Section("语速（\(String(format: "%.2f", vm.settings.ttsSpeechRate))）与音调（\(String(format: "%.2f", vm.settings.ttsPitch))）") {
                    Slider(
                        value: Binding(
                            get: { Double(vm.settings.ttsSpeechRate) },
                            set: { val in
                                vm.updateTtsSettings(rate: Float(val))
                                tts.speechRate = Float(val)
                            }
                        ),
                        in: 0.34...0.68,
                        step: 0.02
                    )
                    Slider(
                        value: Binding(
                            get: { Double(vm.settings.ttsPitch) },
                            set: { val in
                                vm.updateTtsSettings(pitch: Float(val))
                                tts.pitch = Float(val)
                            }
                        ),
                        in: 0.75...1.40,
                        step: 0.05
                    )
                    Toggle("章末自动连播下一章", isOn: Binding(
                        get: { vm.settings.ttsAutoNextChapter },
                        set: { val in
                            vm.updateTtsSettings(autoNext: val)
                            tts.autoNextChapter = val
                        }
                    ))
                }

                Section("睡眠定时") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ArchiveChip(title: "关闭", selected: tts.sleepMinutesRemaining == 0 && !tts.stopAfterCurrentChapter, palette: vm.palette) {
                                tts.setSleepTimer(minutes: 0, afterChapter: false)
                            }
                            ArchiveChip(title: "读完本章", selected: tts.stopAfterCurrentChapter, palette: vm.palette) {
                                tts.setSleepTimer(minutes: 0, afterChapter: true)
                            }
                            ForEach([15, 30, 60], id: \.self) { m in
                                ArchiveChip(title: "\(m) 分钟", selected: tts.sleepMinutesRemaining == m, palette: vm.palette) {
                                    tts.setSleepTimer(minutes: m, afterChapter: false)
                                }
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }

                let voices = tts.availableChineseVoices
                if !voices.isEmpty {
                    Section("中文朗读音色（可在系统设置下载增强音色）") {
                        ForEach(voices) { v in
                            Button {
                                vm.updateTtsSettings(voiceId: v.id)
                                tts.selectedVoiceId = v.id
                                if tts.isActive, let cur = tts.currentParagraphIndex {
                                    tts.speakParagraph(at: cur)
                                }
                            } label: {
                                HStack {
                                    Text(v.name).foregroundColor(vm.palette.inkPrimary)
                                    Text(v.qualityLabel)
                                        .font(.system(size: 10.5))
                                        .foregroundColor(vm.palette.inkMuted)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(vm.palette.surfaceSubtle)
                                        .clipShape(Capsule())
                                    Spacer()
                                    if vm.settings.ttsVoiceId == v.id {
                                        Image(systemName: "checkmark").foregroundColor(vm.palette.statusOk)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("听书设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { showTtsSheet = false }
                }
            }
        }
    }
}

private extension Array {
    subscript(safe index: Int) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}
