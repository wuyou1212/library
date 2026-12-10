import SwiftUI
import UIKit
import UniformTypeIdentifiers

// MARK: - 网盘登录与凭证配置弹窗（支持官方原生二维码扫码 + 桌面版网页登录 + 手动粘贴 Cookie/Token + 在线实测）

struct CloudDriveLoginSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let provider: CloudDriveProvider
    @Environment(\.dismiss) private var dismiss

    @State private var qrSession: CloudDriveService.QrLoginSession? = nil
    @State private var qrImage: UIImage? = nil
    @State private var qrStatusText: String = ""
    @State private var isLoadingQr: Bool = false
    @State private var qrPollTask: Task<Void, Never>? = nil

    @State private var manualInput: String = ""
    @State private var verifyResultText: String? = nil
    @State private var verifySuccess: Bool = false
    @State private var isVerifying: Bool = false

    private var palette: ArchivePalette { vm.palette }
    private var isConnected: Bool { vm.isCloudDriveLoggedIn(provider) }
    private var record: CloudDriveCredentialRecord { vm.cloudCredential(for: provider) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    statusHeaderCard

                    if provider.supportsQrLogin {
                        qrLoginSection
                    }

                    desktopWebLoginSection
                    manualCredentialSection
                    accountActionsSection
                }
                .padding(16)
            }
            .background(palette.background.ignoresSafeArea())
            .navigationTitle("\(provider.displayName)配置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") {
                        qrPollTask?.cancel()
                        dismiss()
                    }
                }
            }
            .onDisappear {
                qrPollTask?.cancel()
            }
        }
    }

    private var statusHeaderCard: some View {
        HStack(spacing: 12) {
            Image(systemName: provider.systemIcon)
                .font(.system(size: 24, weight: .medium))
                .foregroundColor(.white)
                .frame(width: 52, height: 52)
                .background(Color(hex: provider.accentHex))
                .clipShape(Circle())

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(provider.displayName)
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(palette.inkPrimary)
                    Text(isConnected ? "已登录" : "未登录")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(isConnected ? palette.statusOk : palette.inkMuted)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2)
                        .background((isConnected ? palette.statusOk : palette.inkMuted).opacity(0.14))
                        .clipShape(Capsule())
                }
                let infoText: String = {
                    if !isConnected { return "登录后可直接解析播放 4K 弹幕/网盘分享片源与个人云盘文件" }
                    let parts = [record.vipStatus, record.nickname].filter { !$0.isEmpty }
                    return parts.isEmpty ? "已保存有效认证凭证，点击下方可在线校验状态" : parts.joined(separator: " · ")
                }()
                Text(infoText)
                    .font(.system(size: 12))
                    .foregroundColor(palette.inkSecondary)
                    .lineLimit(2)
            }
            Spacer()
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private var qrLoginSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("方式一：官方二维码扫码登录（推荐）", systemImage: "qrcode.viewfinder")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                Spacer()
            }
            Text("直接对接 \(provider.displayName) 官方 OAuth 扫码接口，不会跳下载页，扫码确认后自动获取完整登录态。")
                .font(.system(size: 12))
                .foregroundColor(palette.inkMuted)
                .lineSpacing(2.5)

            if let img = qrImage {
                VStack(spacing: 10) {
                    Image(uiImage: img)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 196, height: 196)
                        .padding(10)
                        .background(Color.white)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                    if !qrStatusText.isEmpty {
                        Text(qrStatusText)
                            .font(.system(size: 12.5, weight: .medium))
                            .foregroundColor(palette.inkSecondary)
                            .multilineTextAlignment(.center)
                    }

                    HStack(spacing: 10) {
                        if let jump = qrSession?.appJumpUrl, let u = URL(string: jump) {
                            Button {
                                UIApplication.shared.open(u)
                            } label: {
                                Label("拉起客户端确认", systemImage: "arrow.up.forward.app")
                                    .font(.system(size: 12.5, weight: .semibold))
                                    .foregroundColor(palette.primaryButtonFg)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(palette.primaryButtonBg)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }

                        Button {
                            if let link = qrSession?.qrUrl {
                                UIPasteboard.general.string = link
                                vm.showToast("已复制扫码确认链接，可在微信或网盘 App 中打开")
                            }
                        } label: {
                            Label("复制链接", systemImage: "doc.on.doc")
                                .font(.system(size: 12.5, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(palette.surfaceSubtle)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)

                        Button {
                            startQrFlow()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                                .frame(width: 32, height: 32)
                                .background(palette.surfaceSubtle)
                                .clipShape(Circle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            } else {
                Button {
                    startQrFlow()
                } label: {
                    HStack(spacing: 8) {
                        if isLoadingQr { ProgressView().tint(palette.primaryButtonFg) }
                        Image(systemName: "qrcode")
                        Text(isLoadingQr ? "正在请求官方二维码..." : "生成 \(provider.shortName) 登录二维码")
                            .font(.system(size: 14, weight: .semibold))
                    }
                    .foregroundColor(palette.primaryButtonFg)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .disabled(isLoadingQr)
            }
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private var desktopWebLoginSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(provider.supportsQrLogin ? "方式二：桌面版内置网页登录" : "方式一：桌面版内置网页登录（推荐）", systemImage: "desktopcomputer")
                .font(.system(size: 14, weight: .semibold))
                .foregroundColor(palette.inkPrimary)
            Text("内置浏览器已强制伪装桌面 Chrome 并拦截「立即下载 App」跳转，进入网页登录后点击右上角「完成并重试」即可自动采集 Cookie / Token。")
                .font(.system(size: 12))
                .foregroundColor(palette.inkMuted)
                .lineSpacing(2.5)

            Button {
                qrPollTask?.cancel()
                dismiss()
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                    vm.openWebAuth(
                        title: "\(provider.displayName)（桌面版）",
                        url: provider.webLoginUrl,
                        hint: "已启用桌面模式防跳下载页；请完成登录，看到网盘文件列表后点右上角「完成并重试」。",
                        desktopMode: true,
                        retryTarget: .cloudConfig(provider)
                    )
                }
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "safari")
                    Text("打开桌面版 \(provider.displayName) 登录页")
                        .font(.system(size: 14, weight: .semibold))
                }
                .foregroundColor(palette.inkPrimary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 11)
                .background(palette.surfaceSubtle)
                .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
            }
            .buttonStyle(.plain)
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private var manualCredentialSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("手动粘贴 Cookie / Token", systemImage: "key.fill")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.inkPrimary)
                Spacer()
                Button {
                    if let s = UIPasteboard.general.string, !s.isEmpty {
                        manualInput = s
                    }
                } label: {
                    Label("粘贴", systemImage: "doc.on.clipboard")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(palette.inkPrimary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4.5)
                        .background(palette.surfaceSubtle)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }

            Text(provider.credentialPlaceholder)
                .font(.system(size: 11.5))
                .foregroundColor(palette.inkMuted)

            TextEditor(text: $manualInput)
                .font(.system(size: 12, design: .monospaced))
                .frame(height: 88)
                .padding(6)
                .background(palette.surfaceSubtle)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

            Button {
                let res = vm.saveManualCloudCredential(provider: provider, rawInput: manualInput)
                verifySuccess = res.ok
                verifyResultText = res.message
                if res.ok { manualInput = "" }
            } label: {
                Text("保存凭证并同步")
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundColor(palette.primaryButtonFg)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
            .disabled(manualInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding(14)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private var accountActionsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let result = verifyResultText {
                HStack(spacing: 8) {
                    Image(systemName: verifySuccess ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                        .foregroundColor(verifySuccess ? palette.statusOk : palette.statusWarn)
                    Text(result)
                        .font(.system(size: 12.5))
                        .foregroundColor(palette.inkPrimary)
                    Spacer()
                }
                .padding(10)
                .background((verifySuccess ? palette.statusOk : palette.statusWarn).opacity(0.12))
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            HStack(spacing: 10) {
                Button {
                    isVerifying = true
                    Task {
                        let res = await vm.verifyCloudDriveAccount(provider)
                        verifySuccess = res.ok
                        verifyResultText = res.detail
                        isVerifying = false
                    }
                } label: {
                    HStack(spacing: 6) {
                        if isVerifying { ProgressView().scaleEffect(0.8) }
                        Text(isVerifying ? "校验中..." : "在线实测账号")
                            .font(.system(size: 13, weight: .semibold))
                    }
                    .foregroundColor(palette.inkPrimary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 11)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                }
                .disabled(isVerifying)

                Button(role: .destructive) {
                    vm.clearCloudDriveCookies(provider: provider)
                    verifyResultText = "已清除 \(provider.displayName) 本地凭证"
                    verifySuccess = false
                } label: {
                    Text("清除当前网盘")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.statusError)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.statusError.opacity(0.35), lineWidth: 0.8))
                }
            }
        }
    }

    private func startQrFlow() {
        qrPollTask?.cancel()
        isLoadingQr = true
        qrStatusText = ""
        Task {
            do {
                let session = try await CloudDriveService.shared.startQrLogin(provider: provider)
                let img = CloudDriveService.generateQRCodeImage(from: session.qrUrl, dimension: 240)
                self.qrSession = session
                self.qrImage = img
                self.qrStatusText = "请使用 \(provider.displayName) App 扫一扫，或截屏后打开网盘相册识别"
                self.isLoadingQr = false
                beginPolling(session)
            } catch {
                self.isLoadingQr = false
                self.verifySuccess = false
                self.verifyResultText = error.localizedDescription
            }
        }
    }

    private func beginPolling(_ session: CloudDriveService.QrLoginSession) {
        qrPollTask?.cancel()
        qrPollTask = Task {
            for _ in 0..<75 {
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                if Task.isCancelled { return }
                let status = await CloudDriveService.shared.pollQrLogin(session)
                switch status {
                case .waiting:
                    continue
                case .scanned:
                    qrStatusText = "已扫码，请在手机网盘 App 中点击确认登录..."
                case .confirmed:
                    vm.refreshCloudCookieRevision()
                    qrStatusText = "登录成功！凭证已安全保存"
                    verifySuccess = true
                    verifyResultText = "\(provider.displayName) 扫码登录成功，正在在线验证账号信息..."
                    let check = await vm.verifyCloudDriveAccount(provider)
                    verifySuccess = check.ok
                    verifyResultText = check.detail
                    return
                case .expired:
                    qrStatusText = "二维码已过期，请点击右侧刷新按钮重新生成"
                    return
                case .failed(let msg):
                    qrStatusText = msg
                    return
                }
            }
            qrStatusText = "二维码等待超时，请点击刷新重试"
        }
    }
}

// MARK: - 影视片源与多仓管理中心（1:1 复刻 Android VideoSourceManagerScreen）

struct VideoSourceManagerSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let onSelectSite: (VideoSource) -> Void
    let onOpenImportUrl: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var searchQuery: String = ""
    @State private var filterKind: Int = 0 // 0=全部 1=点播 2=网盘 3=JS扩展 4=直播 5=已停用
    @State private var showFileImporter: Bool = false
    @State private var showClearConfirm: Bool = false
    @State private var syncingRepoUrl: String? = nil
    @State private var selectedCloudProvider: CloudDriveProvider? = nil
    @State private var customUaDraft: String = ""
    @State private var showUaEditor: Bool = false

    private var palette: ArchivePalette { vm.palette }

    private var filteredSources: [VideoSource] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        return vm.visibleVideoSources.filter { src in
            switch filterKind {
            case 1: if src.kind.isLive { return false }
            case 2:
                let panKinds: [VideoSourceKind] = [.panWebShare, .panSearch, .personalCloudDrive, .cloudDriveConfig]
                if !panKinds.contains(src.kind) { return false }
            case 3:
                if src.kind != .tvboxJs && src.kind != .mangayomiJs && src.kind != .xbpqRule { return false }
            case 4: if !src.kind.isLive { return false }
            case 5: if src.enabled { return false }
            default: break
            }
            if q.isEmpty { return true }
            return src.name.localizedCaseInsensitiveContains(q)
                || src.notes.localizedCaseInsensitiveContains(q)
                || src.kind.badgeLabel.localizedCaseInsensitiveContains(q)
                || src.baseUrl.localizedCaseInsensitiveContains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                // 1. 快捷工具与网盘入口
                Section("片源导入与配置") {
                    HStack(spacing: 10) {
                        Button {
                            dismiss()
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                                onOpenImportUrl()
                            }
                        } label: {
                            Label("链接 / 多仓导入", systemImage: "link.badge.plus")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(palette.primaryButtonFg)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(palette.primaryButtonBg)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)

                        Button {
                            showFileImporter = true
                        } label: {
                            Label("本地文件", systemImage: "doc.badge.plus")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(palette.inkPrimary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(palette.surfaceSubtle)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))

                    // 网盘快捷状态入口
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(CloudDriveProvider.allCases) { p in
                                let ok = vm.isCloudDriveLoggedIn(p)
                                Button { selectedCloudProvider = p } label: {
                                    HStack(spacing: 5) {
                                        Circle()
                                            .fill(ok ? palette.statusOk : palette.inkMuted.opacity(0.4))
                                            .frame(width: 7, height: 7)
                                        Text("\(p.shortName)\(ok ? "已登" : "")")
                                            .font(.system(size: 12, weight: .medium))
                                            .foregroundColor(palette.inkPrimary)
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(palette.surfaceSubtle)
                                    .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // 自定义请求 UA & NSFW 开关
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("接口拉取 User-Agent")
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                            Text(vm.settings.videoCustomUserAgent.isEmpty ? "自动轮询（okhttp/5.3.2 → Chrome）" : vm.settings.videoCustomUserAgent)
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundColor(palette.inkMuted)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button("设置") {
                            customUaDraft = vm.settings.videoCustomUserAgent
                            showUaEditor = true
                        }
                        .font(.system(size: 12.5, weight: .semibold))
                    }

                    Toggle(isOn: Binding(
                        get: { vm.settings.showNsfwVideoSources },
                        set: { _ in vm.toggleShowNsfwVideoSources() }
                    )) {
                        Text("显示隐藏/成人(18+)分类站点")
                            .font(.system(size: 13.5))
                    }
                }

                // 2. 已订阅片源仓库（支持一键同步与整仓删除）
                if !vm.videoRepos.isEmpty {
                    Section("已接入片源仓 (\(vm.videoRepos.count))") {
                        ForEach(vm.videoRepos) { repo in
                            HStack(spacing: 10) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(repo.name)
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                        .lineLimit(1)
                                    Text("已导入 \(repo.importedCount) / \(max(repo.importedCount, repo.totalCount)) 站 · \(repo.url)")
                                        .font(.system(size: 11))
                                        .foregroundColor(palette.inkMuted)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Button {
                                    syncingRepoUrl = repo.url
                                    Task {
                                        await vm.syncVideoRepo(repo)
                                        syncingRepoUrl = nil
                                    }
                                } label: {
                                    if syncingRepoUrl == repo.url {
                                        ProgressView().scaleEffect(0.8)
                                    } else {
                                        Text("同步")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundColor(palette.inkPrimary)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 5)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(Capsule())
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                            .swipeActions(edge: .trailing) {
                                Button(role: .destructive) {
                                    vm.removeVideoRepo(repo, alsoDeleteSources: true)
                                } label: {
                                    Label("移除整仓", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                // 3. 多仓子仓快速切换（如导入了多仓链接）
                if !vm.lastMultiRepoCandidates.isEmpty {
                    Section("检测到多仓线路（点选追加导入）") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(vm.lastMultiRepoCandidates.enumerated()), id: \.offset) { _, sub in
                                    Button {
                                        Task { await vm.importVideoConfig(urlOrText: sub.url, customName: sub.name) }
                                    } label: {
                                        Text(sub.name)
                                            .font(.system(size: 12, weight: .medium))
                                            .foregroundColor(palette.inkPrimary)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(Capsule())
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }

                // 4. 全部影视与直播站点管理（支持启停与搜索过滤）
                Section {
                    VStack(spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "magnifyingglass")
                                .font(.system(size: 13))
                                .foregroundColor(palette.inkMuted)
                            TextField("搜索站点名、类型或地址", text: $searchQuery)
                                .font(.system(size: 13.5))
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                            if !searchQuery.isEmpty {
                                Button { searchQuery = "" } label: {
                                    Image(systemName: "xmark.circle.fill").foregroundColor(palette.inkMuted)
                                }
                            }
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(palette.surfaceSubtle)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                filterPill("全部 \(vm.visibleVideoSources.count)", tag: 0)
                                filterPill("点播 \(vm.allVodVideoSources.count)", tag: 1)
                                filterPill("网盘", tag: 2)
                                filterPill("JS/规则", tag: 3)
                                filterPill("直播 \(vm.allLiveVideoSources.count)", tag: 4)
                                filterPill("已停用", tag: 5)
                            }
                        }
                    }
                    .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))

                    ForEach(filteredSources) { src in
                        HStack(spacing: 10) {
                            Button {
                                onSelectSite(src)
                                dismiss()
                            } label: {
                                VStack(alignment: .leading, spacing: 3) {
                                    HStack(spacing: 6) {
                                        Text(src.name)
                                            .font(.system(size: 14.5, weight: .medium))
                                            .foregroundColor(src.enabled ? palette.inkPrimary : palette.inkMuted)
                                            .lineLimit(1)
                                        Text(src.kind.badgeLabel)
                                            .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                                            .foregroundColor(palette.inkSecondary)
                                            .padding(.horizontal, 5)
                                            .padding(.vertical, 1.5)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(Capsule())
                                    }
                                    Text(src.notes.isEmpty ? src.baseUrl : src.notes)
                                        .font(.system(size: 11))
                                        .foregroundColor(palette.inkMuted)
                                        .lineLimit(1)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            .buttonStyle(.plain)

                            Toggle("", isOn: Binding(
                                get: { src.enabled },
                                set: { _ in vm.toggleVideoSourceEnabled(src.id) }
                            ))
                            .labelsHidden()
                        }
                        .swipeActions(edge: .trailing) {
                            Button(role: .destructive) {
                                vm.deleteVideoSource(src.id)
                            } label: {
                                Label("删除", systemImage: "trash")
                            }
                        }
                    }
                } header: {
                    Text("站点列表 (\(filteredSources.count)) · 点站点切换，开关控制是否参与全站搜索")
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("片源管理中心")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if !vm.videoSources.isEmpty {
                        Button("清空", role: .destructive) { showClearConfirm = true }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
            .alert("确认清空全部影视与直播源？", isPresented: $showClearConfirm) {
                Button("取消", role: .cancel) {}
                Button("全部清空", role: .destructive) { vm.clearAllVideoSources() }
            } message: {
                Text("清空后可随时通过接口链接或本地文件重新导入。")
            }
            .alert("自定义接口 User-Agent", isPresented: $showUaEditor) {
                TextField("留空使用默认自动轮询（如 okhttp/5.3.2）", text: $customUaDraft)
                Button("取消", role: .cancel) {}
                Button("恢复默认") { vm.updateVideoCustomUserAgent("") }
                Button("保存") { vm.updateVideoCustomUserAgent(customUaDraft) }
            } message: {
                Text("部分私人 TVBox 接口会校验特定 User-Agent（例如 okhttp/3.15 或自定义口令）。")
            }
            .sheet(item: $selectedCloudProvider) { provider in
                CloudDriveLoginSheet(provider: provider)
                    .environmentObject(vm)
            }
            .fileImporter(
                isPresented: $showFileImporter,
                allowedContentTypes: [
                    .json,
                    .plainText,
                    UTType(filenameExtension: "js") ?? .plainText,
                    UTType(filenameExtension: "m3u") ?? .plainText,
                    UTType(filenameExtension: "m3u8") ?? .plainText
                ],
                allowsMultipleSelection: false
            ) { result in
                if case .success(let urls) = result, let first = urls.first {
                    Task { await vm.importVideoConfigFromFile(from: first) }
                }
            }
        }
    }

    private func filterPill(_ title: String, tag: Int) -> some View {
        let selected = filterKind == tag
        return Button { filterKind = tag } label: {
            Text(title)
                .font(.system(size: 11.5, weight: selected ? .semibold : .medium))
                .foregroundColor(selected ? palette.primaryButtonFg : palette.inkSecondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(selected ? palette.primaryButtonBg : palette.surfaceSubtle)
                .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
