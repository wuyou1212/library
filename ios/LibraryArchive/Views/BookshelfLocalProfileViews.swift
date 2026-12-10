import SwiftUI
import UIKit
import UniformTypeIdentifiers

// MARK: - 书架视图（v2.1.0 对齐 Android BookshelfScreen：立体书架 + 全格式徽标 + 本地封面 + 分组排序 + 最近阅读）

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

                    ArchiveSectionHeaderView(indexLabel: "Collection / Region", title: "立体书架", palette: palette)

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

                    ArchiveSectionHeaderView(indexLabel: "Collection / Region", title: "图书列表", palette: palette) {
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
                            subtitle: "在「文库」或全网搜索中将喜欢的小说、漫画加入书架，或导入本地 TXT / EPUB / CBZ 档案。",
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
                                let badge = book.isLocal ? book.displayLocalFormat : book.mediaType.codePrefix
                                Button { onOpenBook(book) } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        VStack(alignment: .leading, spacing: 5) {
                                            HStack {
                                                Text(badge)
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
                                                badge: badge,
                                                palette: palette,
                                                aspectRatio: 0.72,
                                                cornerRadius: 5,
                                                localFilePath: book.coverFilePath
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
                            ForEach(books) { book in shelfListRow(book) }
                        }
                        .padding(.horizontal, 16)
                    }

                    Color.clear.frame(height: 92)
                }
            }
        }
        .sheet(isPresented: $showHistorySheet) { recentHistorySheet }
    }

    private func shelfListRow(_ book: BookItem) -> some View {
        let badge = book.isLocal ? book.displayLocalFormat : book.mediaType.codePrefix
        return Button { onOpenBook(book) } label: {
            HStack(spacing: 12) {
                ArchiveCoverView(
                    urlString: book.coverUrl,
                    referer: book.coverReferer,
                    title: book.title,
                    code: book.catalogCode,
                    badge: badge,
                    palette: palette,
                    cornerRadius: 8,
                    localFilePath: book.coverFilePath
                )
                .frame(width: 56)

                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(book.title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(book.isLocal ? "本地 \(book.displayLocalFormat)" : book.sourceName)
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
                        ForEach(vm.historyBooks.prefix(20)) { item in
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
                                        badge: item.isLocal ? item.displayLocalFormat : item.mediaType.codePrefix,
                                        palette: palette,
                                        cornerRadius: 7,
                                        localFilePath: item.coverFilePath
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

// MARK: - 本地藏书视图（全面支持 TXT / EPUB / CBZ / ZIP + 封面提取 + 格式筛选 + 3D 立体书架）

struct LocalArchiveView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void

    @State private var showBookImporter = false
    @State private var selectedLocalIdx = 0
    @State private var formatFilter: String = "全部"
    private var palette: ArchivePalette { vm.palette }

    private var filteredLocalBooks: [BookItem] {
        switch formatFilter {
        case "TXT": return vm.localBooks.filter { $0.displayLocalFormat == "TXT" }
        case "EPUB": return vm.localBooks.filter { $0.displayLocalFormat == "EPUB" }
        case "漫画": return vm.localBooks.filter { $0.mediaType == .comic || $0.displayLocalFormat == "CBZ" || $0.displayLocalFormat == "ZIP" }
        default: return vm.localBooks
        }
    }

    private var allowedBookTypes: [UTType] {
        var list: [UTType] = [.plainText, .zip]
        if let epub = UTType(filenameExtension: "epub") { list.append(epub) }
        if let cbz = UTType(filenameExtension: "cbz") { list.append(cbz) }
        return list
    }

    var body: some View {
        let books = filteredLocalBooks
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
                            Text("LOCAL ARCHIVE · \(vm.localBooks.count) 册档案 (TXT/EPUB/CBZ)")
                                .font(.system(size: 10, weight: .medium, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }
                        Spacer()
                        Button { showBookImporter = true } label: {
                            HStack(spacing: 5) {
                                if vm.isImportingLocalBook {
                                    ProgressView().scaleEffect(0.75).tint(palette.primaryButtonFg)
                                } else {
                                    Image(systemName: "plus")
                                }
                                Text(vm.isImportingLocalBook ? "解析中" : "导入书档")
                                    .font(.system(size: 13, weight: .semibold))
                            }
                            .foregroundColor(palette.primaryButtonFg)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 8)
                            .background(palette.primaryButtonBg)
                            .clipShape(Capsule())
                        }
                        .disabled(vm.isImportingLocalBook)
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)

                    if !vm.localBooks.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(["全部", "TXT", "EPUB", "漫画"], id: \.self) { fmt in
                                    ArchiveChip(title: fmt, selected: formatFilter == fmt, palette: palette) {
                                        formatFilter = fmt
                                        selectedLocalIdx = 0
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    if books.isEmpty {
                        ArchiveEmptyCard(
                            icon: "doc.text",
                            title: vm.localBooks.isEmpty ? "尚无本地藏书" : "当前分类下暂无档案",
                            subtitle: "原生支持从「文件」App 导入 TXT（自动识别 UTF-8/UTF-16/GB18030 并智能分章）、EPUB 精排电子书（自动提取封面与目录）以及 CBZ / ZIP 本地漫画包。",
                            actionTitle: "选择本地书档导入",
                            palette: palette,
                            action: { showBookImporter = true }
                        )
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

                        ArchiveSectionHeaderView(indexLabel: "Local / Files", title: "本地书目", palette: palette) {
                            Text("\(books.count) 册")
                                .font(.system(size: 12.5, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }
                        .padding(.top, 4)

                        LazyVStack(spacing: 10) {
                            ForEach(books) { book in
                                Button { onOpenBook(book) } label: {
                                    HStack(spacing: 12) {
                                        ArchiveCoverView(
                                            urlString: book.coverUrl,
                                            referer: nil,
                                            title: book.title,
                                            code: book.catalogCode,
                                            badge: book.displayLocalFormat,
                                            palette: palette,
                                            aspectRatio: 0.72,
                                            cornerRadius: 8,
                                            localFilePath: book.coverFilePath
                                        )
                                        .frame(width: 48)

                                        VStack(alignment: .leading, spacing: 4) {
                                            HStack(spacing: 6) {
                                                Text(book.title)
                                                    .font(.system(size: 15, weight: .semibold))
                                                    .foregroundColor(palette.inkPrimary)
                                                    .lineLimit(1)
                                                Text(book.displayLocalFormat)
                                                    .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                                                    .foregroundColor(palette.inkSecondary)
                                                    .padding(.horizontal, 5)
                                                    .padding(.vertical, 1.5)
                                                    .background(palette.surfaceSubtle)
                                                    .clipShape(Capsule())
                                            }
                                            Text("\(book.status)\(book.wordCount.isEmpty ? "" : " · \(book.wordCount)")")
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
            isPresented: $showBookImporter,
            allowedContentTypes: allowedBookTypes,
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                for u in urls { vm.importLocalBookFile(from: u) }
            }
        }
    }
}

// MARK: - 我的 / 设置中心（8 套 4浅+4深双列主题 + 8/16/24 并发 + 片源与网盘直达 + 新鲜备份导出）

struct ProfileView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenSourceManager: () -> Void
    let onOpenBrowseHistory: () -> Void
    var onOpenVideoTab: (() -> Void)? = nil

    @State private var showBackupImporter = false
    @State private var exportedBackupUrl: URL? = nil
    @State private var isCheckingUpdate = false
    @State private var updateService = AppUpdateService()
    @State private var detectedRelease: IOSReleaseInfo? = nil
    @State private var useChinaMirror = false
    @State private var showVideoSourceManager = false
    @State private var quickCloudProvider: CloudDriveProvider? = nil

    private var palette: ArchivePalette { vm.palette }
    private var enabledBookSourceCount: Int { vm.bookSources.filter(\.enabled).count }
    private var totalHistoryCount: Int { vm.historyBooks.count + vm.videoHistory.count }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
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

                    HStack(spacing: 10) {
                        statCard(label: "书架藏书", value: "\(vm.shelfBooks.count)", unit: "本")
                        statCard(label: "本地档案", value: "\(vm.localBooks.count)", unit: "册")
                        statCard(label: "启用书源", value: "\(enabledBookSourceCount)", unit: "/\(vm.bookSources.count)")
                    }
                    .padding(.horizontal, 16)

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

                    VStack(alignment: .leading, spacing: 10) {
                        ArchiveSectionHeaderView(title: "主题外观（4 浅 + 4 深）", palette: palette) {
                            Text(vm.settings.themePreset.displayName)
                                .font(.system(size: 11.5, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                        }

                        themePresetGrid(
                            caption: "日间纸色 · Light",
                            presets: ArchiveThemePreset.allCases.filter { !$0.isDark }
                        )
                        themePresetGrid(
                            caption: "夜间墨色 · Dark",
                            presets: ArchiveThemePreset.allCases.filter { $0.isDark }
                        )
                    }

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
                                ForEach([8, 16, 24], id: \.self) { cnt in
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

                    VStack(spacing: 0) {
                        profileActionRow(
                            icon: "globe",
                            title: "已装书源与精品源库",
                            meta: "\(enabledBookSourceCount) 个启用",
                            subtitle: "开关、深度校验、4 步调试器、6 标签编辑与精品漫画/小说订阅",
                            action: onOpenSourceManager
                        )
                        Divider().background(palette.hairline).padding(.leading, 50)
                        profileActionRow(
                            icon: "film.stack",
                            title: "影视片源与多仓管理",
                            meta: "\(vm.videoSources.count) 站",
                            subtitle: "管理 TVBox/双龙/饭太硬仓库、同步、本地 JS 与 UA 设置",
                            action: { showVideoSourceManager = true }
                        )
                        Divider().background(palette.hairline).padding(.leading, 50)
                        profileActionRow(
                            icon: "cloud.fill",
                            title: "网盘账号登录与配置",
                            meta: "\(CloudDriveProvider.allCases.filter { vm.isCloudDriveLoggedIn($0) }.count)/5 已登",
                            subtitle: "夸克 / UC / 阿里云盘 / 115 / 百度 扫码与桌面版网页登录",
                            action: { quickCloudProvider = .quark }
                        )
                        Divider().background(palette.hairline).padding(.leading, 50)

                        if let backupUrl = exportedBackupUrl {
                            HStack(spacing: 12) {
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
                                    }
                                }
                                .buttonStyle(.plain)

                                Button("刷新") {
                                    exportedBackupUrl = vm.exportBackupArchiveUrl()
                                    vm.showToast("已重新生成最新全量备份")
                                }
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(palette.inkSecondary)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(palette.surfaceSubtle)
                                .clipShape(Capsule())
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 13)
                        } else {
                            profileActionRow(
                                icon: "externaldrive.badge.plus",
                                title: "导出数据备份",
                                meta: "JSON",
                                subtitle: "一键打包全部书源、影视源、仓库与书架，方便跨机迁移",
                                action: {
                                    if let u = vm.exportBackupArchiveUrl() {
                                        exportedBackupUrl = u
                                        vm.showToast("备份文件已生成，点击即可保存或分享")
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
                            subtitle: "直连云端最新 Release（内置国内加速，应用内高速分块下载 .ipa）",
                            action: { checkUpdate() }
                        )
                    }
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                    .padding(.horizontal, 16)

                    ArchiveSectionHeaderView(title: "关于图书馆", palette: palette)
                    Text("图书馆 · Library Archive iOS v\(AppUpdateService.currentVersionName) (Build \(AppUpdateService.currentBuildNumber))\n全面复刻 Android 版功能的纯净阅读与观影工具：内置 120Hz 3D 等轴测立体书架、全功能 Legado 3.0 书源引擎（支持 JS/XPath/JSONPath/无头 WAF 过检与 4 步调试）、原生 TXT/EPUB/CBZ 本地解析、逐段高亮听书、全协议 TVBox/Mangayomi 影视引擎（4K 网盘弹幕/扫码与桌面登录/DrPy2/CatVodJS/蓝光 APP/秒播/XBPQ/直播）及真横屏旗舰手势播放器。")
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
        .sheet(isPresented: $showVideoSourceManager) {
            VideoSourceManagerSheet(
                onSelectSite: { src in
                    if src.kind.isLive { vm.selectLiveSource(src) }
                    else { vm.selectVideoSource(src) }
                    onOpenVideoTab?()
                },
                onOpenImportUrl: { onOpenVideoTab?() }
            )
            .environmentObject(vm)
        }
        .sheet(item: $quickCloudProvider) { provider in
            CloudDriveLoginSheet(provider: provider)
                .environmentObject(vm)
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

    private func checkUpdate() {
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

    private func themePresetGrid(caption: String, presets: [ArchiveThemePreset]) -> some View {
        let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]
        return VStack(alignment: .leading, spacing: 6) {
            Text(caption)
                .font(.system(size: 11, design: .monospaced))
                .foregroundColor(palette.inkMuted)
                .padding(.horizontal, 16)

            LazyVGrid(columns: cols, spacing: 10) {
                ForEach(presets) { preset in
                    let p = preset.palette
                    let selected = vm.settings.themePreset == preset
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            vm.updateThemePreset(preset)
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            ZStack(alignment: .bottomLeading) {
                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                    .fill(p.background)
                                    .frame(height: 46)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 7, style: .continuous)
                                            .stroke(p.hairline, lineWidth: 0.7)
                                    )
                                HStack(spacing: 5) {
                                    HStack(spacing: 0) {
                                        Rectangle().fill(p.bookBoardSpine).frame(width: 6, height: 26)
                                        Rectangle().fill(p.bookBoardFront).frame(width: 17, height: 26)
                                    }
                                    .clipShape(RoundedRectangle(cornerRadius: 2))
                                    .overlay(RoundedRectangle(cornerRadius: 2).stroke(p.bookEdge, lineWidth: 0.6))

                                    VStack(alignment: .leading, spacing: 3) {
                                        RoundedRectangle(cornerRadius: 1.5).fill(p.inkPrimary).frame(width: 48, height: 4)
                                        RoundedRectangle(cornerRadius: 1.5).fill(p.inkMuted).frame(width: 30, height: 3)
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
                                    Image(systemName: "checkmark.circle.fill")
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.inkPrimary)
                                }
                            }
                            Text(preset.subtitle)
                                .font(.system(size: 10))
                                .foregroundColor(palette.inkMuted)
                                .lineLimit(1)
                        }
                        .padding(9)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(selected ? palette.inkPrimary : palette.hairline, lineWidth: selected ? 1.5 : 0.75)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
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

// MARK: - 文库全网搜索（SearchRelevance 繁简归一 + 多源聚合 + 4 维筛选排序）

struct BookSearchView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    @State private var inputText = ""
    @State private var expandedGroupKey: String? = nil

    private var palette: ArchivePalette { vm.palette }
    private var aggregated: [AggregatedSearchBook] { vm.aggregatedBookSearchResults }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass").foregroundColor(palette.inkMuted)
                        TextField("搜索书名 / 作者（自动繁简归一）", text: $inputText)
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
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 8)

                // 智能筛选与排序胶囊条
                if !vm.bookSearchResults.isEmpty || vm.isSearchingBooks {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 7) {
                            Menu {
                                ForEach(SearchMatchMode.allCases) { m in
                                    Button(m.label) { vm.bookSearchMatchMode = m }
                                }
                            } label: {
                                filterPillLabel("匹配:\(vm.bookSearchMatchMode.label)")
                            }
                            Menu {
                                ForEach(SearchSortMode.allCases) { s in
                                    Button(s.label) { vm.bookSearchSortMode = s }
                                }
                            } label: {
                                filterPillLabel("排序:\(vm.bookSearchSortMode.label)")
                            }
                            ForEach(MediaFilter.allCases) { mf in
                                ArchiveChip(title: mf.label, selected: vm.bookSearchMediaFilter == mf, palette: palette) {
                                    vm.bookSearchMediaFilter = mf
                                }
                            }
                            ArchiveChip(title: "有封面", selected: vm.bookSearchOnlyWithCover, palette: palette) {
                                vm.bookSearchOnlyWithCover.toggle()
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                    .padding(.bottom, 8)
                }

                if vm.isSearchingBooks {
                    ProgressView(value: Double(vm.bookSearchChecked), total: Double(max(1, vm.bookSearchTotal)))
                        .tint(palette.inkPrimary)
                        .padding(.horizontal, 16)
                    Text("已检索 \(vm.bookSearchChecked)/\(vm.bookSearchTotal) 书源 · 聚合 \(aggregated.count) 册（原始 \(vm.bookSearchResults.count) 条）")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                        .padding(.vertical, 6)
                }

                if vm.bookSearchResults.isEmpty && !vm.isSearchingBooks {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            if !vm.settings.bookSearchHistory.isEmpty {
                                HStack {
                                    Text("历史搜索（长按可删单条）")
                                        .font(.system(size: 13.5, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                    Spacer()
                                    Button("清空") { vm.clearBookSearchHistory() }
                                        .font(.system(size: 12.5))
                                        .foregroundColor(palette.inkMuted)
                                }
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                                    ForEach(vm.settings.bookSearchHistory, id: \.self) { kw in
                                        ArchiveChip(title: kw, selected: false, palette: palette) {
                                            inputText = kw
                                            vm.searchBooks(kw)
                                        }
                                        .contextMenu {
                                            Button(role: .destructive) { vm.removeBookSearchHistory(kw) } label: {
                                                Label("删除该条历史", systemImage: "trash")
                                            }
                                        }
                                    }
                                }
                            } else {
                                ArchiveEmptyCard(
                                    icon: "magnifyingglass",
                                    title: "全网书源并发聚合检索",
                                    subtitle: "输入书名或作者，自动并行检索所有已启用的 Legado 小说与漫画书源，按相关度繁简归一去重聚合。",
                                    actionTitle: nil,
                                    palette: palette
                                )
                            }
                        }
                        .padding(16)
                    }
                } else {
                    List {
                        ForEach(aggregated) { group in
                            let book = group.primary
                            let isExpanded = expandedGroupKey == group.groupKey
                            VStack(alignment: .leading, spacing: 8) {
                                Button { onOpenBook(book) } label: {
                                    HStack(spacing: 12) {
                                        ArchiveCoverView(
                                            urlString: book.coverUrl,
                                            referer: book.coverReferer,
                                            title: book.title,
                                            code: book.catalogCode,
                                            badge: book.mediaType.codePrefix,
                                            palette: palette,
                                            cornerRadius: 7,
                                            localFilePath: book.coverFilePath
                                        )
                                        .frame(width: 52)
                                        VStack(alignment: .leading, spacing: 4) {
                                            HStack(spacing: 6) {
                                                Text(book.title)
                                                    .font(.system(size: 14.5, weight: .semibold))
                                                    .foregroundColor(palette.inkPrimary)
                                                    .lineLimit(1)
                                                Spacer()
                                                if group.sourceCount > 1 {
                                                    Button {
                                                        withAnimation {
                                                            expandedGroupKey = isExpanded ? nil : group.groupKey
                                                        }
                                                    } label: {
                                                        Text("\(group.sourceCount) 源 \(isExpanded ? "▴" : "▾")")
                                                            .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                                                            .foregroundColor(palette.primaryButtonFg)
                                                            .padding(.horizontal, 7)
                                                            .padding(.vertical, 2.5)
                                                            .background(palette.primaryButtonBg)
                                                            .clipShape(Capsule())
                                                    }
                                                    .buttonStyle(.plain)
                                                }
                                            }
                                            Text("\(book.author) · \(book.sourceName)")
                                                .font(.system(size: 12))
                                                .foregroundColor(palette.inkSecondary)
                                                .lineLimit(1)
                                            if !book.latestChapter.isEmpty {
                                                Text(book.latestChapter)
                                                    .font(.system(size: 11))
                                                    .foregroundColor(palette.inkMuted)
                                                    .lineLimit(1)
                                            }
                                        }
                                    }
                                }
                                .buttonStyle(.plain)

                                if isExpanded && group.variants.count > 1 {
                                    VStack(spacing: 4) {
                                        ForEach(group.variants) { variant in
                                            Button { onOpenBook(variant) } label: {
                                                HStack {
                                                    Text(variant.sourceName)
                                                        .font(.system(size: 12, weight: .medium))
                                                        .foregroundColor(palette.inkPrimary)
                                                    Spacer()
                                                    Text(variant.latestChapter.isEmpty ? "打开此源" : variant.latestChapter)
                                                        .font(.system(size: 11))
                                                        .foregroundColor(palette.inkMuted)
                                                        .lineLimit(1)
                                                }
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 6)
                                                .background(palette.surfaceSubtle)
                                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                                            }
                                            .buttonStyle(.plain)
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

    private func filterPillLabel(_ text: String) -> some View {
        HStack(spacing: 3) {
            Text(text).font(.system(size: 12, weight: .medium))
            Image(systemName: "chevron.down").font(.system(size: 9))
        }
        .foregroundColor(palette.inkPrimary)
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(palette.surface)
        .clipShape(Capsule())
        .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
    }
}

// MARK: - 影视全站聚合搜索（实时进度条 + 停止按钮 + 全站覆盖 + 单条删历史）

struct VideoSearchView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @State private var inputText = ""
    @State private var selectedVideo: VideoItem? = nil

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass").foregroundColor(palette.inkMuted)
                        TextField("搜索影片名 / 番剧 / 网盘 4K 资源", text: $inputText)
                            .submitLabel(.search)
                            .onSubmit { vm.searchVideos(inputText) }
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

                    Button(vm.isSearchingVideos ? "停止" : "搜索") {
                        if vm.isSearchingVideos { vm.stopVideoSearch() }
                        else { vm.searchVideos(inputText) }
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.primaryButtonFg)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .padding(16)

                if vm.isSearchingVideos {
                    ProgressView(value: Double(vm.videoSearchChecked), total: Double(max(1, vm.videoSearchTotal)))
                        .tint(palette.inkPrimary)
                        .padding(.horizontal, 16)
                    Text("正在并发检索 \(vm.videoSearchChecked)/\(vm.videoSearchTotal) 站点 · 已命中 \(vm.videoSearchResults.count) 部")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                        .padding(.vertical, 6)
                }

                if vm.videoSearchResults.isEmpty && !vm.isSearchingVideos {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            if !vm.settings.videoSearchHistory.isEmpty {
                                HStack {
                                    Text("影视搜索历史（长按删单条）").font(.system(size: 13.5, weight: .semibold))
                                    Spacer()
                                    Button("清空") { vm.clearVideoSearchHistory() }.font(.system(size: 12.5))
                                }
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                                    ForEach(vm.settings.videoSearchHistory, id: \.self) { kw in
                                        ArchiveChip(title: kw, selected: false, palette: palette) {
                                            inputText = kw
                                            vm.searchVideos(kw)
                                        }
                                        .contextMenu {
                                            Button(role: .destructive) { vm.removeVideoSearchHistory(kw) } label: {
                                                Label("删除该条历史", systemImage: "trash")
                                            }
                                        }
                                    }
                                }
                            } else {
                                ArchiveEmptyCard(
                                    icon: "film.stack",
                                    title: "全网影视并发检索",
                                    subtitle: "并发检索全部已启用的 4K 网盘、秒播、蓝光、盘搜、CMS、动漫、B站与本地视频。",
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
                                        referer: item.posterReferer,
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
                                            .lineLimit(1)
                                        Text("\(item.sourceName) · \(item.status)\(item.year.isEmpty ? "" : " · \(item.year)")")
                                            .font(.system(size: 12))
                                            .foregroundColor(palette.inkMuted)
                                            .lineLimit(1)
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

// MARK: - 历史浏览（全部时间轴 + 阅读 + 观影三栏，带封面缩略图、左滑单条删与清空二次确认）

struct BrowseHistoryView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void

    @State private var tab = 0 // 0=全部 1=阅读 2=观影
    @State private var selectedVideo: VideoItem? = nil
    @State private var showClearConfirm = false
    private var palette: ArchivePalette { vm.palette }

    private enum MixedHistoryEntry: Identifiable {
        case book(BookItem)
        case video(VideoItem)

        var id: String {
            switch self {
            case .book(let b): return "b:\(b.id)"
            case .video(let v): return "v:\(v.id)"
            }
        }

        var timestamp: TimeInterval {
            switch self {
            case .book(let b): return b.lastReadAt
            case .video(let v): return v.lastWatchedAt
            }
        }
    }

    private var mixedEntries: [MixedHistoryEntry] {
        let b = vm.historyBooks.map { MixedHistoryEntry.book($0) }
        let v = vm.videoHistory.map { MixedHistoryEntry.video($0) }
        return (b + v).sorted { $0.timestamp > $1.timestamp }
    }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                Picker("", selection: $tab) {
                    Text("全部 (\(mixedEntries.count))").tag(0)
                    Text("阅读 (\(vm.historyBooks.count))").tag(1)
                    Text("观影 (\(vm.videoHistory.count))").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(16)

                if tab == 0 {
                    if mixedEntries.isEmpty {
                        ArchiveEmptyCard(icon: "clock", title: "暂无浏览记录", subtitle: "读过的小说漫画与看过的影视会按时间自动归档在这里。", actionTitle: nil, palette: palette)
                            .padding(16)
                        Spacer()
                    } else {
                        List {
                            ForEach(mixedEntries) { entry in
                                switch entry {
                                case .book(let book):
                                    bookHistoryRow(book)
                                        .swipeActions(edge: .trailing) {
                                            Button(role: .destructive) { vm.removeBookHistoryItem(book.id) } label: { Label("删除", systemImage: "trash") }
                                        }
                                case .video(let v):
                                    videoHistoryRow(v)
                                        .swipeActions(edge: .trailing) {
                                            Button(role: .destructive) { vm.removeVideoHistoryItem(v.id) } label: { Label("删除", systemImage: "trash") }
                                        }
                                }
                            }
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                    }
                } else if tab == 1 {
                    if vm.historyBooks.isEmpty {
                        ArchiveEmptyCard(icon: "clock", title: "暂无阅读记录", subtitle: "阅读过的书籍将自动记录在这里。", actionTitle: nil, palette: palette)
                            .padding(16)
                        Spacer()
                    } else {
                        List {
                            ForEach(vm.historyBooks) { book in
                                bookHistoryRow(book)
                                    .swipeActions(edge: .trailing) {
                                        Button(role: .destructive) { vm.removeBookHistoryItem(book.id) } label: { Label("删除", systemImage: "trash") }
                                    }
                            }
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
                        List {
                            ForEach(vm.videoHistory) { v in
                                videoHistoryRow(v)
                                    .swipeActions(edge: .trailing) {
                                        Button(role: .destructive) { vm.removeVideoHistoryItem(v.id) } label: { Label("删除", systemImage: "trash") }
                                    }
                            }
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
                Button("清空") { showClearConfirm = true }
            }
        }
        .alert("确认清空当前历史记录？", isPresented: $showClearConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认清空", role: .destructive) {
                if tab == 0 {
                    vm.clearBookHistory()
                    vm.clearVideoHistory()
                } else if tab == 1 {
                    vm.clearBookHistory()
                } else {
                    vm.clearVideoHistory()
                }
            }
        }
        .fullScreenCover(item: $selectedVideo) { item in
            VideoDetailAndPlayerView(item: item).environmentObject(vm)
        }
    }

    private func bookHistoryRow(_ book: BookItem) -> some View {
        Button { onOpenBook(book) } label: {
            HStack(spacing: 12) {
                ArchiveCoverView(
                    urlString: book.coverUrl,
                    referer: book.coverReferer,
                    title: book.title,
                    code: book.catalogCode,
                    badge: book.isLocal ? book.displayLocalFormat : book.mediaType.codePrefix,
                    palette: palette,
                    cornerRadius: 6,
                    localFilePath: book.coverFilePath
                )
                .frame(width: 44)
                VStack(alignment: .leading, spacing: 4) {
                    Text(book.title).font(.system(size: 14.5, weight: .semibold)).foregroundColor(palette.inkPrimary).lineLimit(1)
                    Text("\(book.author) · \(book.sourceName)\(book.lastChapterTitle.isEmpty ? "" : " · \(book.lastChapterTitle)")")
                        .font(.system(size: 12)).foregroundColor(palette.inkMuted).lineLimit(1)
                }
            }
        }
        .listRowBackground(palette.surface)
    }

    private func videoHistoryRow(_ v: VideoItem) -> some View {
        Button { selectedVideo = v } label: {
            HStack(spacing: 12) {
                ArchiveCoverView(
                    urlString: v.posterUrl,
                    referer: v.posterReferer,
                    title: v.title,
                    code: v.catalogCode,
                    badge: "VD",
                    palette: palette,
                    cornerRadius: 6
                )
                .frame(width: 44)
                VStack(alignment: .leading, spacing: 4) {
                    Text(v.title).font(.system(size: 14.5, weight: .semibold)).foregroundColor(palette.inkPrimary).lineLimit(1)
                    let pos = v.lastPositionSec > 5 ? " · \(VideoCinemaView.formatTime(v.lastPositionSec))" : ""
                    Text("\(v.sourceName) · \(v.lastEpisodeTitle.isEmpty ? v.status : v.lastEpisodeTitle)\(pos)")
                        .font(.system(size: 12)).foregroundColor(palette.inkMuted).lineLimit(1)
                }
            }
        }
        .listRowBackground(palette.surface)
    }
}

// MARK: - iOS 软件更新弹窗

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

    private var activeUrl: String { info.downloadUrl(useChinaMirror: useChinaMirror) }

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
                            Button { startInAppDownload() } label: {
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
                            Button { AppUpdateService.openInBrowser(info.rawDownloadUrl) } label: {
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

                    Text("提示：覆盖安装不会清除你的书架、书源、片源、网盘凭证与本地档案。")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                }
                .padding(16)
            }
            .background(palette.background.ignoresSafeArea())
            .navigationTitle("软件更新")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("关闭") { dismiss() } }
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
                        downloadProgress = pct
                        if total > 0 {
                            let mbTotal = Double(total) / (1024.0 * 1024.0)
                            statusText = String(format: "正在下载 %.1f / %.1f MB (%.0f%%)", mbDone, mbTotal, pct * 100)
                        } else {
                            statusText = String(format: "正在下载 %.1f MB...", mbDone)
                        }
                    }
                }
                await MainActor.run {
                    isDownloading = false
                    downloadProgress = 1.0
                    downloadedIpaUrl = localUrl
                    statusText = "下载完成并校验通过，请点击上方按钮保存或发送给签名工具安装"
                    onToast("新版 .ipa 已下载完成")
                }
            } catch {
                await MainActor.run {
                    isDownloading = false
                    statusText = "下载未完成：\(error.localizedDescription)"
                    onToast(error.localizedDescription)
                }
            }
        }
    }
}
