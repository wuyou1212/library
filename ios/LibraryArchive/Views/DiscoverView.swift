import SwiftUI

/// 文库首页：小说与漫画彻底独立双频道 + 展架/书源广场双视图 + 书源广场原生左滑删除
struct DiscoverView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    let onOpenSearch: () -> Void
    let onOpenSourceManager: () -> Void

    @State private var showSourcePicker = false
    @State private var expandedPlazaSourceUrl: String? = nil

    private var palette: ArchivePalette { vm.palette }
    private var channelState: DiscoverChannelState { vm.activeDiscoverState }
    private var channelSources: [LegadoBookSource] { vm.exploreSources(for: vm.discoverChannel) }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                topHeaderBar
                channelAndModeStrip

                if vm.discoverPlazaMode {
                    plazaContent
                } else {
                    shelfShowcaseContent
                }
            }
        }
        .sheet(isPresented: $showSourcePicker) {
            sourcePickerSheet
        }
    }

    // MARK: - 顶栏

    private var topHeaderBar: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("文库")
                    .font(.system(size: 24, weight: .bold))
                    .foregroundColor(palette.inkPrimary)
                Text(vm.discoverChannel == .novel ? "NOVEL ARCHIVE" : "COMIC ARCHIVE")
                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                    .foregroundColor(palette.inkMuted)
            }
            Spacer()

            Button(action: onOpenSearch) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 36, height: 36)
                    .background(palette.surface)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
            }

            Button(action: onOpenSourceManager) {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 36, height: 36)
                    .background(palette.surface)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 8)
    }

    // MARK: - 小说 | 漫画独立双频道 + 展架 | 广场切换

    private var channelAndModeStrip: some View {
        HStack(spacing: 10) {
            // 小说 / 漫画独立频道切换（绝不互相干扰）
            HStack(spacing: 4) {
                ForEach(MediaType.allCases) { media in
                    let isSelected = vm.discoverChannel == media
                    let count = vm.exploreSources(for: media).count
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                            vm.selectDiscoverChannel(media)
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: media == .novel ? "book.closed" : "photo.on.rectangle.angled")
                                .font(.system(size: 11.5))
                            Text("\(media.label) \(count)")
                                .font(.system(size: 13, weight: isSelected ? .semibold : .medium))
                        }
                        .foregroundColor(isSelected ? palette.primaryButtonFg : palette.inkSecondary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6.5)
                        .background(isSelected ? palette.primaryButtonBg : Color.clear)
                        .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .background(palette.surface)
            .clipShape(Capsule())
            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))

            Spacer()

            // 展架 / 书源广场切换
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    vm.discoverPlazaMode.toggle()
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: vm.discoverPlazaMode ? "square.grid.2x2" : "list.bullet.rectangle")
                        .font(.system(size: 12))
                    Text(vm.discoverPlazaMode ? "展架" : "书源广场")
                        .font(.system(size: 12.5, weight: .medium))
                }
                .foregroundColor(palette.inkPrimary)
                .padding(.horizontal, 11)
                .padding(.vertical, 7)
                .background(palette.surface)
                .clipShape(Capsule())
                .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 10)
    }

    // MARK: - 展架模式（独立记住小说/漫画上次选择的书源与分类）

    private var shelfShowcaseContent: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if channelSources.isEmpty {
                    ArchiveEmptyCard(
                        icon: vm.discoverChannel == .novel ? "books.vertical" : "sparkles.rectangle.stack",
                        title: "尚未导入\(vm.discoverChannel.label)发现书源",
                        subtitle: "小说与漫画文库相互独立互不干涉。前往书源管理导入 Legado JSON 书源后，即可按分类浏览对应频道。",
                        actionTitle: "前往书源管理",
                        palette: palette,
                        action: onOpenSourceManager
                    )
                    .padding(.horizontal, 16)
                    .padding(.top, 24)
                } else {
                    // 当前选定书源胶囊 + 刷新 + 视图切换
                    HStack(spacing: 8) {
                        Button { showSourcePicker = true } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "globe")
                                    .font(.system(size: 12))
                                Text(channelState.sourceName.isEmpty ? "选择\(vm.discoverChannel.label)书源" : channelState.sourceName)
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .lineLimit(1)
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 10.5, weight: .semibold))
                            }
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(palette.surface)
                            .clipShape(Capsule())
                            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        Button {
                            vm.discoverViewMode = (vm.discoverViewMode == .grid) ? .list : .grid
                        } label: {
                            Image(systemName: vm.discoverViewMode == .grid ? "list.bullet" : "square.grid.3x3")
                                .font(.system(size: 13.5))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 32, height: 32)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }

                        Button { vm.refreshActiveDiscover() } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 13.5))
                                .foregroundColor(palette.inkSecondary)
                                .frame(width: 32, height: 32)
                                .background(palette.surface)
                                .clipShape(Circle())
                                .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                        }
                    }
                    .padding(.horizontal, 16)

                    // 分类快捷切换条
                    let selectableCats = channelState.categories.filter { !$0.isHeader && !$0.url.isEmpty }
                    if !selectableCats.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(selectableCats) { cat in
                                    ArchiveChip(
                                        title: cat.title,
                                        selected: cat.title == channelState.activeCategoryTitle,
                                        palette: palette
                                    ) {
                                        vm.selectDiscoverCategory(cat)
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    // 加载态 / 错误态 / 书籍列表
                    if channelState.isLoading && channelState.books.isEmpty {
                        VStack(spacing: 12) {
                            ProgressView()
                                .tint(palette.inkPrimary)
                            Text("正在从「\(channelState.sourceName)」拉取\(vm.discoverChannel.label)书目...")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 60)
                    } else if let err = channelState.error, channelState.books.isEmpty {
                        ArchiveEmptyCard(
                            icon: "exclamationmark.triangle",
                            title: "当前分类加载未成功",
                            subtitle: err,
                            actionTitle: "重试拉取",
                            palette: palette
                        ) {
                            vm.refreshActiveDiscover()
                        }
                        .padding(.horizontal, 16)
                    } else {
                        if vm.discoverViewMode == .grid {
                            let cols = [
                                GridItem(.flexible(), spacing: 12),
                                GridItem(.flexible(), spacing: 12),
                                GridItem(.flexible(), spacing: 12)
                            ]
                            LazyVGrid(columns: cols, spacing: 16) {
                                ForEach(channelState.books) { book in
                                    bookGridTile(book)
                                }
                            }
                            .padding(.horizontal, 16)
                        } else {
                            LazyVStack(spacing: 10) {
                                ForEach(channelState.books) { book in
                                    bookListRow(book)
                                }
                            }
                            .padding(.horizontal, 16)
                        }

                        if channelState.hasMore {
                            Button {
                                vm.loadMoreActiveDiscover()
                            } label: {
                                HStack(spacing: 6) {
                                    if channelState.isLoading {
                                        ProgressView().scaleEffect(0.8)
                                    }
                                    Text(channelState.isLoading ? "加载中..." : "加载下一页")
                                        .font(.system(size: 13, weight: .medium))
                                }
                                .foregroundColor(palette.inkSecondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 11)
                                .background(palette.surface)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .stroke(palette.hairline, lineWidth: 0.8)
                                )
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                }

                // 避让底部液态玻璃导航栏
                Color.clear.frame(height: 92)
            }
            .padding(.top, 4)
        }
        .refreshable { vm.refreshActiveDiscover() }
    }

    // MARK: - 书源广场（iOS 原生左滑删除 + 手风琴分类展开）

    private var plazaContent: some View {
        Group {
            if channelSources.isEmpty {
                ScrollView {
                    ArchiveEmptyCard(
                        icon: "tray",
                        title: "当前频道暂无发现书源",
                        subtitle: "在书源广场可按书源展开所有分类，向左滑动书源行可快速删除该书源。",
                        actionTitle: "去书源管理导入",
                        palette: palette,
                        action: onOpenSourceManager
                    )
                    .padding(16)
                }
            } else {
                List {
                    Section {
                        ForEach(channelSources) { src in
                            plazaSourceRow(src)
                                .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                                .listRowSeparator(.hidden)
                                .listRowBackground(Color.clear)
                                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                    Button(role: .destructive) {
                                        vm.deleteBookSource(src.bookSourceUrl)
                                    } label: {
                                        Label("删除", systemImage: "trash")
                                    }
                                }
                        }
                    } footer: {
                        Text("提示：在书源广场向左滑动任意书源即可快捷删除；点开书源分类可直达对应频道展架。")
                            .font(.system(size: 11.5))
                            .foregroundColor(palette.inkMuted)
                            .padding(.bottom, 84)
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
    }

    private func plazaSourceRow(_ source: LegadoBookSource) -> some View {
        let isExpanded = expandedPlazaSourceUrl == source.bookSourceUrl
        let cats = vm.bookEngine.parseExploreCategories(source).filter { !$0.isHeader && !$0.url.isEmpty }
        return VStack(alignment: .leading, spacing: 10) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    expandedPlazaSourceUrl = isExpanded ? nil : source.bookSourceUrl
                }
            } label: {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(source.bookSourceName)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                                .lineLimit(1)
                            Text(source.displayGroup)
                                .font(.system(size: 10.5, weight: .medium))
                                .foregroundColor(palette.inkMuted)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(palette.surfaceSubtle)
                                .clipShape(Capsule())
                        }
                        Text("\(cats.count) 个发现分类 · 左滑可删除")
                            .font(.system(size: 11.5))
                            .foregroundColor(palette.inkMuted)
                    }
                    Spacer()
                    Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.inkMuted)
                }
            }
            .buttonStyle(.plain)

            if isExpanded && !cats.isEmpty {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                    ForEach(cats.prefix(36)) { cat in
                        Button {
                            vm.selectDiscoverSource(source, preferredCategoryTitle: cat.title, mediaOverride: vm.discoverChannel)
                            withAnimation { vm.discoverPlazaMode = false }
                        } label: {
                            Text(cat.title)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .padding(.horizontal, 8)
                                .background(palette.surfaceSubtle)
                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(palette.hairline, lineWidth: 0.8)
        )
    }

    // MARK: - 卡片组件与源选择抽屉

    private func bookGridTile(_ book: BookItem) -> some View {
        Button { onOpenBook(book) } label: {
            VStack(alignment: .leading, spacing: 6) {
                ArchiveCoverView(
                    urlString: book.coverUrl,
                    referer: book.coverReferer,
                    title: book.title,
                    code: book.catalogCode,
                    badge: book.mediaType.codePrefix,
                    palette: palette
                )
                Text(book.title)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                Text(book.author)
                    .font(.system(size: 11))
                    .foregroundColor(palette.inkMuted)
                    .lineLimit(1)
            }
        }
        .buttonStyle(.plain)
    }

    private func bookListRow(_ book: BookItem) -> some View {
        Button { onOpenBook(book) } label: {
            HStack(alignment: .top, spacing: 12) {
                ArchiveCoverView(
                    urlString: book.coverUrl,
                    referer: book.coverReferer,
                    title: book.title,
                    code: book.catalogCode,
                    badge: book.mediaType.codePrefix,
                    palette: palette,
                    cornerRadius: 8
                )
                .frame(width: 68)

                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(book.title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(book.catalogCode)
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                    }
                    Text("\(book.author) · \(book.status)")
                        .font(.system(size: 12))
                        .foregroundColor(palette.inkSecondary)
                        .lineLimit(1)
                    if !book.description.isEmpty {
                        Text(book.description)
                            .font(.system(size: 12))
                            .foregroundColor(palette.inkMuted)
                            .lineLimit(2)
                    }
                    if !book.latestChapter.isEmpty {
                        Text("最新：\(book.latestChapter)")
                            .font(.system(size: 11))
                            .foregroundColor(palette.inkMuted)
                            .lineLimit(1)
                    }
                }
            }
            .padding(12)
            .background(palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(palette.hairline, lineWidth: 0.8)
            )
        }
        .buttonStyle(.plain)
    }

    private var sourcePickerSheet: some View {
        NavigationStack {
            List {
                ForEach(channelSources) { src in
                    Button {
                        vm.selectDiscoverSource(src, mediaOverride: vm.discoverChannel)
                        showSourcePicker = false
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(src.bookSourceName)
                                    .font(.system(size: 15, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                Text(src.displayGroup)
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkMuted)
                            }
                            Spacer()
                            if src.bookSourceUrl == channelState.sourceId {
                                Image(systemName: "checkmark")
                                    .foregroundColor(palette.statusOk)
                                    .font(.system(size: 14, weight: .semibold))
                            }
                        }
                    }
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) {
                            vm.deleteBookSource(src.bookSourceUrl)
                        } label: {
                            Label("删除", systemImage: "trash")
                        }
                    }
                }
            }
            .navigationTitle("选择\(vm.discoverChannel.label)书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { showSourcePicker = false }
                }
            }
        }
    }
}
