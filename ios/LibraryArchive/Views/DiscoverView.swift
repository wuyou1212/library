import SwiftUI

/// 文库首页（v2.1.0 全面对齐 Android DiscoverScreen）：
/// - 顶部「小说｜漫画」彻底独立双频道，内置开箱即用漫画与名著开放源，零门槛体验；
/// - 立体展架：3D 等轴测立体交互书架 + SelectedBookMetaBar + 分类横滑 + 3列精装网格/列表；
/// - 报错卡内置「重试拉取」+「网页验证（自动回跳重试）」+「切换书源」完整闭环；
/// - 书源广场：后台异步预解析发现分类（彻底不卡主线程）+ 不截断全部分类展示 + 原生左滑删除。
struct DiscoverView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    let onOpenSearch: () -> Void
    let onOpenSourceManager: () -> Void

    @State private var showSourcePicker = false
    @State private var sourcePickerQuery = ""
    @State private var plazaFilterQuery = ""
    @State private var plazaGroupFilter = "全部分组"
    @State private var expandedPlazaSourceUrl: String? = nil
    @State private var showAllCategoriesForSource: Set<String> = []

    private var palette: ArchivePalette { vm.palette }
    private var channelState: DiscoverChannelState { vm.activeDiscoverState }
    private var channelSources: [LegadoBookSource] { vm.exploreSources(for: vm.discoverChannel) }

    private var filteredPickerSources: [LegadoBookSource] {
        let q = sourcePickerQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if q.isEmpty { return channelSources }
        return channelSources.filter {
            $0.bookSourceName.localizedCaseInsensitiveContains(q)
                || $0.displayGroup.localizedCaseInsensitiveContains(q)
                || $0.bookSourceUrl.localizedCaseInsensitiveContains(q)
        }
    }

    private var plazaGroups: [String] {
        var set = Set<String>()
        for src in channelSources {
            for g in src.groupsList { set.insert(g) }
        }
        return ["全部分组"] + set.sorted()
    }

    private var filteredPlazaSources: [LegadoBookSource] {
        let q = plazaFilterQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        return channelSources.filter { src in
            let gOk = plazaGroupFilter == "全部分组" || src.groupsList.contains(plazaGroupFilter) || src.displayGroup == plazaGroupFilter
            let qOk = q.isEmpty
                || src.bookSourceName.localizedCaseInsensitiveContains(q)
                || src.displayGroup.localizedCaseInsensitiveContains(q)
                || src.bookSourceUrl.localizedCaseInsensitiveContains(q)
            return gOk && qOk
        }
    }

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
        .onChange(of: vm.discoverChannel) { _ in
            plazaGroupFilter = "全部分组"
            if vm.discoverPlazaMode {
                vm.preloadExploreCategories(for: channelSources)
            }
        }
        .onChange(of: vm.discoverPlazaMode) { isPlaza in
            if isPlaza {
                vm.preloadExploreCategories(for: channelSources)
            }
        }
    }

    // MARK: - 顶栏

    private var topHeaderBar: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("文库")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                Text(vm.discoverChannel == .novel ? "NOVEL ARCHIVE · 小说立体展架" : "COMIC ARCHIVE · 漫画立体展架")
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

    // MARK: - 小说｜漫画独立双频道 + 展架｜广场 + 刷新键

    private var channelAndModeStrip: some View {
        HStack(spacing: 8) {
            HStack(spacing: 3) {
                ForEach(MediaType.allCases) { media in
                    let isSelected = vm.discoverChannel == media
                    let count = vm.exploreSources(for: media).count
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                            vm.selectDiscoverChannel(media)
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: media == .novel ? "book.closed" : "photo.on.rectangle.angled")
                                .font(.system(size: 11))
                            Text("\(media.label) \(count)")
                                .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                                .monospacedDigit()
                        }
                        .foregroundColor(isSelected ? palette.primaryButtonFg : palette.inkSecondary)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 6)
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

            HStack(spacing: 3) {
                modeTabPill(title: "展架", selected: !vm.discoverPlazaMode) {
                    withAnimation(.easeInOut(duration: 0.2)) { vm.discoverPlazaMode = false }
                }
                modeTabPill(title: "广场", selected: vm.discoverPlazaMode) {
                    withAnimation(.easeInOut(duration: 0.2)) { vm.discoverPlazaMode = true }
                }
            }
            .padding(3)
            .background(palette.surface)
            .clipShape(Capsule())
            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))

            if !vm.discoverPlazaMode {
                Button { vm.refreshActiveDiscover() } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(palette.inkSecondary)
                        .frame(width: 32, height: 32)
                        .background(palette.surface)
                        .clipShape(Circle())
                        .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 10)
    }

    private func modeTabPill(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12, weight: selected ? .semibold : .medium))
                .foregroundColor(selected ? palette.primaryButtonFg : palette.inkSecondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 5.5)
                .background(selected ? palette.primaryButtonBg : Color.clear)
                .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    // MARK: - 立体展架模式

    private var shelfShowcaseContent: some View {
        let books = channelState.books
        let safeIndex = books.isEmpty ? 0 : max(0, min(books.count - 1, channelState.selectedIndex))
        let activeBook = books.isEmpty ? nil : books[safeIndex]

        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if channelSources.isEmpty {
                    ArchiveEmptyCard(
                        icon: vm.discoverChannel == .novel ? "books.vertical" : "sparkles.rectangle.stack",
                        title: "尚未导入\(vm.discoverChannel.label)发现书源",
                        subtitle: "小说与漫画文库相互独立互不干涉。可一键安装开箱即用漫画与公版名著源包，或前往「书源管理 → 主流精品源库」订阅社区源。",
                        actionTitle: "一键安装内置漫画与名著源",
                        palette: palette,
                        secondaryActionTitle: "前往书源管理",
                        action: {
                            if let pack = CuratedBookSubscription.defaults.first(where: { $0.isBuiltinPack }) {
                                Task { await vm.importCuratedSubscription(pack) }
                            }
                        },
                        secondaryAction: onOpenSourceManager
                    )
                    .padding(.horizontal, 16)
                    .padding(.top, 24)
                } else {
                    HStack(spacing: 8) {
                        Button {
                            sourcePickerQuery = ""
                            showSourcePicker = true
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "globe")
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.inkSecondary)
                                Text(channelState.sourceName.isEmpty ? "选择\(vm.discoverChannel.label)书源" : channelState.sourceName)
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .lineLimit(1)
                                if !channelState.activeCategoryTitle.isEmpty {
                                    Text("· \(channelState.activeCategoryTitle)")
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.inkMuted)
                                        .lineLimit(1)
                                }
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundColor(palette.inkMuted)
                            }
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7.5)
                            .background(palette.surface)
                            .clipShape(Capsule())
                            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                        }
                        .buttonStyle(.plain)

                        Spacer(minLength: 4)

                        if !books.isEmpty {
                            Text("\(books.count) 册")
                                .font(.system(size: 12, design: .monospaced))
                                .monospacedDigit()
                                .foregroundColor(palette.inkMuted)
                        }

                        Button {
                            withAnimation(.easeInOut(duration: 0.18)) {
                                vm.discoverViewMode = (vm.discoverViewMode == .grid) ? .list : .grid
                            }
                        } label: {
                            Image(systemName: vm.discoverViewMode == .grid ? "list.bullet" : "square.grid.3x3")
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

                    if channelState.isLoading && books.isEmpty {
                        VStack(spacing: 12) {
                            ProgressView().tint(palette.inkPrimary)
                            Text("正在从「\(channelState.sourceName)」拉取\(vm.discoverChannel.label)书目...")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 80)
                    } else if let err = channelState.error, books.isEmpty {
                        VStack(spacing: 10) {
                            ArchiveEmptyCard(
                                icon: "exclamationmark.triangle",
                                title: "当前分类加载未成功",
                                subtitle: err,
                                actionTitle: "重试拉取",
                                palette: palette,
                                secondaryActionTitle: channelState.authUrl != nil ? "内置网页验证" : nil,
                                action: { vm.refreshActiveDiscover() },
                                secondaryAction: {
                                    if let authUrl = channelState.authUrl {
                                        vm.openWebAuth(
                                            title: "\(channelState.sourceName) 网页验证",
                                            url: authUrl,
                                            hint: "请在网页中完成人机验证或登录后，点击右上角「完成并重试」自动重新加载书单。",
                                            desktopMode: true,
                                            retryTarget: .discover(vm.discoverChannel)
                                        )
                                    }
                                }
                            )

                            if channelSources.count > 1 {
                                Button {
                                    sourcePickerQuery = ""
                                    showSourcePicker = true
                                } label: {
                                    Text("切换其他\(vm.discoverChannel.label)书源")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundColor(palette.inkSecondary)
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 8)
                                        .background(palette.surface)
                                        .clipShape(Capsule())
                                        .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                    } else {
                        IsometricBookshelf3DView(
                            books: books,
                            selectedIndex: safeIndex,
                            palette: palette,
                            height: 348,
                            emptyTitle: "当前榜单暂无书目",
                            emptyHint: "尝试切换上方分类或更换其他书源",
                            onSelectIndex: { idx in vm.selectDiscoverIndex(idx) },
                            onOpenBook: onOpenBook
                        )

                        SelectedBookMetaBarView(
                            book: activeBook,
                            currentIndex: safeIndex,
                            totalCount: books.count,
                            palette: palette,
                            showSynopsis: true,
                            onPrevious: {
                                guard !books.isEmpty else { return }
                                vm.selectDiscoverIndex(safeIndex == 0 ? books.count - 1 : safeIndex - 1)
                            },
                            onNext: {
                                guard !books.isEmpty else { return }
                                vm.selectDiscoverIndex((safeIndex + 1) % books.count)
                            },
                            onOpenBook: onOpenBook
                        )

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

                        if vm.discoverViewMode == .grid {
                            let cols = [
                                GridItem(.flexible(), spacing: 12),
                                GridItem(.flexible(), spacing: 12),
                                GridItem(.flexible(), spacing: 12)
                            ]
                            LazyVGrid(columns: cols, spacing: 16) {
                                ForEach(books) { book in bookGridTile(book) }
                            }
                            .padding(.horizontal, 16)
                        } else {
                            LazyVStack(spacing: 10) {
                                ForEach(books) { book in bookListRow(book) }
                            }
                            .padding(.horizontal, 16)
                        }

                        if channelState.hasMore {
                            Button { vm.loadMoreActiveDiscover() } label: {
                                HStack(spacing: 6) {
                                    if channelState.isLoading { ProgressView().scaleEffect(0.8) }
                                    Text(channelState.isLoading ? "加载中..." : "加载下一页")
                                        .font(.system(size: 13, weight: .medium))
                                }
                                .foregroundColor(palette.inkSecondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 11)
                                .background(palette.surface)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                }
                Color.clear.frame(height: 92)
            }
            .padding(.top, 2)
        }
        .refreshable { vm.refreshActiveDiscover() }
    }

    // MARK: - 书源广场（异步缓存分类 + 不截断展开）

    private var plazaContent: some View {
        VStack(spacing: 8) {
            if !channelSources.isEmpty {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 13))
                            .foregroundColor(palette.inkMuted)
                        TextField("筛选文库书源（名称 / 分组 / 域名）", text: $plazaFilterQuery)
                            .font(.system(size: 13.5))
                            .textInputAutocapitalization(.never)
                            .disableAutocorrection(true)
                        if !plazaFilterQuery.isEmpty {
                            Button { plazaFilterQuery = "" } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundColor(palette.inkMuted)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(palette.surface)
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))

                    Menu {
                        ForEach(plazaGroups, id: \.self) { g in
                            Button(g) { plazaGroupFilter = g }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "line.3.horizontal.decrease.circle")
                                .font(.system(size: 14))
                            if plazaGroupFilter != "全部分组" {
                                Text(plazaGroupFilter)
                                    .font(.system(size: 11.5, weight: .medium))
                                    .lineLimit(1)
                            }
                        }
                        .foregroundColor(palette.inkPrimary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(palette.surface)
                        .clipShape(Capsule())
                        .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                    }
                }
                .padding(.horizontal, 16)
            }

            if filteredPlazaSources.isEmpty {
                ScrollView {
                    ArchiveEmptyCard(
                        icon: "tray",
                        title: channelSources.isEmpty ? "当前频道暂无发现书源" : "没有匹配「\(plazaFilterQuery)」的书源",
                        subtitle: channelSources.isEmpty
                            ? "在书源广场可按书源展开所有分类，向左滑动书源行可快速删除该书源。"
                            : "清空筛选词或切换分组可查看全部 \(channelSources.count) 个发现书源。",
                        actionTitle: channelSources.isEmpty ? "去书源管理导入" : "重置筛选",
                        palette: palette
                    ) {
                        if channelSources.isEmpty { onOpenSourceManager() }
                        else { plazaFilterQuery = ""; plazaGroupFilter = "全部分组" }
                    }
                    .padding(16)
                }
            } else {
                List {
                    Section {
                        ForEach(filteredPlazaSources) { src in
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
                        Text("共 \(filteredPlazaSources.count) 个\(vm.discoverChannel.label)发现源 · 左滑任意书源可快捷删除")
                            .font(.system(size: 11.5))
                            .foregroundColor(palette.inkMuted)
                            .padding(.bottom, 84)
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
        .task {
            vm.preloadExploreCategories(for: channelSources)
        }
    }

    private func plazaSourceRow(_ source: LegadoBookSource) -> some View {
        let isExpanded = expandedPlazaSourceUrl == source.bookSourceUrl
        let allCats = vm.cachedExploreCategories(for: source).filter { !$0.isHeader && !$0.url.isEmpty }
        let showingAll = showAllCategoriesForSource.contains(source.bookSourceUrl)
        let displayedCats = (showingAll || allCats.count <= 24) ? allCats : Array(allCats.prefix(24))

        return VStack(alignment: .leading, spacing: 10) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    expandedPlazaSourceUrl = isExpanded ? nil : source.bookSourceUrl
                }
                if allCats.isEmpty {
                    vm.preloadExploreCategories(for: [source])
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
                        Text(allCats.isEmpty ? "点击展开解析分类 · 左滑可删除" : "\(allCats.count) 个发现分类 · 左滑可删除")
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

            if isExpanded && !displayedCats.isEmpty {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                    ForEach(displayedCats) { cat in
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

                if allCats.count > 24 && !showingAll {
                    Button {
                        withAnimation { _ = showAllCategoriesForSource.insert(source.bookSourceUrl) }
                    } label: {
                        Text("展开全部 \(allCats.count) 个分类")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(palette.inkSecondary)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(palette.surfaceSubtle.opacity(0.6))
                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    // MARK: - 书目网格与列表行

    private func bookGridTile(_ book: BookItem) -> some View {
        Button { onOpenBook(book) } label: {
            VStack(alignment: .leading, spacing: 6) {
                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(book.mediaType.codePrefix)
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
                        badge: book.mediaType.codePrefix,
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
                Text(book.author.isEmpty ? "佚名" : book.author)
                    .font(.system(size: 10.5))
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
                    cornerRadius: 8,
                    localFilePath: book.coverFilePath
                )
                .frame(width: 64)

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
                    Text("\(book.author.isEmpty ? "佚名" : book.author) · \(book.status)")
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
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
        }
        .buttonStyle(.plain)
    }

    // MARK: - 书源切换弹窗

    private var sourcePickerSheet: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack(spacing: 7) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 13.5))
                        .foregroundColor(palette.inkMuted)
                    TextField("搜索\(vm.discoverChannel.label)书源名称 / 分组 / 域名", text: $sourcePickerQuery)
                        .font(.system(size: 14))
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                    if !sourcePickerQuery.isEmpty {
                        Button { sourcePickerQuery = "" } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(palette.inkMuted)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(palette.surfaceSubtle)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 6)

                HStack {
                    Text("仅切换当前\(vm.discoverChannel.label)展架 · 匹配 \(filteredPickerSources.count) / \(channelSources.count) 个源")
                        .font(.system(size: 11.5))
                        .foregroundColor(palette.inkMuted)
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 6)

                List {
                    if filteredPickerSources.isEmpty {
                        VStack(spacing: 10) {
                            Text("未找到匹配的\(vm.discoverChannel.label)书源")
                                .font(.system(size: 14))
                                .foregroundColor(palette.inkMuted)
                            Button("清除搜索词") { sourcePickerQuery = "" }
                                .font(.system(size: 13, weight: .semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 30)
                        .listRowSeparator(.hidden)
                    } else {
                        ForEach(filteredPickerSources) { src in
                            Button {
                                vm.selectDiscoverSource(src, mediaOverride: vm.discoverChannel)
                                showSourcePicker = false
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(src.bookSourceName)
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(palette.inkPrimary)
                                        Text("\(src.mediaType.label) · \(src.displayGroup)")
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
                }
                .listStyle(.plain)
            }
            .navigationTitle("选择\(vm.discoverChannel.label)书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("管理书源") {
                        showSourcePicker = false
                        onOpenSourceManager()
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { showSourcePicker = false }
                }
            }
        }
    }
}
