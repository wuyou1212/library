import SwiftUI
import UIKit
import UniformTypeIdentifiers

// MARK: - 书架视图

struct BookshelfView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void
    let onOpenSearch: () -> Void

    @State private var filter: MediaFilter = .all
    @State private var isGridView: Bool = true
    private var palette: ArchivePalette { vm.palette }

    private var displayedBooks: [BookItem] {
        vm.shelfBooks.filter { book in
            switch filter {
            case .all: return true
            case .novel: return book.mediaType == .novel
            case .comic: return book.mediaType == .comic
            }
        }
    }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("书架")
                            .font(.system(size: 24, weight: .bold))
                            .foregroundColor(palette.inkPrimary)
                        Text("SHELF · \(vm.shelfBooks.count) VOLUMES")
                            .font(.system(size: 10, weight: .medium, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                    }
                    Spacer()
                    Button { isGridView.toggle() } label: {
                        Image(systemName: isGridView ? "list.bullet" : "square.grid.3x3")
                            .font(.system(size: 14.5, weight: .medium))
                            .foregroundColor(palette.inkPrimary)
                            .frame(width: 36, height: 36)
                            .background(palette.surface)
                            .clipShape(Circle())
                            .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
                    }
                    Button(action: onOpenSearch) {
                        Image(systemName: "magnifyingglass")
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

                HStack(spacing: 8) {
                    ForEach(MediaFilter.allCases) { mf in
                        ArchiveChip(title: mf.label, selected: filter == mf, palette: palette) {
                            filter = mf
                        }
                    }
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 10)

                if displayedBooks.isEmpty {
                    ScrollView {
                        ArchiveEmptyCard(
                            icon: "books.vertical",
                            title: "书架空空如也",
                            subtitle: "在「文库」或搜索结果中将喜欢的小说、漫画加入书架，或导入本地 TXT 文档。",
                            actionTitle: "去搜索书籍",
                            palette: palette,
                            action: onOpenSearch
                        )
                        .padding(16)
                    }
                } else if isGridView {
                    ScrollView {
                        let cols = [
                            GridItem(.flexible(), spacing: 12),
                            GridItem(.flexible(), spacing: 12),
                            GridItem(.flexible(), spacing: 12)
                        ]
                        LazyVGrid(columns: cols, spacing: 16) {
                            ForEach(displayedBooks) { book in
                                Button { onOpenBook(book) } label: {
                                    VStack(alignment: .leading, spacing: 6) {
                                        ArchiveCoverView(
                                            urlString: book.coverUrl,
                                            referer: book.coverReferer,
                                            title: book.title,
                                            code: book.catalogCode,
                                            badge: book.isLocal ? "TXT" : book.mediaType.codePrefix,
                                            palette: palette
                                        )
                                        Text(book.title)
                                            .font(.system(size: 13, weight: .semibold))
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
                        .padding(.bottom, 92)
                    }
                } else {
                    List {
                        ForEach(displayedBooks) { book in
                            Button { onOpenBook(book) } label: {
                                HStack(spacing: 12) {
                                    ArchiveCoverView(
                                        urlString: book.coverUrl,
                                        referer: book.coverReferer,
                                        title: book.title,
                                        code: book.catalogCode,
                                        badge: book.mediaType.codePrefix,
                                        palette: palette,
                                        cornerRadius: 8
                                    )
                                    .frame(width: 58)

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
                                        Text(book.author)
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
                            .listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
                            .listRowSeparator(.hidden)
                            .listRowBackground(Color.clear)
                            .swipeActions(edge: .trailing) {
                                Button(role: .destructive) { vm.toggleShelf(book) } label: {
                                    Label("移出书架", systemImage: "trash")
                                }
                            }
                        }
                        Color.clear.frame(height: 84)
                            .listRowSeparator(.hidden)
                            .listRowBackground(Color.clear)
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
        }
    }
}

// MARK: - 本地藏书视图

struct LocalArchiveView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenBook: (BookItem) -> Void

    @State private var showTxtImporter = false
    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("本地")
                            .font(.system(size: 24, weight: .bold))
                            .foregroundColor(palette.inkPrimary)
                        Text("LOCAL ARCHIVE · \(vm.localBooks.count) TXT")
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
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 12)

                if vm.localBooks.isEmpty {
                    ScrollView {
                        ArchiveEmptyCard(
                            icon: "doc.text",
                            title: "尚无本地藏书",
                            subtitle: "支持从 iPhone / iPad「文件」App 导入 UTF-8 或 GBK/GB18030 编码的 TXT 小说，自动智能识别章节目录。",
                            actionTitle: "选择本地 TXT 文件",
                            palette: palette
                        ) {
                            showTxtImporter = true
                        }
                        .padding(16)
                    }
                } else {
                    List {
                        ForEach(vm.localBooks) { book in
                            Button { onOpenBook(book) } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: "doc.plaintext")
                                        .font(.system(size: 24, weight: .light))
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
                            .listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
                            .listRowSeparator(.hidden)
                            .listRowBackground(Color.clear)
                            .swipeActions(edge: .trailing) {
                                Button(role: .destructive) { vm.deleteLocalBook(book) } label: {
                                    Label("删除", systemImage: "trash")
                                }
                            }
                        }
                        Color.clear.frame(height: 84)
                            .listRowSeparator(.hidden)
                            .listRowBackground(Color.clear)
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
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

// MARK: - 我的 / 设置中心（8 套低饱和档案主题 + 书源管理 + 历史浏览）

struct ProfileView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenSourceManager: () -> Void
    let onOpenBrowseHistory: () -> Void

    @State private var showBackupImporter = false
    @State private var exportedBackupUrl: URL? = nil
    @State private var isCheckingUpdate = false
    @State private var updateService = AppUpdateService()
    @State private var detectedRelease: IOSReleaseInfo? = nil
    @State private var useChinaMirror = true

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // 标题与概览卡片
                    VStack(alignment: .leading, spacing: 4) {
                        Text("我的")
                            .font(.system(size: 24, weight: .bold))
                            .foregroundColor(palette.inkPrimary)
                        Text("LIBRARY ARCHIVE · iOS EDITION")
                            .font(.system(size: 10, weight: .medium, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                    }

                    // 数据概览三栏
                    HStack(spacing: 10) {
                        statCard(label: "已装书源", value: "\(vm.bookSources.count)")
                        statCard(label: "影视站点", value: "\(vm.videoSources.count)")
                        statCard(label: "书架藏书", value: "\(vm.shelfBooks.count)")
                    }

                    // 核心管理入口
                    VStack(spacing: 0) {
                        profileActionRow(
                            icon: "slider.horizontal.3",
                            title: "书源管理",
                            subtitle: "导入 Legado JSON、深度校验、网页同步 Cookie",
                            action: onOpenSourceManager
                        )
                        Divider().background(palette.hairline)
                        profileActionRow(
                            icon: "clock.arrow.circlepath",
                            title: "历史浏览",
                            subtitle: "阅读记录 \(vm.historyBooks.count) 本 · 观影记录 \(vm.videoHistory.count) 部",
                            action: onOpenBrowseHistory
                        )
                        Divider().background(palette.hairline)
                        if let backupUrl = exportedBackupUrl {
                            ShareLink(item: backupUrl) {
                                HStack(spacing: 12) {
                                    Image(systemName: "square.and.arrow.up")
                                        .font(.system(size: 16))
                                        .foregroundColor(palette.statusOk)
                                        .frame(width: 34, height: 34)
                                        .background(palette.surfaceSubtle)
                                        .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("分享 / 保存已生成的备份 JSON")
                                            .font(.system(size: 15, weight: .semibold))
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
                                .padding(14)
                            }
                            .buttonStyle(.plain)
                        } else {
                            profileActionRow(
                                icon: "externaldrive.badge.plus",
                                title: "导出数据备份 (JSON)",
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
                        Divider().background(palette.hairline)
                        profileActionRow(
                            icon: "tray.and.arrow.down",
                            title: "恢复备份 / 导入书源 JSON",
                            subtitle: "支持导入全量备份或 Android/Legado 书源文件",
                            action: { showBackupImporter = true }
                        )
                        Divider().background(palette.hairline)
                        profileActionRow(
                            icon: "arrow.triangle.2.circlepath.circle",
                            title: isCheckingUpdate ? "正在检查云端更新..." : "检查软件更新 (v\(AppUpdateService.currentVersionName))",
                            subtitle: "直连云端最新 Release（内置国内加速，免登裸下 .ipa）",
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

                    // 8 套低饱和档案配色切换
                    VStack(alignment: .leading, spacing: 10) {
                        Text("档案色调主题（8 套）")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)

                        let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]
                        LazyVGrid(columns: cols, spacing: 10) {
                            ForEach(ArchiveThemePreset.allCases) { preset in
                                let p = preset.palette
                                let selected = vm.settings.themePreset == preset
                                Button {
                                    withAnimation(.easeInOut(duration: 0.2)) {
                                        vm.updateThemePreset(preset)
                                    }
                                } label: {
                                    HStack(spacing: 10) {
                                        RoundedRectangle(cornerRadius: 7, style: .continuous)
                                            .fill(p.background)
                                            .frame(width: 28, height: 28)
                                            .overlay(
                                                Circle().fill(p.inkPrimary).frame(width: 10, height: 10)
                                            )
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                                    .stroke(p.borderStrong, lineWidth: 0.8)
                                            )
                                        Text(preset.displayName)
                                            .font(.system(size: 13, weight: selected ? .semibold : .medium))
                                            .foregroundColor(palette.inkPrimary)
                                        Spacer()
                                        if selected {
                                            Image(systemName: "checkmark")
                                                .font(.system(size: 12, weight: .bold))
                                                .foregroundColor(palette.statusOk)
                                        }
                                    }
                                    .padding(11)
                                    .background(palette.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .stroke(selected ? palette.inkPrimary : palette.hairline, lineWidth: selected ? 1.4 : 0.8)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // 显示偏好
                    VStack(spacing: 0) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("档案微细方格底纹")
                                    .font(.system(size: 14.5, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                Text("在书架与文库背景铺设低对比纸质方格")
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
                        .padding(14)
                    }
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    Color.clear.frame(height: 88)
                }
                .padding(16)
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
                useChinaMirror: $useChinaMirror,
                palette: palette,
                onToast: { vm.showToast($0) }
            )
        }
    }

    private func statCard(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value)
                .font(.system(size: 20, weight: .bold, design: .monospaced))
                .foregroundColor(palette.inkPrimary)
            Text(label)
                .font(.system(size: 11.5))
                .foregroundColor(palette.inkMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(13)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private func profileActionRow(icon: String, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 16))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 34, height: 34)
                    .background(palette.surfaceSubtle)
                    .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(palette.inkPrimary)
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundColor(palette.inkMuted)
                        .lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(palette.inkMuted)
            }
            .padding(14)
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

// MARK: - iOS 软件更新详情弹窗（支持国内加速、TrollStore 巨魔、SideStore/AltStore 与免登裸下 .ipa）

struct IOSUpdateSheetView: View {
    let info: IOSReleaseInfo
    @Binding var useChinaMirror: Bool
    let palette: ArchivePalette
    let onToast: (String) -> Void
    @Environment(\.dismiss) private var dismiss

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

                    Toggle(isOn: $useChinaMirror) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("启用国内加速通道")
                                .font(.system(size: 14, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                            Text("国内无代理环境建议保持开启，直下免解压 .ipa")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                    }
                    .tint(palette.primaryButtonBg)
                    .padding(12)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    VStack(spacing: 10) {
                        Button {
                            AppUpdateService.openInBrowser(activeUrl)
                        } label: {
                            Label("直接下载新版 .ipa（免登录免解压）", systemImage: "arrow.down.circle.fill")
                                .font(.system(size: 14.5, weight: .semibold))
                                .foregroundColor(palette.primaryButtonFg)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(palette.primaryButtonBg)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }

                        HStack(spacing: 10) {
                            Button {
                                if !AppUpdateService.openInstallerScheme(schemePrefix: "apple-magnifier://install?url=", ipaUrl: activeUrl) {
                                    onToast("当前设备未检测到 TrollStore 巨魔商店，请使用直接下载")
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
                                    onToast("未检测到 SideStore / AltStore，请使用直接下载")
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

                        Button {
                            UIPasteboard.general.string = activeUrl
                            onToast("已复制新版 .ipa 直链，可直接发给朋友或粘贴到轻松签")
                        } label: {
                            Label("复制 .ipa 直链（用于轻松签 / 转发给朋友）", systemImage: "doc.on.doc")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(palette.inkSecondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(palette.surfaceSubtle)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                    }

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
}
