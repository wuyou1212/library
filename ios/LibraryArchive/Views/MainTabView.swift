import SwiftUI

enum AppMainTab: Int, CaseIterable, Identifiable {
    case discover = 0
    case cinema = 1
    case shelf = 2
    case local = 3
    case profile = 4

    var id: Int { rawValue }
    var title: String {
        switch self {
        case .discover: return "文库"
        case .cinema: return "影视"
        case .shelf: return "书架"
        case .local: return "本地"
        case .profile: return "我的"
        }
    }
    var icon: String {
        switch self {
        case .discover: return "safari"
        case .cinema: return "film"
        case .shelf: return "books.vertical"
        case .local: return "folder"
        case .profile: return "person"
        }
    }
}

enum ArchiveRoute: Hashable {
    case bookDetail(BookItem)
    case bookSearch
    case videoSearch
    case sourceManager
    case browseHistory
}

/// 图书馆主框架：5 Tab + 液态玻璃浮动胶囊底栏 + 统一路由 + 内置网页验证弹窗
struct MainTabView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @State private var selectedTab: AppMainTab = .discover
    @State private var path: [ArchiveRoute] = []

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        NavigationStack(path: $path) {
            ZStack(alignment: .bottom) {
                Group {
                    switch selectedTab {
                    case .discover:
                        DiscoverView(
                            onOpenBook: { path.append(.bookDetail($0)) },
                            onOpenSearch: { path.append(.bookSearch) },
                            onOpenSourceManager: { path.append(.sourceManager) }
                        )
                    case .cinema:
                        VideoCinemaView(
                            onOpenVideoSearch: { path.append(.videoSearch) }
                        )
                    case .shelf:
                        BookshelfView(
                            onOpenBook: { path.append(.bookDetail($0)) },
                            onOpenSearch: { path.append(.bookSearch) }
                        )
                    case .local:
                        LocalArchiveView(
                            onOpenBook: { path.append(.bookDetail($0)) }
                        )
                    case .profile:
                        ProfileView(
                            onOpenSourceManager: { path.append(.sourceManager) },
                            onOpenBrowseHistory: { path.append(.browseHistory) }
                        )
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                floatingGlassTabBar
            }
            .navigationDestination(for: ArchiveRoute.self) { route in
                switch route {
                case .bookDetail(let book):
                    BookDetailView(book: book)
                case .bookSearch:
                    BookSearchView(onOpenBook: { path.append(.bookDetail($0)) })
                case .videoSearch:
                    VideoSearchView()
                case .sourceManager:
                    SourceManagerView()
                case .browseHistory:
                    BrowseHistoryView(onOpenBook: { path.append(.bookDetail($0)) })
                }
            }
        }
        .overlay(alignment: .top) {
            if let msg = vm.toastMessage {
                Text(msg)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(palette.primaryButtonFg)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(palette.primaryButtonBg.opacity(0.92))
                    .clipShape(Capsule())
                    .shadow(color: Color.black.opacity(0.14), radius: 8, y: 4)
                    .padding(.top, 54)
                    .padding(.horizontal, 24)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .sheet(item: $vm.activeWebAuth) { ctx in
            WebAuthSheetView(context: ctx, palette: palette) {
                vm.refreshCloudCookieRevision()
                if let sourceUrl = ctx.sourceUrlForRetry {
                    vm.checkSourceByUrl(sourceUrl)
                }
            }
        }
    }

    // MARK: - 液态玻璃浮动胶囊底栏（呼应 Android v2.5 视觉并采用原生材质）

    private var floatingGlassTabBar: some View {
        HStack(spacing: 4) {
            ForEach(AppMainTab.allCases) { tab in
                let isSelected = selectedTab == tab
                Button {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.8)) {
                        selectedTab = tab
                    }
                } label: {
                    VStack(spacing: 3) {
                        Image(systemName: tab.icon)
                            .font(.system(size: 17, weight: isSelected ? .semibold : .regular))
                        Text(tab.title)
                            .font(.system(size: 10.5, weight: isSelected ? .semibold : .medium))
                    }
                    .foregroundColor(isSelected ? palette.inkPrimary : palette.inkMuted)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .background(
                        Group {
                            if isSelected {
                                Capsule()
                                    .fill(palette.surfaceRaised.opacity(vm.isDarkTheme ? 0.22 : 0.85))
                                    .shadow(color: Color.black.opacity(0.06), radius: 4, y: 1)
                            }
                        }
                    )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(.ultraThinMaterial)
        .clipShape(Capsule())
        .overlay(
            Capsule()
                .stroke(palette.hairline.opacity(0.9), lineWidth: 0.8)
        )
        .shadow(color: Color.black.opacity(vm.isDarkTheme ? 0.35 : 0.08), radius: 14, y: 6)
        .padding(.horizontal, 18)
        .padding(.bottom, 8)
    }
}
