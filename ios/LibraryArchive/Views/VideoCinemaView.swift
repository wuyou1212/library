import AVFoundation
import AVKit
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// 放映室（iOS 旗舰手势播放器 + 苹果 CMS JSON/XML / TVBox T4 / AppYsV2 / XBPQ / M3U 直播 / 本地视频）
struct VideoCinemaView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onOpenVideoSearch: () -> Void

    @State private var activeTab: Int = 0 // 0=片库 1=直播 2=追番 3=本地（对齐 Android 4 标签）
    @State private var showSitePicker = false
    @State private var sitePickerQuery = ""
    @State private var sitePickerKindFilter = 0 // 0=全部 1=点播 2=直播
    @State private var showImportSheet = false
    @State private var importInput = ""
    @State private var isImporting = false
    @State private var showLocalVideoImporter = false
    @State private var selectedVideo: VideoItem? = nil

    private var palette: ArchivePalette { vm.palette }

    private var filteredSitePickerSources: [VideoSource] {
        let q = sitePickerQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        return vm.videoSources.filter { src in
            if sitePickerKindFilter == 1 && src.kind.isLive { return false }
            if sitePickerKindFilter == 2 && !src.kind.isLive { return false }
            if q.isEmpty { return true }
            return src.name.localizedCaseInsensitiveContains(q)
                || src.notes.localizedCaseInsensitiveContains(q)
                || src.kind.badgeLabel.localizedCaseInsensitiveContains(q)
        }
    }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                headerBar
                segmentBar

                if activeTab == 0 {
                    catalogTabView
                } else if activeTab == 1 {
                    liveTabView
                } else if activeTab == 2 {
                    watchlistTabView
                } else {
                    localVideoTabView
                }
            }
        }
        .sheet(isPresented: $showSitePicker) { sitePickerSheet }
        .sheet(isPresented: $showImportSheet) { importVideoSheet }
        .fullScreenCover(item: $selectedVideo) { item in
            VideoDetailAndPlayerView(item: item, onQuickSearchTitle: { title in
                selectedVideo = nil
                vm.videoSearchQuery = title
                vm.searchVideos(title)
                onOpenVideoSearch()
            })
            .environmentObject(vm)
        }
        .fileImporter(
            isPresented: $showLocalVideoImporter,
            allowedContentTypes: [.movie, .mpeg4Movie, .quickTimeMovie, .video],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                for u in urls { vm.importLocalVideoFile(from: u) }
            }
        }
    }

    // MARK: - 顶栏（1:1 复刻 Android OK影视 / 放映室风格：左侧一键换站点胶囊 + 右侧 3 枚圆形功能键）

    private var headerBar: some View {
        HStack(spacing: 8) {
            Button {
                sitePickerQuery = ""
                sitePickerKindFilter = activeTab == 1 ? 2 : 0
                showSitePicker = true
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "film.stack")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(palette.inkPrimary)
                    Text(activeTab == 1 ? (vm.activeLiveSource?.name ?? "选择直播源") : (vm.activeVideoSource?.name ?? "选择影视站点"))
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundColor(palette.inkPrimary)
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    if let kind = (activeTab == 1 ? vm.activeLiveSource?.kind : vm.activeVideoSource?.kind) {
                        Text(kind.badgeLabel)
                            .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                            .padding(.horizontal, 5.5)
                            .padding(.vertical, 2)
                            .background(palette.surfaceRaised)
                            .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                    }
                    Image(systemName: "chevron.down")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundColor(palette.inkMuted)
                }
                .padding(.horizontal, 12)
                .frame(height: 40)
                .frame(maxWidth: .infinity)
                .background(palette.surface)
                .clipShape(Capsule())
                .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)

            Button(action: onOpenVideoSearch) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 38, height: 38)
                    .background(palette.surface)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)

            Button { showImportSheet = true } label: {
                Image(systemName: "link")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 38, height: 38)
                    .background(palette.surface)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)

            Button {
                sitePickerQuery = ""
                sitePickerKindFilter = 0
                showSitePicker = true
            } label: {
                Image(systemName: "globe")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .frame(width: 38, height: 38)
                    .background(palette.surface)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 8)
    }

    private var segmentBar: some View {
        HStack(spacing: 3) {
            segmentPill("片库", index: 0)
            segmentPill(vm.liveVideoSources.isEmpty ? "直播" : "直播 \(vm.liveVideoSources.count)", index: 1)
            segmentPill(vm.videoWatchlist.isEmpty ? "追番" : "追番 \(vm.videoWatchlist.count)", index: 2)
            segmentPill(vm.localVideos.isEmpty ? "本地" : "本地 \(vm.localVideos.count)", index: 3)
        }
        .padding(3)
        .background(palette.surfaceSubtle)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
        .padding(.horizontal, 16)
        .padding(.bottom, 10)
    }

    private func segmentPill(_ title: String, index: Int) -> some View {
        let selected = activeTab == index
        return Button {
            withAnimation(.easeInOut(duration: 0.18)) { activeTab = index }
        } label: {
            Text(title)
                .font(.system(size: 12.5, weight: selected ? .semibold : .regular))
                .foregroundColor(selected ? palette.inkPrimary : palette.inkSecondary)
                .frame(maxWidth: .infinity)
                .frame(height: 32)
                .background(selected ? palette.surface : Color.clear)
                .clipShape(RoundedRectangle(cornerRadius: 7.5, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 7.5, style: .continuous)
                        .stroke(selected ? palette.hairline : Color.clear, lineWidth: 0.6)
                )
        }
        .buttonStyle(.plain)
    }

    // MARK: - 片库页

    private var catalogTabView: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if !vm.videoHistory.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("继续观看")
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Spacer()
                            Text("共 \(vm.videoHistory.count) 部")
                                .font(.system(size: 11.5))
                                .foregroundColor(palette.inkMuted)
                        }
                        .padding(.horizontal, 16)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 10) {
                                ForEach(vm.videoHistory.prefix(10)) { item in
                                    Button { selectedVideo = item } label: {
                                        HStack(spacing: 10) {
                                            ArchiveCoverView(
                                                urlString: item.posterUrl,
                                                referer: nil,
                                                title: item.title,
                                                code: item.catalogCode,
                                                badge: "VD",
                                                palette: palette,
                                                aspectRatio: 0.72,
                                                cornerRadius: 7
                                            )
                                            .frame(width: 44)

                                            VStack(alignment: .leading, spacing: 4) {
                                                Text(item.title)
                                                    .font(.system(size: 13, weight: .semibold))
                                                    .foregroundColor(palette.inkPrimary)
                                                    .lineLimit(1)
                                                let posText = item.lastPositionSec > 5 ? " · \(Self.formatTime(item.lastPositionSec))" : ""
                                                Text((item.lastEpisodeTitle.isEmpty ? item.status : item.lastEpisodeTitle) + posText)
                                                    .font(.system(size: 11))
                                                    .foregroundColor(palette.inkMuted)
                                                    .lineLimit(1)
                                            }
                                            .frame(width: 124, alignment: .leading)
                                        }
                                        .padding(8)
                                        .background(palette.surface)
                                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                }

                if vm.videoSources.isEmpty {
                    ArchiveEmptyCard(
                        icon: "film",
                        title: "尚未配置影视片源",
                        subtitle: "原生支持双龙、饭太硬多仓与单仓加密链接、金牌/文采秒播、AppGet/AppQi 蓝光、巴士动漫、苹果 CMS JSON/XML、T4、XBPQ 及 M3U 直播单。",
                        actionTitle: "一键导入影视配置",
                        palette: palette
                    ) {
                        showImportSheet = true
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                } else if vm.activeVideoSource?.kind == .cloudDriveConfig {
                    cloudDriveConfigCenterView
                } else {
                    if !vm.videoCategories.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ArchiveChip(title: "推荐", selected: vm.activeVideoCategoryId.isEmpty, palette: palette) {
                                    vm.selectVideoCategory("")
                                }
                                ForEach(vm.videoCategories) { cat in
                                    ArchiveChip(title: cat.name, selected: vm.activeVideoCategoryId == cat.id, palette: palette) {
                                        vm.selectVideoCategory(cat.id)
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    if vm.isLoadingVideos && vm.videoFeed.isEmpty {
                        VStack(spacing: 10) {
                            ProgressView().tint(palette.inkPrimary)
                            Text("正在从「\(vm.activeVideoSource?.name ?? "当前站点")」拉取片单...")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 60)
                    } else if let err = vm.videoError, vm.videoFeed.isEmpty {
                        VStack(spacing: 12) {
                            ArchiveEmptyCard(
                                icon: "exclamationmark.triangle",
                                title: "当前站点暂时未能拉取片单",
                                subtitle: err,
                                actionTitle: "重试",
                                palette: palette
                            ) {
                                vm.loadVideoFeed(reset: true)
                            }
                            Button {
                                sitePickerQuery = ""
                                sitePickerKindFilter = 1
                                showSitePicker = true
                            } label: {
                                Text("切换其他可用站点")
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundColor(palette.inkPrimary)
                                    .padding(.horizontal, 18)
                                    .padding(.vertical, 9)
                                    .background(palette.surface)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 16)
                    } else {
                        let cols = [
                            GridItem(.flexible(), spacing: 10),
                            GridItem(.flexible(), spacing: 10),
                            GridItem(.flexible(), spacing: 10)
                        ]
                        LazyVGrid(columns: cols, spacing: 14) {
                            ForEach(vm.videoFeed) { item in
                                videoGridCard(item)
                            }
                        }
                        .padding(.horizontal, 16)

                        if vm.videoHasMore {
                            Button { vm.loadVideoFeed(reset: false) } label: {
                                Text(vm.isLoadingVideos ? "加载中..." : "加载更多片单")
                                    .font(.system(size: 13, weight: .medium))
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
            .padding(.top, 4)
        }
        .refreshable { vm.loadVideoFeed(reset: true) }
    }

    // MARK: - 我的云盘｜网盘配置中心（1:1 复刻 Android 圆形图标配置网格）

    private var cloudDriveConfigCenterView: some View {
        let _ = vm.cloudCookieRevision
        let quarkOk = vm.hasCloudDriveCookie(domainKeyword: "quark.cn")
        let ucOk = vm.hasCloudDriveCookie(domainKeyword: "uc.cn")
        let aliOk = vm.hasCloudDriveCookie(domainKeyword: "alipan.com") || vm.hasCloudDriveCookie(domainKeyword: "aliyundrive.com")
        let pan115Ok = vm.hasCloudDriveCookie(domainKeyword: "115.com")

        return VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                Text("网盘登录与凭证配置")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                Text("点击下方圆形网盘入口将唤起内置浏览器登录，完成后自动同步 Cookie 供网盘资源使用；也可点击左上角直接切换「金牌/文采秒播」或「王子/茉莉蓝光 APP」免登录看正经影视。")
                    .font(.system(size: 12.5))
                    .foregroundColor(palette.inkMuted)
                    .lineSpacing(3)
            }
            .padding(.horizontal, 16)

            let cols = [
                GridItem(.flexible(), spacing: 12),
                GridItem(.flexible(), spacing: 12),
                GridItem(.flexible(), spacing: 12)
            ]
            LazyVGrid(columns: cols, spacing: 14) {
                cloudDriveActionTile(
                    icon: "cloud.fill",
                    title: "夸克网盘",
                    subtitle: quarkOk ? "已登录" : "点击登录",
                    accentColor: Color(hex: 0x2F6FE4),
                    isConnected: quarkOk
                ) {
                    vm.openWebAuth(title: "夸克网盘登录", url: "https://pan.quark.cn/")
                }
                cloudDriveActionTile(
                    icon: "externaldrive.connected.to.line.below.fill",
                    title: "UC 网盘",
                    subtitle: ucOk ? "已登录" : "点击登录",
                    accentColor: Color(hex: 0xE57A1F),
                    isConnected: ucOk
                ) {
                    vm.openWebAuth(title: "UC 网盘登录", url: "https://drive.uc.cn/")
                }
                cloudDriveActionTile(
                    icon: "tray.full.fill",
                    title: "阿里云盘",
                    subtitle: aliOk ? "已登录" : "点击登录",
                    accentColor: Color(hex: 0x5B5CE6),
                    isConnected: aliOk
                ) {
                    vm.openWebAuth(title: "阿里云盘登录", url: "https://www.alipan.com/")
                }
                cloudDriveActionTile(
                    icon: "server.rack",
                    title: "115 网盘",
                    subtitle: pan115Ok ? "已登录" : "点击登录",
                    accentColor: Color(hex: 0x1E8F6B),
                    isConnected: pan115Ok
                ) {
                    vm.openWebAuth(title: "115 网盘登录", url: "https://115.com/")
                }
                cloudDriveActionTile(
                    icon: "arrow.triangle.2.circlepath",
                    title: "刷新状态",
                    subtitle: "检测凭证",
                    accentColor: palette.inkSecondary,
                    isConnected: false
                ) {
                    vm.refreshCloudCookieRevision()
                    vm.showToast("已刷新本地网盘 Cookie 登录状态")
                }
                cloudDriveActionTile(
                    icon: "trash.circle.fill",
                    title: "清除凭证",
                    subtitle: "重置网盘",
                    accentColor: palette.statusError,
                    isConnected: false
                ) {
                    vm.clearCloudDriveCookies()
                }
            }
            .padding(.horizontal, 16)
        }
        .padding(.top, 4)
    }

    private func cloudDriveActionTile(
        icon: String,
        title: String,
        subtitle: String,
        accentColor: Color,
        isConnected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                ZStack(alignment: .topTrailing) {
                    Image(systemName: icon)
                        .font(.system(size: 24, weight: .medium))
                        .foregroundColor(.white)
                        .frame(width: 58, height: 58)
                        .background(accentColor)
                        .clipShape(Circle())
                    if isConnected {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 16))
                            .foregroundColor(palette.statusOk)
                            .background(Circle().fill(palette.surface).frame(width: 15, height: 15))
                            .offset(x: 2, y: -2)
                    }
                }
                Text(title)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                    .lineLimit(1)
                Text(subtitle)
                    .font(.system(size: 10.5))
                    .foregroundColor(isConnected ? palette.statusOk : palette.inkMuted)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
        }
        .buttonStyle(.plain)
    }

    /// 高密度 2:3 电影海报卡片（1:1 复刻 Android：左上年份角标 + 底部更新状态角标 + 单行清爽片名）
    private func videoGridCard(_ item: VideoItem) -> some View {
        Button { selectedVideo = item } label: {
            VStack(alignment: .leading, spacing: 5) {
                ZStack {
                    ArchiveCoverView(
                        urlString: item.posterUrl,
                        referer: nil,
                        title: item.title,
                        code: item.catalogCode,
                        badge: "VD",
                        palette: palette,
                        aspectRatio: 2.0 / 3.0,
                        cornerRadius: 9
                    )

                    VStack {
                        HStack {
                            if !item.year.isEmpty && item.year != "0" {
                                Text(item.year)
                                    .font(.system(size: 9, weight: .semibold, design: .monospaced))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 2)
                                    .background(Color.black.opacity(0.60))
                                    .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                            }
                            Spacer()
                        }
                        Spacer()
                        if !item.status.isEmpty {
                            HStack {
                                Spacer()
                                Text(item.status)
                                    .font(.system(size: 9.5, weight: .medium))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 2)
                                    .background(Color.black.opacity(0.68))
                                    .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                            }
                        }
                    }
                    .padding(5)
                }

                Text(item.title)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .lineLimit(1)
            }
        }
        .buttonStyle(.plain)
    }

    // MARK: - 独立直播标签页（对齐 Android 直播源与 group-title 分组切换）

    private var liveTabView: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                if vm.liveVideoSources.isEmpty {
                    ArchiveEmptyCard(
                        icon: "antenna.radiowaves.left.and.right",
                        title: "尚未导入直播源",
                        subtitle: "导入饭太硬、双龙或 M3U 直播链接后，虎牙一起看、斗鱼电影、B站直播与央卫电视直播会自动归集在这里。",
                        actionTitle: "一键导入配置",
                        palette: palette
                    ) { showImportSheet = true }
                    .padding(16)
                } else {
                    // 直播源快速切换横排
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(vm.liveVideoSources) { src in
                                ArchiveChip(
                                    title: src.name,
                                    selected: src.id == vm.activeLiveSourceId,
                                    palette: palette
                                ) {
                                    vm.selectLiveSource(src)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    // M3U group-title 分组胶囊条（如 热门电影 / 星爷 / 央视 / 卫视）
                    if !vm.liveCategories.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 7) {
                                ArchiveChip(
                                    title: "推荐频道",
                                    selected: vm.activeLiveCategoryId.isEmpty,
                                    palette: palette
                                ) { vm.selectLiveCategory("") }
                                ForEach(vm.liveCategories) { cat in
                                    ArchiveChip(
                                        title: cat.name,
                                        selected: vm.activeLiveCategoryId == cat.id,
                                        palette: palette
                                    ) { vm.selectLiveCategory(cat.id) }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    if vm.isLoadingLive && vm.liveFeed.isEmpty {
                        VStack(spacing: 10) {
                            ProgressView().tint(palette.inkPrimary)
                            Text("正在加载直播频道列表...")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 60)
                    } else if let err = vm.liveError, vm.liveFeed.isEmpty {
                        ArchiveEmptyCard(
                            icon: "exclamationmark.triangle",
                            title: "当前直播源未能加载",
                            subtitle: err,
                            actionTitle: "重试",
                            palette: palette
                        ) { vm.loadLiveFeed() }
                        .padding(.horizontal, 16)
                    } else {
                        let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]
                        LazyVGrid(columns: cols, spacing: 10) {
                            ForEach(vm.liveFeed) { ch in
                                Button { selectedVideo = ch } label: {
                                    HStack(spacing: 10) {
                                        ArchiveCoverView(
                                            urlString: ch.posterUrl,
                                            referer: nil,
                                            title: ch.title,
                                            code: "LIVE",
                                            badge: "TV",
                                            palette: palette,
                                            aspectRatio: 1.0,
                                            cornerRadius: 8
                                        )
                                        .frame(width: 44)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(ch.title)
                                                .font(.system(size: 13.5, weight: .semibold))
                                                .foregroundColor(palette.inkPrimary)
                                                .lineLimit(1)
                                            Text(ch.status)
                                                .font(.system(size: 11))
                                                .foregroundColor(palette.inkMuted)
                                                .lineLimit(1)
                                        }
                                        Spacer(minLength: 0)
                                    }
                                    .padding(10)
                                    .background(palette.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
                Color.clear.frame(height: 92)
            }
            .padding(.top, 4)
        }
        .refreshable { vm.loadLiveFeed() }
    }

    private var watchlistTabView: some View {
        ScrollView {
            if vm.videoWatchlist.isEmpty {
                ArchiveEmptyCard(
                    icon: "bookmark",
                    title: "追番列表为空",
                    subtitle: "在影视详情页点击「追番」后，将自动保存在这里方便随时续播。",
                    actionTitle: nil,
                    palette: palette
                )
                .padding(16)
            } else {
                let cols = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]
                LazyVGrid(columns: cols, spacing: 16) {
                    ForEach(vm.videoWatchlist) { item in videoGridCard(item) }
                }
                .padding(16)
                .padding(.bottom, 84)
            }
        }
    }

    private var localVideoTabView: some View {
        VStack(spacing: 12) {
            Button { showLocalVideoImporter = true } label: {
                HStack(spacing: 8) {
                    Image(systemName: "plus.circle.fill")
                    Text("从「文件」App 导入本地视频（MP4 / MOV）")
                        .font(.system(size: 13.5, weight: .semibold))
                }
                .foregroundColor(palette.primaryButtonFg)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .background(palette.primaryButtonBg)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .padding(.horizontal, 16)

            if vm.localVideos.isEmpty {
                ArchiveEmptyCard(
                    icon: "folder.badge.plus",
                    title: "尚无本地放映文件",
                    subtitle: "支持导入本地 MP4 / MOV 视频，由 iOS 原生硬件解码配合手势播放器流畅放映。",
                    actionTitle: nil,
                    palette: palette
                )
                .padding(.horizontal, 16)
                Spacer()
            } else {
                List {
                    ForEach(vm.localVideos) { item in
                        Button { selectedVideo = item } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "play.rectangle.fill")
                                    .font(.system(size: 24))
                                    .foregroundColor(palette.inkPrimary)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(item.title)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                    Text("\(item.status) · 本地放映")
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.inkMuted)
                                }
                                Spacer()
                            }
                            .padding(.vertical, 4)
                        }
                        .swipeActions(edge: .trailing) {
                            Button(role: .destructive) { vm.deleteLocalVideo(item) } label: {
                                Label("删除", systemImage: "trash")
                            }
                        }
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
    }

    private var sitePickerSheet: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack(spacing: 7) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 13.5))
                        .foregroundColor(palette.inkMuted)
                    TextField("搜索影视 / 直播站点名称或类型", text: $sitePickerQuery)
                        .font(.system(size: 14))
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                    if !sitePickerQuery.isEmpty {
                        Button { sitePickerQuery = "" } label: {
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
                .padding(.bottom, 8)

                Picker("", selection: $sitePickerKindFilter) {
                    Text("全部 (\(vm.videoSources.count))").tag(0)
                    Text("点播 (\(vm.vodVideoSources.count))").tag(1)
                    Text("直播 (\(vm.liveVideoSources.count))").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.bottom, 6)

                List {
                    ForEach(filteredSitePickerSources) { src in
                        Button {
                            if src.kind.isLive {
                                vm.selectLiveSource(src)
                                activeTab = 1
                            } else {
                                vm.selectVideoSource(src)
                                activeTab = 0
                            }
                            showSitePicker = false
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    HStack(spacing: 6) {
                                        Text(src.name)
                                            .font(.system(size: 15, weight: .medium))
                                            .foregroundColor(palette.inkPrimary)
                                        Text(src.kind.badgeLabel)
                                            .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                                            .foregroundColor(palette.inkSecondary)
                                            .padding(.horizontal, 5)
                                            .padding(.vertical, 1.5)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(Capsule())
                                    }
                                    Text(src.notes)
                                        .font(.system(size: 11.5))
                                        .foregroundColor(palette.inkMuted)
                                }
                                Spacer()
                                if src.id == vm.activeVideoSourceId || src.id == vm.activeLiveSourceId {
                                    Image(systemName: "checkmark")
                                        .foregroundColor(palette.statusOk)
                                }
                            }
                        }
                        .swipeActions(edge: .trailing) {
                            Button(role: .destructive) { vm.deleteVideoSource(src.id) } label: {
                                Label("删除", systemImage: "trash")
                            }
                        }
                    }
                }
                .listStyle(.plain)
            }
            .navigationTitle("影视与直播源 (\(vm.videoSources.count))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarLeading) {
                    Button("导入") {
                        showSitePicker = false
                        showImportSheet = true
                    }
                    if !vm.videoSources.isEmpty {
                        Button("清空", role: .destructive) {
                            vm.clearAllVideoSources()
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { showSitePicker = false }
                }
            }
        }
    }

    private var importVideoSheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("粘贴影视配置链接或完整 JSON / M3U 内容")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(palette.inkPrimary)
                    Spacer()
                    Button {
                        if let paste = UIPasteboard.general.string, !paste.isEmpty {
                            importInput = paste
                        }
                    } label: {
                        Label("粘贴剪贴板", systemImage: "doc.on.clipboard")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(palette.surfaceSubtle)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
                Text("原生支持双龙、饭太硬多仓与单仓加密链接、金牌/文采秒播、AppGet/AppQi 蓝光、巴士动漫、苹果 CMS JSON/XML、T4、XBPQ 规则站及 M3U 直播单。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.inkMuted)

                TextEditor(text: $importInput)
                    .font(.system(size: 13, design: .monospaced))
                    .frame(height: 150)
                    .padding(8)
                    .background(palette.surfaceSubtle)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                Button {
                    guard !importInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
                    isImporting = true
                    Task {
                        await vm.importVideoConfig(urlOrText: importInput)
                        isImporting = false
                        importInput = ""
                        showImportSheet = false
                    }
                } label: {
                    HStack {
                        if isImporting { ProgressView().tint(palette.primaryButtonFg) }
                        Text(isImporting ? "正在解析导入..." : "立即解析导入")
                            .font(.system(size: 15, weight: .semibold))
                    }
                    .foregroundColor(palette.primaryButtonFg)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .disabled(isImporting)

                Spacer()
            }
            .padding(16)
            .navigationTitle("导入影视片源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("取消") { showImportSheet = false }
                }
            }
        }
    }

    static func formatTime(_ sec: Double) -> String {
        guard sec.isFinite && sec >= 0 else { return "00:00" }
        let total = Int(sec)
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%02d:%02d", m, s)
    }
}

// MARK: - 旗舰播放器核心控制器（支持防盗链 Header、断点续播、倍速、全屏手势、AirPlay）

enum VideoAspectPreset: String, CaseIterable {
    case fit = "自适应"
    case fill = "铺满"
    case stretch = "拉伸"

    var gravity: AVLayerVideoGravity {
        switch self {
        case .fit: return .resizeAspect
        case .fill: return .resizeAspectFill
        case .stretch: return .resize
        }
    }

    var next: VideoAspectPreset {
        switch self {
        case .fit: return .fill
        case .fill: return .stretch
        case .stretch: return .fit
        }
    }
}

@MainActor
final class FlagshipPlayerController: ObservableObject {
    @Published var player = AVPlayer()
    @Published var isPlaying: Bool = false
    @Published var isBuffering: Bool = true
    @Published var currentTime: Double = 0
    @Published var duration: Double = 0
    @Published var playbackSpeed: Float = 1.0
    @Published var aspectPreset: VideoAspectPreset = .fit
    @Published var errorMessage: String? = nil

    private var timeObserver: Any?
    private var statusObservation: NSKeyValueObservation?
    private var bufferObservation: NSKeyValueObservation?
    private var onProgressTick: ((Double) -> Void)?
    private var lastSavedTick: Double = 0

    init() {
        configureAudioSession()
    }

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .moviePlayback, options: [])
        try? session.setActive(true)
    }

    func load(stream: PlayableStream, resumeAt seconds: Double = 0, onProgress: @escaping (Double) -> Void) {
        cleanupObservers()
        errorMessage = nil
        isBuffering = true
        currentTime = seconds
        duration = 0
        lastSavedTick = seconds
        self.onProgressTick = onProgress

        var assetOptions: [String: Any] = [:]
        if !stream.headers.isEmpty {
            assetOptions["AVURLAssetHTTPHeaderFieldsKey"] = stream.headers
        }
        let asset = AVURLAsset(url: stream.url, options: assetOptions)
        let item = AVPlayerItem(asset: asset)
        player.replaceCurrentItem(with: item)

        statusObservation = item.observe(\.status, options: [.new]) { [weak self] observed, _ in
            Task { @MainActor in
                guard let self else { return }
                switch observed.status {
                case .readyToPlay:
                    self.isBuffering = false
                    let dur = observed.duration.seconds
                    if dur.isFinite && dur > 0 { self.duration = dur }
                    if seconds > 5 && (self.duration == 0 || seconds < self.duration - 10) {
                        self.player.seek(to: CMTime(seconds: seconds, preferredTimescale: 600))
                    }
                    self.player.play()
                    self.player.rate = self.playbackSpeed
                    self.isPlaying = true
                case .failed:
                    self.isBuffering = false
                    self.isPlaying = false
                    self.errorMessage = observed.error?.localizedDescription ?? "视频流加载失败，可尝试切换线路或网页嗅探"
                default:
                    break
                }
            }
        }

        bufferObservation = item.observe(\.isPlaybackLikelyToKeepUp, options: [.new]) { [weak self] observed, _ in
            Task { @MainActor in
                self?.isBuffering = !observed.isPlaybackLikelyToKeepUp
            }
        }

        let interval = CMTime(seconds: 0.5, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] cm in
            Task { @MainActor in
                guard let self else { return }
                let sec = cm.seconds
                if sec.isFinite && sec >= 0 {
                    self.currentTime = sec
                    if abs(sec - self.lastSavedTick) >= 5.0 {
                        self.lastSavedTick = sec
                        self.onProgressTick?(sec)
                    }
                }
                if let dur = self.player.currentItem?.duration.seconds, dur.isFinite && dur > 0 {
                    self.duration = dur
                }
                self.isPlaying = self.player.timeControlStatus == .playing
            }
        }
    }

    func togglePlayPause() {
        if isPlaying {
            player.pause()
            isPlaying = false
        } else {
            player.play()
            player.rate = playbackSpeed
            isPlaying = true
        }
    }

    func seek(to seconds: Double) {
        let clamped = max(0, duration > 0 ? min(duration, seconds) : seconds)
        player.seek(to: CMTime(seconds: clamped, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
        currentTime = clamped
    }

    func setSpeed(_ speed: Float) {
        playbackSpeed = speed
        if isPlaying { player.rate = speed }
    }

    func setTemporaryBoost(_ boosting: Bool) {
        guard isPlaying else { return }
        player.rate = boosting ? max(2.0, playbackSpeed * 2.0) : playbackSpeed
    }

    func stop() {
        onProgressTick?(currentTime)
        player.pause()
        isPlaying = false
        cleanupObservers()
    }

    private func cleanupObservers() {
        if let obs = timeObserver {
            player.removeTimeObserver(obs)
            timeObserver = nil
        }
        statusObservation?.invalidate()
        statusObservation = nil
        bufferObservation?.invalidate()
        bufferObservation = nil
    }
}

private struct PlayerSurfaceView: UIViewRepresentable {
    let player: AVPlayer
    let gravity: AVLayerVideoGravity

    func makeUIView(context: Context) -> PlayerLayerContainer {
        let view = PlayerLayerContainer()
        view.backgroundColor = .black
        view.playerLayer.player = player
        view.playerLayer.videoGravity = gravity
        return view
    }

    func updateUIView(_ uiView: PlayerLayerContainer, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
        uiView.playerLayer.videoGravity = gravity
    }

    final class PlayerLayerContainer: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}

private struct AirPlayButtonView: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let v = AVRoutePickerView()
        v.tintColor = .white
        v.activeTintColor = .systemYellow
        v.prioritizesVideoDevices = true
        return v
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

// MARK: - 影视详情、手势播放器与全屏沉浸播放

struct VideoDetailAndPlayerView: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let item: VideoItem
    var onQuickSearchTitle: ((String) -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    @StateObject private var ctrl = FlagshipPlayerController()
    @State private var detailItem: VideoItem
    @State private var episodes: [VideoEpisode] = []
    @State private var activeEpisodeIdx: Int = 0
    @State private var activeGroup: String = ""
    @State private var isLoadingDetail = true
    @State private var detailError: String? = nil

    // 播放器控制浮层与手势状态
    @State private var showControls = true
    @State private var isFullscreen = false
    @State private var isLocked = false
    @State private var isLongPressBoosting = false
    @State private var gestureHint: String? = nil
    @State private var dragStartTime: Double = 0
    @State private var dragStartBrightness: CGFloat = 0.5
    @State private var dragStartVolume: Float = 0.8
    @State private var dragMode: Int = 0 // 0=none, 1=seek, 2=brightness, 3=volume
    @State private var showFullscreenEpisodeDrawer = false

    init(item: VideoItem, onQuickSearchTitle: ((String) -> Void)? = nil) {
        self.item = item
        self.onQuickSearchTitle = onQuickSearchTitle
        self._detailItem = State(initialValue: item)
    }

    private var palette: ArchivePalette { vm.palette }

    private var episodeGroups: [String] {
        var seen = Set<String>()
        var out: [String] = []
        for ep in episodes where seen.insert(ep.group).inserted { out.append(ep.group) }
        return out
    }

    private var currentGroupEpisodes: [VideoEpisode] {
        activeGroup.isEmpty ? episodes : episodes.filter { $0.group == activeGroup }
    }

    private var activeEpisode: VideoEpisode? {
        episodes.first(where: { $0.index == activeEpisodeIdx })
    }

    var body: some View {
        ZStack {
            if isFullscreen {
                fullscreenPlayerContainer
                    .ignoresSafeArea()
                    .statusBarHidden(true)
            } else {
                portraitDetailAndPlayer
            }
        }
        .onAppear { loadEpisodesAndAutoPlay() }
        .onDisappear { ctrl.stop() }
    }

    // MARK: - 竖屏详情 + 内嵌旗舰播放器

    private var portraitDetailAndPlayer: some View {
        VStack(spacing: 0) {
            // 16:9 旗舰手势播放窗口
            flagshipPlayerStage(fullscreen: false)
                .aspectRatio(16.0 / 9.0, contentMode: .fit)
                .background(Color.black)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    // 快捷操作胶囊栏
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            Button {
                                vm.toggleVideoWatchlist(detailItem)
                            } label: {
                                let inList = vm.videoWatchlist.contains { $0.id == detailItem.id }
                                Label(inList ? "已追番" : "加入追番", systemImage: inList ? "checkmark" : "bookmark")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(inList ? palette.primaryButtonFg : palette.inkPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6.5)
                                    .background(inList ? palette.primaryButtonBg : palette.surface)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                            }

                            Menu {
                                ForEach([Float(0.75), 1.0, 1.25, 1.5, 2.0, 3.0], id: \.self) { spd in
                                    Button("\(String(format: "%.2gx", spd))") { ctrl.setSpeed(spd) }
                                }
                            } label: {
                                Label(String(format: "%.2gx 倍速", ctrl.playbackSpeed), systemImage: "speedometer")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6.5)
                                    .background(palette.surface)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                            }

                            Button {
                                ctrl.aspectPreset = ctrl.aspectPreset.next
                            } label: {
                                Label("画面:\(ctrl.aspectPreset.rawValue)", systemImage: "aspectratio")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .foregroundColor(palette.inkPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6.5)
                                    .background(palette.surface)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                            }

                            if let ep = activeEpisode {
                                Button {
                                    forceSniffAndReplay(ep)
                                } label: {
                                    Label("嗅探重试", systemImage: "antenna.radiowaves.left.and.right")
                                        .font(.system(size: 12.5, weight: .medium))
                                        .foregroundColor(palette.inkPrimary)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6.5)
                                        .background(palette.surface)
                                        .clipShape(Capsule())
                                        .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    // 影片标题与简介
                    VStack(alignment: .leading, spacing: 6) {
                        Text(detailItem.title)
                            .font(.system(size: 19, weight: .bold))
                            .foregroundColor(palette.inkPrimary)
                        Text("\(detailItem.sourceName) · \(detailItem.status)\(detailItem.year.isEmpty ? "" : " · \(detailItem.year)")")
                            .font(.system(size: 12.5))
                            .foregroundColor(palette.inkMuted)
                        if !detailItem.description.isEmpty {
                            Text(detailItem.description)
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkSecondary)
                                .lineSpacing(4)
                        }
                    }
                    .padding(.horizontal, 16)

                    // 线路切换
                    if episodeGroups.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(episodeGroups, id: \.self) { g in
                                    ArchiveChip(title: g, selected: activeGroup == g, palette: palette) {
                                        activeGroup = g
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    // 选集列表
                    if isLoadingDetail {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("正在解析剧集与播放线路...")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                        }
                        .padding(.horizontal, 16)
                    } else if let err = detailError, currentGroupEpisodes.isEmpty {
                        ArchiveEmptyCard(
                            icon: onQuickSearchTitle != nil ? "magnifyingglass.circle" : "exclamationmark.triangle",
                            title: vm.videoSources.first(where: { $0.id == detailItem.sourceId })?.kind == .doubanHot ? "豆瓣热播推荐片单" : "剧集解析未成功",
                            subtitle: vm.videoSources.first(where: { $0.id == detailItem.sourceId })?.kind == .doubanHot
                                ? "点击下方按钮直接在所有已装影视与 B站站点中搜索《\(detailItem.title)》立即放映。"
                                : err,
                            actionTitle: onQuickSearchTitle != nil ? "全网搜片播放" : "重试",
                            palette: palette
                        ) {
                            if let quick = onQuickSearchTitle {
                                ctrl.stop()
                                quick(detailItem.title)
                            } else {
                                loadEpisodesAndAutoPlay()
                            }
                        }
                        .padding(.horizontal, 16)
                    } else if !currentGroupEpisodes.isEmpty {
                        HStack {
                            Text("选集（共 \(currentGroupEpisodes.count) 集）")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                            Spacer()
                            if let active = activeEpisode {
                                Text("正在放映：\(active.name)")
                                    .font(.system(size: 11.5))
                                    .foregroundColor(palette.inkMuted)
                            }
                        }
                        .padding(.horizontal, 16)

                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 78), spacing: 8)], spacing: 8) {
                            ForEach(currentGroupEpisodes) { ep in
                                let isCurrent = ep.index == activeEpisodeIdx
                                Button { playEpisode(ep, resumeSec: 0) } label: {
                                    Text(ep.name)
                                        .font(.system(size: 12.5, weight: isCurrent ? .semibold : .medium))
                                        .foregroundColor(isCurrent ? palette.primaryButtonFg : palette.inkPrimary)
                                        .lineLimit(1)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 9)
                                        .padding(.horizontal, 6)
                                        .background(isCurrent ? palette.primaryButtonBg : palette.surface)
                                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
                .padding(.vertical, 14)
            }
            .background(palette.background.ignoresSafeArea())
        }
    }

    // MARK: - 全屏沉浸播放器

    private var fullscreenPlayerContainer: some View {
        ZStack(alignment: .trailing) {
            flagshipPlayerStage(fullscreen: true)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.black)

            if showFullscreenEpisodeDrawer {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("选集 (\(currentGroupEpisodes.count))")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(.white)
                        Spacer()
                        Button {
                            withAnimation { showFullscreenEpisodeDrawer = false }
                        } label: {
                            Image(systemName: "xmark").foregroundColor(.white)
                        }
                    }
                    ScrollView {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 72), spacing: 8)], spacing: 8) {
                            ForEach(currentGroupEpisodes) { ep in
                                Button {
                                    playEpisode(ep, resumeSec: 0)
                                    withAnimation { showFullscreenEpisodeDrawer = false }
                                } label: {
                                    Text(ep.name)
                                        .font(.system(size: 12, weight: ep.index == activeEpisodeIdx ? .bold : .regular))
                                        .foregroundColor(ep.index == activeEpisodeIdx ? .black : .white)
                                        .lineLimit(1)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(ep.index == activeEpisodeIdx ? Color.white : Color.white.opacity(0.14))
                                        .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                                }
                            }
                        }
                    }
                }
                .padding(16)
                .frame(width: 260)
                .frame(maxHeight: .infinity)
                .background(Color.black.opacity(0.84))
                .transition(.move(edge: .trailing))
            }
        }
    }

    // MARK: - 通用旗舰手势播放舞台（竖屏/全屏共用）

    private func flagshipPlayerStage(fullscreen: Bool) -> some View {
        GeometryReader { geo in
            ZStack {
                PlayerSurfaceView(player: ctrl.player, gravity: ctrl.aspectPreset.gravity)

                // 手势感应层（单击显隐、双击播停、长按2x倍速、左亮度/右音量/横滑快进）
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture(count: 2) {
                        guard !isLocked else { return }
                        ctrl.togglePlayPause()
                        flashHint(ctrl.isPlaying ? "继续播放" : "已暂停")
                    }
                    .onTapGesture(count: 1) {
                        withAnimation(.easeInOut(duration: 0.2)) { showControls.toggle() }
                    }
                    .onLongPressGesture(minimumDuration: 0.4, pressing: { pressing in
                        guard !isLocked else { return }
                        isLongPressBoosting = pressing
                        ctrl.setTemporaryBoost(pressing)
                    }, perform: {})
                    .gesture(
                        DragGesture(minimumDistance: 12)
                            .onChanged { val in
                                guard !isLocked else { return }
                                if dragMode == 0 {
                                    if abs(val.translation.width) > abs(val.translation.height) {
                                        dragMode = 1
                                        dragStartTime = ctrl.currentTime
                                    } else if val.startLocation.x < geo.size.width * 0.5 {
                                        dragMode = 2
                                        dragStartBrightness = UIScreen.main.brightness
                                    } else {
                                        dragMode = 3
                                        dragStartVolume = ctrl.player.volume
                                    }
                                }
                                if dragMode == 1 {
                                    let delta = Double(val.translation.width / max(1, geo.size.width)) * 120.0
                                    let target = max(0, ctrl.duration > 0 ? min(ctrl.duration, dragStartTime + delta) : dragStartTime + delta)
                                    gestureHint = "\(VideoCinemaView.formatTime(target)) / \(VideoCinemaView.formatTime(ctrl.duration))"
                                } else if dragMode == 2 {
                                    let delta = -val.translation.height / max(1, geo.size.height)
                                    let b = min(1.0, max(0.05, dragStartBrightness + delta))
                                    UIScreen.main.brightness = b
                                    gestureHint = "亮度 \(Int(b * 100))%"
                                } else if dragMode == 3 {
                                    let delta = Float(-val.translation.height / max(1, geo.size.height))
                                    let v = min(1.0, max(0.0, dragStartVolume + delta))
                                    ctrl.player.volume = v
                                    gestureHint = "音量 \(Int(v * 100))%"
                                }
                            }
                            .onEnded { val in
                                if dragMode == 1 {
                                    let delta = Double(val.translation.width / max(1, geo.size.width)) * 120.0
                                    ctrl.seek(to: dragStartTime + delta)
                                }
                                dragMode = 0
                                gestureHint = nil
                            }
                    )

                // 长按倍速顶部胶囊
                if isLongPressBoosting {
                    VStack {
                        Label(String(format: "%.1fx 快进播放中", max(2.0, ctrl.playbackSpeed * 2.0)), systemImage: "forward.fill")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Color.black.opacity(0.72))
                            .clipShape(Capsule())
                            .padding(.top, fullscreen ? 28 : 14)
                        Spacer()
                    }
                }

                // 中央手势提示 / 缓冲 / 报错浮层
                if let hint = gestureHint {
                    Text(hint)
                        .font(.system(size: 15, weight: .semibold, design: .monospaced))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(Color.black.opacity(0.76))
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                } else if let err = ctrl.errorMessage {
                    VStack(spacing: 10) {
                        Text(err)
                            .font(.system(size: 12.5))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 20)
                        HStack(spacing: 10) {
                            if let ep = activeEpisode {
                                Button("网页嗅探重试") { forceSniffAndReplay(ep) }
                                    .font(.system(size: 12.5, weight: .semibold))
                                    .foregroundColor(.black)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Color.white)
                                    .clipShape(Capsule())
                            }
                            if episodeGroups.count > 1 {
                                Button("切换线路") { switchToNextGroup() }
                                    .font(.system(size: 12.5, weight: .semibold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Color.white.opacity(0.22))
                                    .clipShape(Capsule())
                            }
                        }
                    }
                } else if ctrl.isBuffering {
                    ProgressView().tint(.white).scaleEffect(1.1)
                }

                // 控制面板浮层
                if showControls {
                    VStack {
                        // 顶栏
                        HStack(spacing: 12) {
                            Button {
                                if fullscreen {
                                    isFullscreen = false
                                } else {
                                    ctrl.stop()
                                    dismiss()
                                }
                            } label: {
                                Image(systemName: "chevron.backward")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundColor(.white)
                                    .frame(width: 34, height: 34)
                            }

                            VStack(alignment: .leading, spacing: 1) {
                                Text(detailItem.title)
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                                if let ep = activeEpisode {
                                    Text(ep.name)
                                        .font(.system(size: 11))
                                        .foregroundColor(.white.opacity(0.75))
                                        .lineLimit(1)
                                }
                            }
                            Spacer()

                            if !isLocked {
                                AirPlayButtonView().frame(width: 28, height: 28)
                                Button {
                                    ctrl.aspectPreset = ctrl.aspectPreset.next
                                    flashHint("画面：\(ctrl.aspectPreset.rawValue)")
                                } label: {
                                    Text(ctrl.aspectPreset.rawValue)
                                        .font(.system(size: 11.5, weight: .medium))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 4)
                                        .background(Color.white.opacity(0.18))
                                        .clipShape(Capsule())
                                }
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.top, fullscreen ? 20 : 8)
                        .padding(.bottom, 12)
                        .background(
                            LinearGradient(colors: [Color.black.opacity(0.72), .clear], startPoint: .top, endPoint: .bottom)
                        )

                        Spacer()

                        // 锁屏按钮（全屏下在左侧）
                        if fullscreen {
                            HStack {
                                Button {
                                    isLocked.toggle()
                                    flashHint(isLocked ? "已锁定屏幕手势" : "已解锁屏幕手势")
                                } label: {
                                    Image(systemName: isLocked ? "lock.fill" : "lock.open")
                                        .font(.system(size: 14))
                                        .foregroundColor(.white)
                                        .frame(width: 36, height: 36)
                                        .background(Color.black.opacity(0.55))
                                        .clipShape(Circle())
                                }
                                .padding(.leading, 16)
                                Spacer()
                            }
                        }

                        Spacer()

                        // 底栏控制条
                        if !isLocked {
                            VStack(spacing: 6) {
                                HStack(spacing: 8) {
                                    Text(VideoCinemaView.formatTime(ctrl.currentTime))
                                        .font(.system(size: 11, design: .monospaced))
                                        .foregroundColor(.white)
                                    Slider(
                                        value: Binding(
                                            get: { ctrl.currentTime },
                                            set: { ctrl.seek(to: $0) }
                                        ),
                                        in: 0...max(1.0, ctrl.duration)
                                    )
                                    .tint(.white)
                                    Text(VideoCinemaView.formatTime(ctrl.duration))
                                        .font(.system(size: 11, design: .monospaced))
                                        .foregroundColor(.white.opacity(0.8))
                                }

                                HStack(spacing: 14) {
                                    Button { ctrl.togglePlayPause() } label: {
                                        Image(systemName: ctrl.isPlaying ? "pause.fill" : "play.fill")
                                            .font(.system(size: 16))
                                            .foregroundColor(.white)
                                    }

                                    if hasNextEpisode {
                                        Button { playNextEpisode() } label: {
                                            Image(systemName: "forward.end.fill")
                                                .font(.system(size: 15))
                                                .foregroundColor(.white)
                                        }
                                    }

                                    Spacer()

                                    Menu {
                                        ForEach([Float(0.75), 1.0, 1.25, 1.5, 2.0, 3.0], id: \.self) { spd in
                                            Button("\(String(format: "%.2gx", spd))") { ctrl.setSpeed(spd) }
                                        }
                                    } label: {
                                        Text(String(format: "%.2gx", ctrl.playbackSpeed))
                                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                                            .foregroundColor(.white)
                                    }

                                    if fullscreen && !currentGroupEpisodes.isEmpty {
                                        Button {
                                            withAnimation { showFullscreenEpisodeDrawer.toggle() }
                                        } label: {
                                            Text("选集")
                                                .font(.system(size: 12.5, weight: .semibold))
                                                .foregroundColor(.white)
                                        }
                                    }

                                    Button {
                                        withAnimation(.easeInOut(duration: 0.2)) { isFullscreen.toggle() }
                                    } label: {
                                        Image(systemName: fullscreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                                            .font(.system(size: 14.5, weight: .semibold))
                                            .foregroundColor(.white)
                                    }
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.bottom, fullscreen ? 22 : 10)
                            .padding(.top, 14)
                            .background(
                                LinearGradient(colors: [.clear, Color.black.opacity(0.76)], startPoint: .top, endPoint: .bottom)
                            )
                        }
                    }
                }
            }
        }
    }

    // MARK: - 剧集解析与播放逻辑

    private var hasNextEpisode: Bool {
        guard let pos = currentGroupEpisodes.firstIndex(where: { $0.index == activeEpisodeIdx }) else { return false }
        return pos + 1 < currentGroupEpisodes.count
    }

    private func playNextEpisode() {
        guard let pos = currentGroupEpisodes.firstIndex(where: { $0.index == activeEpisodeIdx }),
              pos + 1 < currentGroupEpisodes.count else { return }
        playEpisode(currentGroupEpisodes[pos + 1], resumeSec: 0)
    }

    private func switchToNextGroup() {
        guard let idx = episodeGroups.firstIndex(of: activeGroup), episodeGroups.count > 1 else { return }
        let nextGroup = episodeGroups[(idx + 1) % episodeGroups.count]
        activeGroup = nextGroup
        if let first = episodes.first(where: { $0.group == nextGroup }) {
            playEpisode(first, resumeSec: ctrl.currentTime)
        }
    }

    private func flashHint(_ text: String) {
        gestureHint = text
        Task {
            try? await Task.sleep(nanoseconds: 900_000_000)
            if gestureHint == text { gestureHint = nil }
        }
    }

    private func loadEpisodesAndAutoPlay() {
        isLoadingDetail = true
        detailError = nil

        if item.isLocal, let path = item.localFilePath {
            let localUrl = URL(fileURLWithPath: path)
            let ep = VideoEpisode(index: 0, name: "本地正片", url: localUrl.absoluteString, group: "本地", directStreamUrl: localUrl.absoluteString)
            episodes = [ep]
            activeGroup = "本地"
            isLoadingDetail = false
            playStream(PlayableStream(url: localUrl, headers: [:]), episode: ep, resumeSec: item.lastPositionSec)
            return
        }

        guard let source = vm.videoSources.first(where: { $0.id == item.sourceId }) else {
            isLoadingDetail = false
            detailError = "未找到对应影视站点"
            return
        }

        Task {
            do {
                let (updated, eps) = try await vm.videoEngine.fetchDetail(item: item, source: source)
                await MainActor.run {
                    self.detailItem = updated
                    self.episodes = eps
                    self.isLoadingDetail = false
                }
                let savedHist = vm.videoHistory.first(where: { $0.id == item.id })
                let targetEp = eps.first(where: { $0.index == (savedHist?.lastEpisodeIndex ?? item.lastEpisodeIndex) }) ?? eps.first
                if let ep = targetEp {
                    await MainActor.run { self.activeGroup = ep.group }
                    playEpisode(ep, resumeSec: savedHist?.lastPositionSec ?? 0)
                } else {
                    await MainActor.run { self.detailError = "未解析出可播放剧集" }
                }
            } catch {
                await MainActor.run {
                    self.isLoadingDetail = false
                    self.detailError = error.localizedDescription
                }
            }
        }
    }

    private func playEpisode(_ ep: VideoEpisode, resumeSec: Double) {
        activeEpisodeIdx = ep.index
        ctrl.isBuffering = true
        ctrl.errorMessage = nil

        if detailItem.isLocal, let path = detailItem.localFilePath {
            playStream(PlayableStream(url: URL(fileURLWithPath: path), headers: [:]), episode: ep, resumeSec: resumeSec)
            return
        }
        guard let source = vm.videoSources.first(where: { $0.id == detailItem.sourceId }) else { return }

        Task {
            if let stream = try? await vm.videoEngine.resolvePlayableStream(episode: ep, source: source) {
                await MainActor.run {
                    playStream(stream, episode: ep, resumeSec: resumeSec)
                }
            } else {
                await MainActor.run {
                    ctrl.isBuffering = false
                    ctrl.errorMessage = "未能解析播放流，请尝试「嗅探重试」或切换线路"
                }
            }
        }
    }

    private func forceSniffAndReplay(_ ep: VideoEpisode) {
        ctrl.isBuffering = true
        ctrl.errorMessage = nil
        Task {
            if let sniffed = await HeadlessWebFetcher.shared.sniffVideoStream(pageUrl: ep.url, timeoutSeconds: 12.0),
               let u = URL(string: BookSourceEngine.normalizeUrl(sniffed.streamUrl)) {
                await MainActor.run {
                    playStream(PlayableStream(url: u, headers: sniffed.headers), episode: ep, resumeSec: ctrl.currentTime)
                }
            } else {
                await MainActor.run {
                    ctrl.isBuffering = false
                    ctrl.errorMessage = "嗅探未命中直链，请切换其他线路"
                }
            }
        }
    }

    private func playStream(_ stream: PlayableStream, episode: VideoEpisode, resumeSec: Double) {
        ctrl.load(stream: stream, resumeAt: resumeSec) { pos in
            vm.recordVideoHistory(detailItem, episodeIndex: episode.index, episodeTitle: episode.name, positionSec: pos)
        }
        vm.recordVideoHistory(detailItem, episodeIndex: episode.index, episodeTitle: episode.name, positionSec: resumeSec)
    }
}
