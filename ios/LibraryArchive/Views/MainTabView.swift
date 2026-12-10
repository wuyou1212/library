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

/// 图书馆主框架：5 Tab 保活切换 + 液态玻璃浮动胶囊底栏 + 统一路由 + 内置桌面网页验证与回跳重试
struct MainTabView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    @State private var selectedTab: AppMainTab = .discover
    @State private var path: [ArchiveRoute] = []

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        NavigationStack(path: $path) {
            ZStack(alignment: .bottom) {
                // 保持 5 个主 Tab 视图状态存活，切换 Tab 时保留列表位置、子标签页与输入状态
                ZStack {
                    DiscoverView(
                        onOpenBook: { path.append(.bookDetail($0)) },
                        onOpenSearch: { path.append(.bookSearch) },
                        onOpenSourceManager: { path.append(.sourceManager) }
                    )
                    .opacity(selectedTab == .discover ? 1 : 0)
                    .allowsHitTesting(selectedTab == .discover)
                    .zIndex(selectedTab == .discover ? 1 : 0)

                    VideoCinemaView(
                        onOpenVideoSearch: { path.append(.videoSearch) }
                    )
                    .opacity(selectedTab == .cinema ? 1 : 0)
                    .allowsHitTesting(selectedTab == .cinema)
                    .zIndex(selectedTab == .cinema ? 1 : 0)

                    BookshelfView(
                        onOpenBook: { path.append(.bookDetail($0)) },
                        onOpenSearch: { path.append(.bookSearch) }
                    )
                    .opacity(selectedTab == .shelf ? 1 : 0)
                    .allowsHitTesting(selectedTab == .shelf)
                    .zIndex(selectedTab == .shelf ? 1 : 0)

                    LocalArchiveView(
                        onOpenBook: { path.append(.bookDetail($0)) }
                    )
                    .opacity(selectedTab == .local ? 1 : 0)
                    .allowsHitTesting(selectedTab == .local)
                    .zIndex(selectedTab == .local ? 1 : 0)

                    ProfileView(
                        onOpenSourceManager: { path.append(.sourceManager) },
                        onOpenBrowseHistory: { path.append(.browseHistory) },
                        onOpenVideoTab: { selectedTab = .cinema }
                    )
                    .opacity(selectedTab == .profile ? 1 : 0)
                    .allowsHitTesting(selectedTab == .profile)
                    .zIndex(selectedTab == .profile ? 1 : 0)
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
            WebAuthSheetView(
                context: ctx,
                palette: palette,
                onCompleteAndRetry: {
                    vm.handleWebAuthRetry(for: ctx.retryTarget, fallbackSourceUrl: ctx.sourceUrlForRetry)
                },
                onDismissed: {
                    vm.refreshCloudCookieRevision()
                }
            )
        }
    }

    // MARK: - 液态玻璃浮动胶囊底栏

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
