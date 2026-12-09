import SwiftUI
import UIKit
import UniformTypeIdentifiers

// MARK: - 书架视图（1:1 复刻 Android BookshelfScreen：立体书架 + 分组筛选排序 + 最近阅读抽屉 + 图书列表）

struct BookshelfView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    let onOpenSearch: () -> Void

    @State private var showFilterPanel = false
    @State private var showHistorySheet = false

    private var palette: ArchivePalette { vm.palette }

    private var shelfGroups: [String] {
        var result = ["全部藏书", "未分类"]
        for b in vm.shelfBooks {
            let g = b.shelfGroup.trimmingCharacters(in: .whitespacesAndNewlines)
            if !g.isEmpty && !result.contains(g) {
                result.append(g)
            }
        }
        return result
    }

    private var displayedBooks: [BookItem] {
        let base = vm.shelfBooks.filter { book in
            let g = book.shelfGroup.trimmingCharacters(in: .whitespacesAndNewlines)
            let effectiveGroup = g.isEmpty ? "未分类" : g
            let catOk = vm.shelfGroup == "全部藏书" || effectiveGroup == vm.shelfGroup
            let mediaOk: Bool
            switch vm.shelfMediaFilter {
            case .all: mediaOk = true
            case .novel: mediaOk = book.mediaType == .novel
            case .comic: mediaOk = book.mediaType == .comic
            }
            return catOk && mediaOk
        }
        switch vm.shelfSortOption {
        case .recentRead:
            return base.sorted { $0.lastReadAt > $1.lastReadAt }
        case .recentAdded:
            return base.sorted { $0.addedAt > $1.addedAt }
        case .titleAsc:
            return base.sorted { $0.title.localizedCompare($1.title) == .orderedAscending }
        case .catalogCode:
            return base.sorted { $0.catalogCode.localizedCompare($1.catalogCode) == .orderedAscending }
        }
    }

    var body: some View {
        let books = displayedBooks
        let safeIndex = books.isEmpty ? 0 : max(0, min(books.count - 1, vm.shelfSelectedIndex))
        let activeBook = books.isEmpty ? nil : books[safeIndex]
        let hasActiveFilter = vm.shelfMediaFilter != .all || vm.shelfSortOption != .recentRead

        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    // 顶栏（对齐 Android BookshelfScreen：书架 + 共 N 本收藏 + 时钟/搜索圆钮）
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("书架")
                                .font(.system(size: 24, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Text(vm.shelfBooks.isEmpty ? "个人藏书与阅读进度" : "共 \(vm.shelfBooks.count) 本收藏")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                        Spacer()

                        Button { showHistorySheet = true } label: {
                            Image(systemName: "clock")
                                .font(.system(size: 15, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .frame(width: 36, height: 36)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)

                        Button(action: onOpenSearch) {
                            Image(systemName: "magnifyingglass")
                                .font(.system(size: 15, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .frame(width: 36, height: 36)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)

                    ArchiveSectionHeaderView(
                        indexLabel: "Collection / Region",
                        title: "立体书架",
                        palette: palette
                    )

                    // 分组 + 筛选/排序 + 视图切换工具条（对齐 Android ArchiveFilterToolbar）
                    HStack(spacing: 8) {
                        Menu {
                            ForEach(shelfGroups, id: \.self) { g in
                                Button {
                                    vm.shelfGroup = g
                                    vm.shelfSelectedIndex = 0
                                } label: {
                                    HStack {
                                        Text(g)
                                        if vm.shelfGroup == g { Image(systemName: "checkmark") }
                                    }
                                }
                            }
                        } label: {
                            HStack(spacing: 5) {
                                Text(vm.shelfGroup)
                                    .font(.system(size: 13, weight: .medium))
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundColor(palette.inkMuted)
                            }
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(palette.surface)
                            .clipShape(Capsule())
                            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                        }

                        Spacer()

                        Text("\(books.count) 册")
                            .font(.system(size: 12, design: .monospaced))
                            .monospacedDigit()
                            .foregroundColor(palette.inkMuted)

                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) { showFilterPanel.toggle() }
                        } label: {
                            ZStack(alignment: .topTrailing) {
                                Image(systemName: "line.3.horizontal.decrease")
                                    .font(.system(size: 13.5, weight: .medium))
                                    .foregroundColor(showFilterPanel ? palette.primaryButtonFg : palette.inkSecondary)
                                    .frame(width: 32, height: 32)
                                    .background(showFilterPanel ? palette.primaryButtonBg : palette.surface)
                                    .clipShape(Circle())
                                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                                if hasActiveFilter && !showFilterPanel {
                                    Circle()
                                        .fill(palette.statusError)
                                        .frame(width: 6, height: 6)
                                        .offset(x: -1, y: 1)
                                }
                            }
                        }
                        .buttonStyle(.plain)

                        Button {
                            withAnimation(.easeInOut(duration: 0.18)) {
                                vm.shelfViewMode = (vm.shelfViewMode == .grid) ? .list : .grid
                            }
                        } label: {
                            Image(systemName: vm.shelfViewMode == .grid ? "list.bullet" : "square.grid.3x3")
                                .font(.system(size: 13.5))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 32, height: 32)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)

                    // 折叠筛选与排序面板
                    if showFilterPanel {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 8) {
                                ForEach(MediaFilter.allCases) { mf in
                                    ArchiveChip(title: mf.label, selected: vm.shelfMediaFilter == mf, palette: palette) {
                                        vm.shelfMediaFilter = mf
                                        vm.shelfSelectedIndex = 0
                                    }
                                }
                                Spacer()
                            }
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 6) {
                                    ForEach(BookSortOption.allCases) { opt in
                                        let active = vm.shelfSortOption == opt
                                        Button {
                                            vm.shelfSortOption = opt
                                            vm.shelfSelectedIndex = 0
                                        } label: {
                                            Text(opt.label)
                                                .font(.system(size: 12, weight: active ? .semibold : .regular))
                                                .foregroundColor(active ? palette.primaryButtonFg : palette.inkSecondary)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 5.5)
                                                .background(active ? palette.primaryButtonBg : palette.surface)
                                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                                                .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(palette.hairline, lineWidth: 0.75))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                    }

                    // ★ 3D 等轴测立体书架
                    IsometricBookshelf3DView(
                        books: books,
                        selectedIndex: safeIndex,
                        palette: palette,
                        height: 344,
                        emptyTitle: vm.shelfBooks.isEmpty ? "书架空空如也" : "当前分组为空",
                        emptyHint: "去「文库」或全网搜索收藏你喜欢的小说与漫画",
                        onSelectIndex: { idx in vm.shelfSelectedIndex = idx },
                        onOpenBook: onOpenBook
                    )

                    SelectedBookMetaBarView(
                        book: activeBook,
                        currentIndex: safeIndex,
                        totalCount: books.count,
                        palette: palette,
                        onPrevious: {
                            guard !books.isEmpty else { return }
                            vm.shelfSelectedIndex = safeIndex == 0 ? books.count - 1 : safeIndex - 1
                        },
                        onNext: {
                            guard !books.isEmpty else { return }
                            vm.shelfSelectedIndex = (safeIndex + 1) % books.count
                        },
                        onOpenBook: onOpenBook
                    )

                    // 下方图书列表
                    ArchiveSectionHeaderView(
                        indexLabel: "Collection / Region",
                        title: "图书列表",
                        palette: palette
                    ) {
                        Text("\(books.count) 册")
                            .font(.system(size: 12.5, design: .monospaced))
                            .monospacedDigit()
                            .foregroundColor(palette.inkMuted)
                    }
                    .padding(.top, 8)

                    if books.isEmpty {
                        ArchiveEmptyCard(
                            icon: "books.vertical",
                            title: "暂无收藏书籍",
                            subtitle: "在「文库」或全网搜索中将喜欢的小说、漫画加入书架，或导入本地 TXT 文档。",
                            actionTitle: "去搜索书籍",
                            palette: palette,
                            action: onOpenSearch
                        )
                        .padding(.horizontal, 16)
                    } else if vm.shelfViewMode == .grid {
                        let cols = [
                            GridItem(.flexible(), spacing: 12),
                            GridItem(.flexible(), spacing: 12),
                            GridItem(.flexible(), spacing: 12)
                        ]
                        LazyVGrid(columns: cols, spacing: 16) {
                            ForEach(books) { book in
                                Button { onOpenBook(book) } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        VStack(alignment: .leading, spacing: 5) {
                                            HStack {
                                                Text(book.isLocal ? "TXT" : book.mediaType.codePrefix)
                                                    .font(.system(size: 8.5, weight: .semibold, design: .monospaced))
                                                    .foregroundColor(palette.inkMuted)
                                                Spacer()
                                                Text(book.catalogCode)
                                                    .font(.system(size: 8.5, design: .monospaced))
                                                    .foregroundColor(palette.inkMuted)
                                                    .lineLimit(1)
                                            }
                                            ArchiveCoverView(
                                                urlString: book.coverUrl,
                                                referer: book.coverReferer,
                                                title: book.title,
                                                code: book.catalogCode,
                                                badge: book.isLocal ? "TXT" : book.mediaType.codePrefix,
                                                palette: palette,
                                                aspectRatio: 0.72,
                                                cornerRadius: 5
                                            )
                                        }
                                        .padding(6)
                                        .background(palette.surface)
                                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.75))

                                        Text(book.title)
                                            .font(.system(size: 12.5, weight: .medium))
                                            .foregroundColor(palette.inkPrimary)
                                            .lineLimit(2)
                                            .multilineTextAlignment(.leading)
                                        Text(book.lastChapterTitle.isEmpty ? book.author : book.lastChapterTitle)
                                            .font(.system(size: 10.5))
                                            .foregroundColor(palette.inkMuted)
                                            .lineLimit(1)
                                    }
                                }
                                .buttonStyle(.plain)
                                .contextMenu {
                                    Button(role: .destructive) { vm.toggleShelf(book) } label: {
                                        Label("移出书架", systemImage: "trash")
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    } else {
                        LazyVStack(spacing: 10) {
                            ForEach(books) { book in
                                shelfListRow(book)
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    Color.clear.frame(height: 92)
                }
            }
        }
        .sheet(isPresented: $showHistorySheet) {
            recentHistorySheet
        }
    }

    private func shelfListRow(_ book: BookItem) -> some View {
        Button { onOpenBook(book) } label: {
            HStack(spacing: 12) {
                ArchiveCoverView(
                    urlString: book.coverUrl,
                    referer: book.coverReferer,
                    title: book.title,
                    code: book.catalogCode,
                    badge: book.isLocal ? "TXT" : book.mediaType.codePrefix,
                    palette: palette,
                    cornerRadius: 8
                )
                .frame(width: 56)

                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(book.title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(book.isLocal ? "本地" : book.sourceName)
                            .font(.system(size: 10.5))
                            .foregroundColor(palette.inkMuted)
                            .lineLimit(1)
                    }
                    Text(book.author.isEmpty ? "佚名" : book.author)
                        .font(.system(size: 12.5))
                        .foregroundColor(palette.inkSecondary)
                    Text(book.lastChapterTitle.isEmpty ? "尚未开始阅读" : "读至：\(book.lastChapterTitle)")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                        .lineLimit(1)
                }
            }
            .padding(12)
            .background(palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button(role: .destructive) { vm.toggleShelf(book) } label: {
                Label("移出书架", systemImage: "trash")
            }
        }
    }

    private var recentHistorySheet: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Reading log · \(vm.historyBooks.count) 条记录")
                        .font(.system(size: 11.5, design: .monospaced))
                        .foregroundColor(palette.inkMuted)

                    if vm.historyBooks.isEmpty {
                        ArchiveEmptyCard(
                            icon: "clock",
                            title: "暂无阅读记录",
                            subtitle: "打开过的小说与漫画会自动记录在这里，随时续读。",
                            actionTitle: nil,
                            palette: palette
                        )
                        .padding(.top, 12)
                    } else {
                        ForEach(vm.historyBooks.prefix(15)) { item in
                            Button {
                                showHistorySheet = false
                                onOpenBook(item)
                            } label: {
                                HStack(spacing: 12) {
                                    ArchiveCoverView(
                                        urlString: item.coverUrl,
                                        referer: item.coverReferer,
                                        title: item.title,
                                        code: item.catalogCode,
                                        badge: item.mediaType.codePrefix,
                                        palette: palette,
                                        cornerRadius: 7
                                    )
                                    .frame(width: 48)
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(item.title)
                                            .font(.system(size: 14.5, weight: .semibold))
                                            .foregroundColor(palette.inkPrimary)
                                            .lineLimit(1)
                                        Text(item.lastChapterTitle.isEmpty ? "\(item.author) · \(item.sourceName)" : "上次读至：\(item.lastChapterTitle)")
                                            .font(.system(size: 12))
                                            .foregroundColor(palette.inkMuted)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 11.5))
                                        .foregroundColor(palette.inkMuted)
                                }
                                .padding(11)
                                .background(palette.surface)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.75))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(16)
            }
            .background(palette.background.ignoresSafeArea())
            .navigationTitle("最近阅读")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { showHistorySheet = false }
                }
            }
        }
    }
}

// MARK: - 本地藏书视图（同步配备 3D 立体错落立架，对齐 Android LocalArchiveScreen）

struct LocalArchiveView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void

    @State private var showTxtImporter = false
    @State private var selectedLocalIdx = 0
    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        let books = vm.localBooks
        let safeIdx = books.isEmpty ? 0 : max(0, min(books.count - 1, selectedLocalIdx))
        let activeBook = books.isEmpty ? nil : books[safeIdx]

        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("本地")
                                .font(.system(size: 24, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Text("LOCAL ARCHIVE · \(books.count) 册文档")
                                .font(.system(size: 10, weight: .medium, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }
                        Spacer()
                        Button { showTxtImporter = true } label: {
                            Label("导入 TXT", systemImage: "plus")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(palette.primaryButtonFg)
                                .padding(.horizontal, 13)
                                .padding(.vertical, 8)
                                .background(palette.primaryButtonBg)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)

                    if books.isEmpty {
                        ArchiveEmptyCard(
                            icon: "doc.text",
                            title: "尚无本地藏书",
                            subtitle: "支持从 iPhone / iPad「文件」App 导入 UTF-8 或 GBK/GB18030 编码的 TXT 小说，自动智能识别章节目录。",
                            actionTitle: "选择本地 TXT 文件",
                            palette: palette
                        ) {
                            showTxtImporter = true
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                    } else {
                        IsometricBookshelf3DView(
                            books: books,
                            selectedIndex: safeIdx,
                            palette: palette,
                            height: 332,
                            onSelectIndex: { selectedLocalIdx = $0 },
                            onOpenBook: onOpenBook
                        )

                        SelectedBookMetaBarView(
                            book: activeBook,
                            currentIndex: safeIdx,
                            totalCount: books.count,
                            palette: palette,
                            onPrevious: {
                                selectedLocalIdx = safeIdx == 0 ? books.count - 1 : safeIdx - 1
                            },
                            onNext: {
                                selectedLocalIdx = (safeIdx + 1) % books.count
                            },
                            onOpenBook: onOpenBook
                        )

                        ArchiveSectionHeaderView(
                            indexLabel: "Local / Files",
                            title: "本地书目",
                            palette: palette
                        ) {
                            Text("\(books.count) 册")
                                .font(.system(size: 12.5, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }
                        .padding(.top, 4)

                        LazyVStack(spacing: 10) {
                            ForEach(books) { book in
                                Button { onOpenBook(book) } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: "doc.plaintext")
                                            .font(.system(size: 22, weight: .light))
                                            .foregroundColor(palette.inkPrimary)
                                            .frame(width: 44, height: 56)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text(book.title)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundColor(palette.inkPrimary)
                                                .lineLimit(1)
                                            Text("\(book.status) · \(book.wordCount)")
                                                .font(.system(size: 12))
                                                .foregroundColor(palette.inkSecondary)
                                            Text(book.lastChapterTitle.isEmpty ? "点击立即阅读" : "上次读到：\(book.lastChapterTitle)")
                                                .font(.system(size: 11.5))
                                                .foregroundColor(palette.inkMuted)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                    }
                                    .padding(12)
                                    .background(palette.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                                }
                                .buttonStyle(.plain)
                                .contextMenu {
                                    Button(role: .destructive) { vm.deleteLocalBook(book) } label: {
                                        Label("删除本地文档", systemImage: "trash")
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    Color.clear.frame(height: 92)
                }
            }
        }
        .fileImporter(
            isPresented: $showTxtImporter,
            allowedContentTypes: [.plainText],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                for u in urls { vm.importLocalNovelFile(from: u) }
            }
        }
    }
}

// MARK: - 我的 / 设置中心（1:1 复刻 Android ProfileScreen：日夜快切 + 三等高统计 + 历史直达 + 8套迷你书盒主题色卡 + 并发线程 + 扩展管理）

struct ProfileView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenSourceManager: () -> Void
    let onOpenBrowseHistory: () -> Void

    @State private var showBackupImporter = false
    @State private var exportedBackupUrl: URL? = nil
    @State private var isCheckingUpdate = false
    @State private var updateService = AppUpdateService()
    @State private var detectedRelease: IOSReleaseInfo? = nil
    @State private var useChinaMirror = false

    private var palette: ArchivePalette { vm.palette }
    private var enabledBookSourceCount: Int { vm.bookSources.filter(\.enabled).count }
    private var totalHistoryCount: Int { vm.historyBooks.count + vm.videoHistory.count }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // 顶栏：我的 + 一键日夜快切圆钮（对齐 Android）
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("我的")
                                .font(.system(size: 24, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Text("馆藏、历史与个性化设置")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                        Spacer()
                        Button {
                            withAnimation(.easeInOut(duration: 0.22)) {
                                vm.toggleQuickDarkTheme()
                            }
                        } label: {
                            Image(systemName: vm.isDarkTheme ? "sun.max" : "moon")
                                .font(.system(size: 15, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .frame(width: 36, height: 36)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)

                    // 三栏严格等高纯数字统计卡（对齐 Android ArchiveStatCell）
                    HStack(spacing: 10) {
                        statCard(label: "书架藏书", value: "\(vm.shelfBooks.count)", unit: "本")
                        statCard(label: "本地档案", value: "\(vm.localBooks.count)", unit: "册")
                        statCard(label: "启用书源", value: "\(enabledBookSourceCount)", unit: "/\(vm.bookSources.count)")
                    }
                    .padding(.horizontal, 16)

                    // 醒目直达「历史浏览」卡片（阅读历史 + 观影历史聚合，对齐 Android）
                    Button(action: onOpenBrowseHistory) {
                        HStack(spacing: 12) {
                            Image(systemName: "clock")
                                .font(.system(size: 16, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .frame(width: 38, height: 38)
                                .background(palette.surfaceRaised)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.6))

                            VStack(alignment: .leading, spacing: 2) {
                                Text("历史浏览")
                                    .font(.system(size: 14.5, weight: .semibold))
                                    .foregroundColor(palette.inkPrimary)
                                Text(totalHistoryCount == 0
                                     ? "查看最近读过的小说漫画与看过的影视"
                                     : "阅读 \(vm.historyBooks.count) 条 · 观影 \(vm.videoHistory.count) 条，点击随时续看")
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkMuted)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Text("\(totalHistoryCount)")
                                .font(.system(size: 13, design: .monospaced))
                                .monospacedDigit()
                                .foregroundColor(palette.inkSecondary)
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(palette.inkMuted)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 13)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.borderStrong, lineWidth: 0.8))
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 16)

                    // 主题外观（分组日间纸色 + 夜间墨色，内置迷你 3D 书盒预览，对齐 Android ThemePresetCard）
                    VStack(alignment: .leading, spacing: 10) {
                        ArchiveSectionHeaderView(title: "主题外观", palette: palette) {
                            Text(vm.settings.themePreset.displayName)
                                .font(.system(size: 11.5, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }

                        themePresetGroup(
                            caption: "日间纸色 · Light",
                            presets: ArchiveThemePreset.allCases.filter { !$0.isDark }
                        )
                        themePresetGroup(
                            caption: "夜间墨色 · Dark",
                            presets: ArchiveThemePreset.allCases.filter { $0.isDark }
                        )
                    }

                    // 显示与搜索并发设置（对齐 Android）
                    VStack(spacing: 0) {
                        HStack(spacing: 12) {
                            Image(systemName: "squareshape.split.3x3")
                                .font(.system(size: 16))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("档案方格底纸")
                                    .font(.system(size: 14, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                Text("在主页背景显示极细低对比建筑参考网格线")
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkMuted)
                            }
                            Spacer()
                            Toggle("", isOn: Binding(
                                get: { vm.settings.showShelfGridLines },
                                set: { _ in vm.toggleShelfGridLines() }
                            ))
                            .labelsHidden()
                            .tint(palette.primaryButtonBg)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)

                        Divider().background(palette.hairline).padding(.leading, 50)

                        HStack(spacing: 12) {
                            Image(systemName: "bolt.horizontal")
                                .font(.system(size: 16))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("搜索与换源并发线程")
                                    .font(.system(size: 14, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                Text("同时检索多个书源兼顾速度与功耗")
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkMuted)
                            }
                            Spacer()
                            HStack(spacing: 3) {
                                ForEach([8, 12, 16], id: \.self) { cnt in
                                    let active = vm.settings.searchConcurrency == cnt
                                    Button { vm.updateSearchConcurrency(cnt) } label: {
                                        Text("\(cnt)")
                                            .font(.system(size: 11, design: .monospaced))
                                            .foregroundColor(active ? palette.primaryButtonFg : palette.inkSecondary)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 5)
                                            .background(active ? palette.primaryButtonBg : Color.clear)
                                            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(2)
                            .background(palette.surfaceSubtle)
                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(palette.hairline, lineWidth: 0.7))
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                    }
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                    .padding(.horizontal, 16)

                    // 书源与影视扩展（对齐 Android）
                    ArchiveSectionHeaderView(title: "书源与影视扩展", palette: palette)

                    VStack(spacing: 0) {
                        profileActionRow(
                            icon: "globe",
                            title: "已装书源管理",
                            meta: "\(enabledBookSourceCount) 个启用",
                            subtitle: "开关、测速校验、网页同步 Cookie、精品源库与编辑",
                            action: onOpenSourceManager
                        )
                        Divider().background(palette.hairline).padding(.leading, 50)
                        if let backupUrl = exportedBackupUrl {
                            ShareLink(item: backupUrl) {
                                HStack(spacing: 12) {
                                    Image(systemName: "square.and.arrow.up")
                                        .font(.system(size: 16))
                                        .foregroundColor(palette.statusOk)
                                        .frame(width: 24)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("分享 / 保存已生成的备份 JSON")
                                            .font(.system(size: 14, weight: .semibold))
                                            .foregroundColor(palette.statusOk)
                                        Text(backupUrl.lastPathComponent)
                                            .font(.system(size: 12))
                                            .foregroundColor(palette.inkMuted)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(palette.inkMuted)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 13)
                            }
                            .buttonStyle(.plain)
                        } else {
                            profileActionRow(
                                icon: "externaldrive.badge.plus",
                                title: "导出数据备份",
                                meta: "JSON",
                                subtitle: "一键打包全部书源、影视源与书架，方便跨机迁移",
                                action: {
                                    if let u = vm.exportBackupArchiveUrl() {
                                        exportedBackupUrl = u
                                        vm.showToast("备份文件已生成，点击上方按钮即可保存或分享")
                                    } else {
                                        vm.showToast("生成备份失败")
                                    }
                                }
                            )
                        }
                        Divider().background(palette.hairline).padding(.leading, 50)
                        profileActionRow(
                            icon: "tray.and.arrow.down",
                            title: "恢复备份 / 导入本地书源",
                            meta: ".json",
                            subtitle: "支持导入全量备份或 Android / Legado 书源文件",
                            action: { showBackupImporter = true }
                        )
                        Divider().background(palette.hairline).padding(.leading, 50)
                        profileActionRow(
                            icon: "arrow.triangle.2.circlepath.circle",
                            title: "检查软件更新",
                            meta: isCheckingUpdate ? "检查中..." : "v\(AppUpdateService.currentVersionName)",
                            subtitle: "直连云端最新 Release（内置国内加速，应用内直下 .ipa）",
                            action: {
                                guard !isCheckingUpdate else { return }
                                isCheckingUpdate = true
                                Task {
                                    do {
                                        let info = try await updateService.checkForUpdate()
                                        await MainActor.run {
                                            isCheckingUpdate = false
                                            if info.hasUpdate {
                                                detectedRelease = info
                                            } else {
                                                vm.showToast("当前已是最新版本 v\(info.currentVersionName) (Build \(info.currentBuildNumber))")
                                            }
                                        }
                                    } catch {
                                        await MainActor.run {
                                            isCheckingUpdate = false
                                            vm.showToast("检查更新失败：\(error.localizedDescription)")
                                        }
                                    }
                                }
                            }
                        )
                    }
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                    .padding(.horizontal, 16)

                    // 关于图书馆（对齐 Android 底部信息）
                    ArchiveSectionHeaderView(title: "关于图书馆", palette: palette)
                    Text("图书馆 · Library Archive iOS v\(AppUpdateService.currentVersionName) (Build \(AppUpdateService.currentBuildNumber))\n与 Android 版 1:1 视觉与功能对齐的纯净阅读与观影工具：配备 120Hz 3D 等轴测立体交互书架、Legado 3.0 小说/漫画双频道书源引擎、原生影视解析引擎（支持双龙/饭太硬单多仓、金牌文采秒播、AppGet/AppQi 蓝光加密接口、巴士动漫、苹果 CMS、XBPQ、B站、豆瓣、网盘网页登录与 M3U 直播单）及应用内流式自更新。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.inkMuted)
                        .lineSpacing(3.5)
                        .padding(.horizontal, 16)

                    Color.clear.frame(height: 92)
                }
            }
        }
        .fileImporter(
            isPresented: $showBackupImporter,
            allowedContentTypes: [.json, .plainText],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let first = urls.first {
                vm.importBackupOrSourcesFile(from: first)
            }
        }
        .sheet(item: $detectedRelease) { info in
            IOSUpdateSheetView(
                info: info,
                service: updateService,
                useChinaMirror: $useChinaMirror,
                palette: palette,
                onToast: { vm.showToast($0) }
            )
        }
    }

    private func themePresetGroup(caption: String, presets: [ArchiveThemePreset]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(caption)
                .font(.system(size: 11, design: .monospaced))
                .foregroundColor(palette.inkMuted)
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(presets) { preset in
                        let p = preset.palette
                        let selected = vm.settings.themePreset == preset
                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                vm.updateThemePreset(preset)
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                // 迷你档案书盒色卡预览窗（复刻 Android ThemePresetCard）
                                ZStack(alignment: .bottomLeading) {
                                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                                        .fill(p.background)
                                        .frame(width: 116, height: 50)
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 7, style: .continuous)
                                                .stroke(p.hairline, lineWidth: 0.7)
                                        )
                                    HStack(spacing: 4) {
                                        // 迷你书脊 + 书盒正面
                                        HStack(spacing: 0) {
                                            Rectangle().fill(p.bookBoardSpine).frame(width: 6, height: 28)
                                            Rectangle().fill(p.bookBoardFront).frame(width: 18, height: 28)
                                        }
                                        .clipShape(RoundedRectangle(cornerRadius: 2))
                                        .overlay(RoundedRectangle(cornerRadius: 2).stroke(p.bookEdge, lineWidth: 0.6))

                                        VStack(alignment: .leading, spacing: 3) {
                                            RoundedRectangle(cornerRadius: 1.5).fill(p.inkPrimary).frame(width: 44, height: 4)
                                            RoundedRectangle(cornerRadius: 1.5).fill(p.inkMuted).frame(width: 28, height: 3)
                                        }
                                    }
                                    .padding(8)
                                }

                                HStack(spacing: 4) {
                                    Text(preset.displayName)
                                        .font(.system(size: 13, weight: selected ? .semibold : .medium))
                                        .foregroundColor(palette.inkPrimary)
                                        .lineLimit(1)
                                    Spacer(minLength: 0)
                                    if selected {
                                        Rectangle()
                                            .fill(palette.inkPrimary)
                                            .frame(width: 5, height: 5)
                                    }
                                }
                                Text(preset.subtitle)
                                    .font(.system(size: 10))
                                    .foregroundColor(palette.inkMuted)
                                    .lineLimit(1)
                            }
                            .padding(8)
                            .frame(width: 132)
                            .background(palette.surface)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .stroke(selected ? palette.inkPrimary : palette.hairline, lineWidth: selected ? 1.4 : 0.75)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func statCard(label: String, value: String, unit: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(.system(size: 12))
                .foregroundColor(palette.inkMuted)
            HStack(alignment: .lastTextBaseline, spacing: 2) {
                Text(value)
                    .font(.system(size: 24, weight: .medium, design: .monospaced))
                    .monospacedDigit()
                    .foregroundColor(palette.inkPrimary)
                    .lineLimit(1)
                Text(unit)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(palette.inkMuted)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12)
        .padding(.vertical, 13)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private func profileActionRow(icon: String, title: String, meta: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 16))
                    .foregroundColor(palette.inkSecondary)
                    .frame(width: 24)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.inkPrimary)
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundColor(palette.inkMuted)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                Text(meta)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(palette.inkMuted)
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(palette.inkMuted)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 13)
        }
        .buttonStyle(.plain)
    }
}

// MARK: - 文库全网搜索（含历史搜索）

struct BookSearchView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    @State private var inputText = ""

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass").foregroundColor(palette.inkMuted)
                        TextField("搜索书名 / 作者", text: $inputText)
                            .submitLabel(.search)
                            .onSubmit { vm.searchBooks(inputText) }
                        if !inputText.isEmpty {
                            Button { inputText = "" } label: {
                                Image(systemName: "xmark.circle.fill").foregroundColor(palette.inkMuted)
                            }
                        }
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 9)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    Button(vm.isSearchingBooks ? "停止" : "搜索") {
                        if vm.isSearchingBooks { vm.stopBookSearch() }
                        else { vm.searchBooks(inputText) }
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.primaryButtonFg)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .padding(16)

                if vm.isSearchingBooks {
                    ProgressView(value: Double(vm.bookSearchChecked), total: Double(max(1, vm.bookSearchTotal)))
                        .tint(palette.inkPrimary)
                        .padding(.horizontal, 16)
                    Text("已检索 \(vm.bookSearchChecked)/\(vm.bookSearchTotal) 个书源 · 找到 \(vm.bookSearchResults.count) 条")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                        .padding(.vertical, 6)
                }

                if vm.bookSearchResults.isEmpty && !vm.isSearchingBooks {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            if !vm.settings.bookSearchHistory.isEmpty {
                                HStack {
                                    Text("历史搜索")
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                    Spacer()
                                    Button("清空") { vm.clearBookSearchHistory() }
                                        .font(.system(size: 12.5))
                                        .foregroundColor(palette.inkMuted)
                                }
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 80), spacing: 8)], spacing: 8) {
                                    ForEach(vm.settings.bookSearchHistory, id: \.self) { kw in
                                        ArchiveChip(title: kw, selected: false, palette: palette) {
                                            inputText = kw
                                            vm.searchBooks(kw)
                                        }
                                    }
                                }
                            } else {
                                ArchiveEmptyCard(
                                    icon: "magnifyingglass",
                                    title: "全网书源并发检索",
                                    subtitle: "输入书名或作者，将并行检索所有已启用的 Legado 小说与漫画书源。",
                                    actionTitle: nil,
                                    palette: palette
                                )
                            }
                        }
                        .padding(16)
                    }
                } else {
                    List {
                        ForEach(vm.bookSearchResults) { book in
                            Button { onOpenBook(book) } label: {
                                HStack(spacing: 12) {
                                    ArchiveCoverView(
                                        urlString: book.coverUrl,
                                        referer: book.coverReferer,
                                        title: book.title,
                                        code: book.catalogCode,
                                        badge: book.mediaType.codePrefix,
                                        palette: palette,
                                        cornerRadius: 7
                                    )
                                    .frame(width: 52)
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(book.title)
                                            .font(.system(size: 14.5, weight: .semibold))
                                            .foregroundColor(palette.inkPrimary)
                                            .lineLimit(1)
                                        Text("\(book.author) · \(book.sourceName)")
                                            .font(.system(size: 12))
                                            .foregroundColor(palette.inkSecondary)
                                        if !book.latestChapter.isEmpty {
                                            Text(book.latestChapter)
                                                .font(.system(size: 11))
                                                .foregroundColor(palette.inkMuted)
                                                .lineLimit(1)
                                        }
                                    }
                                }
                            }
                            .listRowBackground(palette.surface)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
        }
        .navigationTitle("文库搜索")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { inputText = vm.bookSearchQuery }
    }
}

// MARK: - 影视聚合搜索（含历史搜索）

struct VideoSearchView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @State private var inputText = ""
    @State private var selectedVideo: VideoItem? = nil

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    TextField("搜索影片名 / 番剧 / 频道", text: $inputText)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 9)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                        .submitLabel(.search)
                        .onSubmit { vm.searchVideos(inputText) }

                    Button("搜索") { vm.searchVideos(inputText) }
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(palette.primaryButtonFg)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(palette.primaryButtonBg)
                        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .padding(16)

                if vm.isSearchingVideos {
                    ProgressView("多站聚合检索中...").padding()
                }

                if vm.videoSearchResults.isEmpty && !vm.isSearchingVideos {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            if !vm.settings.videoSearchHistory.isEmpty {
                                HStack {
                                    Text("影视搜索历史").font(.system(size: 14, weight: .semibold))
                                    Spacer()
                                    Button("清空") { vm.clearVideoSearchHistory() }.font(.system(size: 12.5))
                                }
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 80), spacing: 8)], spacing: 8) {
                                    ForEach(vm.settings.videoSearchHistory, id: \.self) { kw in
                                        ArchiveChip(title: kw, selected: false, palette: palette) {
                                            inputText = kw
                                            vm.searchVideos(kw)
                                        }
                                    }
                                }
                            } else {
                                ArchiveEmptyCard(
                                    icon: "film.stack",
                                    title: "全网影视并发检索",
                                    subtitle: "输入片名或剧集，自动并发搜索已导入的秒播、蓝光、CMS、动漫及 B 站站点。",
                                    actionTitle: nil,
                                    palette: palette
                                )
                            }
                        }
                        .padding(16)
                    }
                } else {
                    List {
                        ForEach(vm.videoSearchResults) { item in
                            Button { selectedVideo = item } label: {
                                HStack(spacing: 12) {
                                    ArchiveCoverView(
                                        urlString: item.posterUrl,
                                        referer: nil,
                                        title: item.title,
                                        code: item.catalogCode,
                                        badge: "VD",
                                        palette: palette,
                                        cornerRadius: 7
                                    )
                                    .frame(width: 52)
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(item.title)
                                            .font(.system(size: 14.5, weight: .semibold))
                                            .foregroundColor(palette.inkPrimary)
                                        Text("\(item.sourceName) · \(item.status)")
                                            .font(.system(size: 12))
                                            .foregroundColor(palette.inkMuted)
                                    }
                                }
                            }
                            .listRowBackground(palette.surface)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
        }
        .navigationTitle("影视搜索")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { inputText = vm.videoSearchQuery }
        .fullScreenCover(item: $selectedVideo) { item in
            VideoDetailAndPlayerView(item: item).environmentObject(vm)
        }
    }
}

// MARK: - 历史浏览（阅读 + 观影双栏记录）

struct BrowseHistoryView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void

    @State private var tab = 0
    @State private var selectedVideo: VideoItem? = nil
    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                Picker("", selection: $tab) {
                    Text("阅读历史 (\(vm.historyBooks.count))").tag(0)
                    Text("观影历史 (\(vm.videoHistory.count))").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(16)

                if tab == 0 {
                    if vm.historyBooks.isEmpty {
                        ArchiveEmptyCard(icon: "clock", title: "暂无阅读记录", subtitle: "阅读过的书籍将自动记录在这里。", actionTitle: nil, palette: palette)
                            .padding(16)
                        Spacer()
                    } else {
                        List(vm.historyBooks) { book in
                            Button { onOpenBook(book) } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(book.title).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.inkPrimary)
                                    Text("\(book.author) · \(book.sourceName)\(book.lastChapterTitle.isEmpty ? "" : " · \(book.lastChapterTitle)")")
                                        .font(.system(size: 12)).foregroundColor(palette.inkMuted)
                                }
                            }
                            .listRowBackground(palette.surface)
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                    }
                } else {
                    if vm.videoHistory.isEmpty {
                        ArchiveEmptyCard(icon: "film", title: "暂无观影记录", subtitle: "放映过的影片与进度将自动保存在这里。", actionTitle: nil, palette: palette)
                            .padding(16)
                        Spacer()
                    } else {
                        List(vm.videoHistory) { v in
                            Button { selectedVideo = v } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(v.title).font(.system(size: 15, weight: .semibold)).foregroundColor(palette.inkPrimary)
                                    Text("\(v.sourceName) · \(v.lastEpisodeTitle.isEmpty ? v.status : v.lastEpisodeTitle)")
                                        .font(.system(size: 12)).foregroundColor(palette.inkMuted)
                                }
                            }
                            .listRowBackground(palette.surface)
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                    }
                }
            }
        }
        .navigationTitle("历史浏览")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("清空") {
                    if tab == 0 { vm.clearBookHistory() }
                    else { vm.clearVideoHistory() }
                }
            }
        }
        .fullScreenCover(item: $selectedVideo) { item in
            VideoDetailAndPlayerView(item: item).environmentObject(vm)
        }
    }
}

// MARK: - iOS 软件更新弹窗（应用内流式下载 .ipa + 一键导出存文件/签名工具 + 巨魔/SideStore 直装）

struct IOSUpdateSheetView: View {
    let info: IOSReleaseInfo
    let service: AppUpdateService
    @Binding var useChinaMirror: Bool
    let palette: ArchivePalette
    let onToast: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var isDownloading = false
    @State private var downloadProgress: Double = 0
    @State private var statusText: String = ""
    @State private var downloadedIpaUrl: URL? = nil

    private var activeUrl: String {
        info.downloadUrl(useChinaMirror: useChinaMirror)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("发现新版本 v\(info.versionName)")
                                .font(.system(size: 20, weight: .bold))
                                .foregroundColor(palette.inkPrimary)
                            Spacer()
                            if !info.formattedSize.isEmpty {
                                Text(info.formattedSize)
                                    .font(.system(size: 12, design: .monospaced))
                                    .foregroundColor(palette.inkMuted)
                            }
                        }
                        Text("当前 v\(info.currentVersionName) (Build \(info.currentBuildNumber)) → 最新 v\(info.versionName) (Build \(info.buildNumber))")
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Text("更新说明")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                        Text(info.releaseNotes)
                            .font(.system(size: 13.5))
                            .foregroundColor(palette.inkSecondary)
                            .lineSpacing(4)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    if isDownloading || !statusText.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            ProgressView(value: downloadProgress, total: 1.0)
                                .tint(palette.inkPrimary)
                            Text(statusText)
                                .font(.system(size: 12, design: .monospaced))
                                .foregroundColor(palette.inkSecondary)
                        }
                        .padding(12)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                    }

                    VStack(spacing: 10) {
                        if let localIpa = downloadedIpaUrl {
                            ShareLink(item: localIpa) {
                                Label("保存新版 .ipa 到「文件」或发送给签名工具", systemImage: "square.and.arrow.up.fill")
                                    .font(.system(size: 14.5, weight: .semibold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                                    .background(palette.statusOk)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                        } else {
                            Button {
                                startInAppDownload()
                            } label: {
                                HStack(spacing: 8) {
                                    if isDownloading { ProgressView().tint(palette.primaryButtonFg) }
                                    Label(isDownloading ? "正在应用内下载 .ipa..." : "应用内直接下载新版 .ipa（免跳转防拦截）", systemImage: "arrow.down.circle.fill")
                                        .font(.system(size: 14, weight: .semibold))
                                }
                                .foregroundColor(palette.primaryButtonFg)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(palette.primaryButtonBg)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .disabled(isDownloading)
                        }

                        HStack(spacing: 10) {
                            Button {
                                if !AppUpdateService.openInstallerScheme(schemePrefix: "apple-magnifier://install?url=", ipaUrl: activeUrl) {
                                    onToast("当前设备未检测到 TrollStore 巨魔商店，请使用上方应用内下载")
                                }
                            } label: {
                                Label("巨魔直装", systemImage: "wand.and.stars")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(palette.inkPrimary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 11)
                                    .background(palette.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                            }

                            Button {
                                let ok = AppUpdateService.openInstallerScheme(schemePrefix: "sidestore://install?url=", ipaUrl: activeUrl)
                                    || AppUpdateService.openInstallerScheme(schemePrefix: "altstore://install?url=", ipaUrl: activeUrl)
                                if !ok {
                                    onToast("未检测到 SideStore / AltStore，请使用上方应用内下载")
                                }
                            } label: {
                                Label("SideStore 直装", systemImage: "arrow.clockwise.circle")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(palette.inkPrimary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 11)
                                    .background(palette.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                            }
                        }

                        HStack(spacing: 10) {
                            Button {
                                AppUpdateService.openInBrowser(info.rawDownloadUrl)
                            } label: {
                                Label("Safari 官方直链", systemImage: "safari")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(palette.inkSecondary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(palette.surfaceSubtle)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }

                            Button {
                                UIPasteboard.general.string = info.rawDownloadUrl
                                onToast("已复制 GitHub 官方 .ipa 直链")
                            } label: {
                                Label("复制官方直链", systemImage: "doc.on.doc")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(palette.inkSecondary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(palette.surfaceSubtle)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                        }
                    }

                    Toggle(isOn: $useChinaMirror) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("应用内下载优先使用国内镜像")
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                            Text("默认官方直连并在失败时自动切镜像，无代理地区可主动开启")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                    }
                    .tint(palette.primaryButtonBg)
                    .padding(12)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    Text("提示：覆盖安装不会清除你的书架、书源、片源与阅读记录。")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                }
                .padding(16)
            }
            .background(palette.background.ignoresSafeArea())
            .navigationTitle("软件更新")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }

    private func startInAppDownload() {
        isDownloading = true
        downloadProgress = 0
        statusText = "正在连接更新通道下载新版 .ipa..."
        Task {
            do {
                let localUrl = try await service.downloadIpaInApp(info: info, preferMirrorFirst: useChinaMirror) { done, total in
                    let mbDone = Double(done) / (1024.0 * 1024.0)
                    let pct = total > 0 ? min(1.0, Double(done) / Double(total)) : 0
                    Task { @MainActor in
                        self.downloadProgress = pct
                        if total > 0 {
                            let mbTot = Double(total) / (1024.0 * 1024.0)
                            self.statusText = String(format: "已下载 %.2f / %.2f MB (%d%%)", mbDone, mbTot, Int(pct * 100))
                        } else {
                            self.statusText = String(format: "已下载 %.2f MB...", mbDone)
                        }
                    }
                }
                await MainActor.run {
                    self.isDownloading = false
                    self.downloadProgress = 1.0
                    self.downloadedIpaUrl = localUrl
                    self.statusText = "下载完成（已校验有效 IPA）！点上方绿色按钮即可存入「文件」或发送给 SideStore / 轻松签 / 巨魔。"
                }
            } catch {
                await MainActor.run {
                    self.isDownloading = false
                    self.statusText = "下载失败：\(error.localizedDescription)"
                    onToast("应用内下载失败，可尝试切换国内镜像或官方直链")
                }
            }
        }
    }
}
