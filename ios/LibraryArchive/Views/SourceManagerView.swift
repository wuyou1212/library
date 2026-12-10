import SwiftUI
import UniformTypeIdentifiers

/// 书源管理页面（v2.1.0 全面对齐 Android 版：精品源库含开箱即用漫画包 + 批量启停校验 + 6 标签完整编辑器 + 4 步实时调试器）
struct SourceManagerView: View {
    @EnvironmentObject var vm: ArchiveViewModel

    @State private var activeTab = 0 // 0=已装书源, 1=主流精品源库
    @State private var importingSubId: String? = nil
    @State private var showImportUrlSheet = false
    @State private var showImportPasteSheet = false
    @State private var showFileImporter = false
    @State private var importUrlText = ""
    @State private var importJsonText = ""
    @State private var isImportingUrl = false
    @State private var editingSource: LegadoBookSource? = nil
    @State private var isCreatingNewSource: Bool = false
    @State private var debuggingSource: LegadoBookSource? = nil

    private var palette: ArchivePalette { vm.palette }
    private var filtered: [LegadoBookSource] { vm.filteredBookSources }

    private var failedCount: Int {
        vm.bookSources.filter { vm.sourceHealthMap[$0.bookSourceUrl]?.state == .failed }.count
    }

    var body: some View {
        ArchiveGridBackground(palette: palette, showGrid: vm.settings.showShelfGridLines) {
            VStack(spacing: 0) {
                Picker("", selection: $activeTab) {
                    Text("已装书源 (\(vm.bookSources.count))").tag(0)
                    Text("主流精品源库 (\(CuratedBookSubscription.defaults.count))").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 4)

                if activeTab == 1 {
                    curatedSubscriptionsList
                } else {
                    searchAndCheckBar
                    filterBar
                    batchActionBar

                    if filtered.isEmpty {
                        ScrollView {
                            ArchiveEmptyCard(
                                icon: "doc.text.magnifyingglass",
                                title: vm.bookSources.isEmpty ? "尚未导入任何书源" : "当前筛选条件下无匹配书源",
                                subtitle: vm.bookSources.isEmpty
                                    ? "可切换上方「主流精品源库」一键导入小说与漫画书源，或通过网络链接、剪贴板粘贴、本地 .json 文件导入。"
                                    : "可清除搜索关键词或切换媒介/分组/状态筛选。",
                                actionTitle: vm.bookSources.isEmpty ? "去精品源库一键订阅" : "重置筛选",
                                palette: palette,
                                action: {
                                    if vm.bookSources.isEmpty {
                                        activeTab = 1
                                    } else {
                                        vm.sourceSearchQuery = ""
                                        vm.sourceMediaFilter = .all
                                        vm.sourceHealthFilter = .all
                                        vm.sourceGroupFilter = "全部分组"
                                    }
                                }
                            )
                            .padding(16)
                        }
                    } else {
                        List {
                            ForEach(filtered) { src in
                                sourceCardRow(src)
                                    .listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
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
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                    }
                }
            }
        }
        .navigationTitle("书源管理 (\(vm.bookSources.count))")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button(vm.isSourceBatchMode ? "完成" : "多选") {
                    vm.isSourceBatchMode.toggle()
                    if !vm.isSourceBatchMode { vm.selectedSourceUrls.removeAll() }
                }
                Menu {
                    Button { showImportUrlSheet = true } label: { Label("网络链接导入", systemImage: "link") }
                    Button { showImportPasteSheet = true } label: { Label("粘贴 JSON 导入", systemImage: "doc.on.clipboard") }
                    Button { showFileImporter = true } label: { Label("本地 .json 文件导入", systemImage: "folder") }
                    Divider()
                    Button {
                        isCreatingNewSource = true
                        editingSource = vm.createBlankBookSource(mediaType: .novel)
                    } label: {
                        Label("新建小说书源", systemImage: "square.and.pencil")
                    }
                    Button {
                        isCreatingNewSource = true
                        editingSource = vm.createBlankBookSource(mediaType: .comic)
                    } label: {
                        Label("新建漫画书源", systemImage: "photo.badge.plus")
                    }
                    Divider()
                    Button { vm.disableUnreadableBookSources() } label: { Label("停用所有失效书源", systemImage: "pause.circle") }
                    Button(role: .destructive) { vm.deleteFailedBookSources() } label: { Label("删除所有失效 (\(failedCount))", systemImage: "trash") }
                } label: {
                    Image(systemName: "plus.circle")
                }
            }
        }
        .sheet(isPresented: $showImportUrlSheet) { importUrlSheet }
        .sheet(isPresented: $showImportPasteSheet) { importPasteSheet }
        .sheet(item: $editingSource) { src in
            BookSourceEditorSheet(
                source: src,
                isNew: isCreatingNewSource,
                palette: palette,
                onDebug: { currentDraft in
                    debuggingSource = currentDraft
                },
                onSave: { saved in
                    vm.saveEditedBookSource(saved, originalUrl: isCreatingNewSource ? nil : src.bookSourceUrl)
                    isCreatingNewSource = false
                }
            )
            .environmentObject(vm)
        }
        .sheet(item: $debuggingSource) { src in
            BookSourceDebugSheet(source: src)
                .environmentObject(vm)
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [.json, .plainText],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let first = urls.first {
                vm.importBookSources(fromFileUrl: first)
            }
        }
    }

    // MARK: - 主流精品源库

    private var curatedSubscriptionsList: some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                ForEach(CuratedBookSubscription.defaults) { sub in
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(alignment: .center, spacing: 8) {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(sub.name)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundColor(palette.inkPrimary)
                                    Text(sub.mediaScope)
                                        .font(.system(size: 10, weight: .medium))
                                        .foregroundColor(palette.inkSecondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(palette.surfaceSubtle)
                                        .clipShape(Capsule())
                                }
                                Text("\(sub.maintainer) · \(sub.estimatedCount)")
                                    .font(.system(size: 11.5))
                                    .foregroundColor(palette.inkMuted)
                            }
                            Spacer()
                            if sub.directJson {
                                Button {
                                    guard importingSubId == nil else { return }
                                    importingSubId = sub.id
                                    Task {
                                        await vm.importCuratedSubscription(sub)
                                        importingSubId = nil
                                    }
                                } label: {
                                    if importingSubId == sub.id {
                                        ProgressView().scaleEffect(0.8)
                                            .padding(.horizontal, 12)
                                    } else {
                                        Text(sub.isBuiltinPack ? "一键安装" : "一键订阅")
                                            .font(.system(size: 12.5, weight: .semibold))
                                            .foregroundColor(palette.primaryButtonFg)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 6)
                                            .background(palette.primaryButtonBg)
                                            .clipShape(Capsule())
                                    }
                                }
                                .buttonStyle(.plain)
                            } else {
                                Button("打开网页") {
                                    vm.openWebAuth(title: sub.name, url: sub.url, desktopMode: true, retrySourceUrl: nil)
                                }
                                .font(.system(size: 12.5, weight: .medium))
                                .foregroundColor(palette.inkPrimary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(palette.surfaceSubtle)
                                .clipShape(Capsule())
                                .buttonStyle(.plain)
                            }
                        }
                        Text(sub.description)
                            .font(.system(size: 12.5))
                            .foregroundColor(palette.inkSecondary)
                            .lineSpacing(3)
                    }
                    .padding(14)
                    .background(palette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                }
            }
            .padding(16)
        }
    }

    // MARK: - 搜索与深度校验条

    private var searchAndCheckBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 13))
                    .foregroundColor(palette.inkMuted)
                TextField("筛选书源名称 / 分组 / 域名", text: $vm.sourceSearchQuery)
                    .font(.system(size: 13.5))
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
                if !vm.sourceSearchQuery.isEmpty {
                    Button { vm.sourceSearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundColor(palette.inkMuted)
                    }
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

            Button {
                if vm.isBatchCheckingSources {
                    vm.stopBatchCheckSources()
                } else {
                    vm.startBatchCheckSources(filtered)
                }
            } label: {
                Text(vm.isBatchCheckingSources ? "停止 \(vm.batchCheckDone)/\(vm.batchCheckTotal)" : "深度校验")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundColor(palette.primaryButtonFg)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 8)
    }

    // MARK: - 媒介 / 分组 / 健康状态筛选条

    private var filterBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 7) {
                ForEach(MediaFilter.allCases) { mf in
                    ArchiveChip(title: mf.label, selected: vm.sourceMediaFilter == mf, palette: palette) {
                        vm.sourceMediaFilter = mf
                    }
                }
                Menu {
                    ForEach(vm.availableSourceGroups, id: \.self) { g in
                        Button(g) { vm.sourceGroupFilter = g }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(vm.sourceGroupFilter)
                            .font(.system(size: 12.5, weight: .medium))
                        Image(systemName: "chevron.down").font(.system(size: 10))
                    }
                    .foregroundColor(palette.inkPrimary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .background(palette.surface)
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                }
                ForEach(SourceHealthFilter.allCases) { hf in
                    ArchiveChip(title: hf.rawValue, selected: vm.sourceHealthFilter == hf, palette: palette) {
                        vm.sourceHealthFilter = hf
                    }
                }
            }
            .padding(.horizontal, 16)
        }
        .padding(.bottom, 8)
    }

    @ViewBuilder
    private var batchActionBar: some View {
        if vm.isSourceBatchMode {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    Button("全选(\(filtered.count))") {
                        vm.selectedSourceUrls = Set(filtered.map(\.bookSourceUrl))
                    }
                    .font(.system(size: 12.5, weight: .medium))

                    Button("反选") {
                        let all = Set(filtered.map(\.bookSourceUrl))
                        vm.selectedSourceUrls = all.subtracting(vm.selectedSourceUrls)
                    }
                    .font(.system(size: 12.5, weight: .medium))

                    Button("启用") {
                        vm.batchSetBookSourcesEnabled(vm.selectedSourceUrls, enabled: true)
                    }
                    .font(.system(size: 12.5, weight: .medium))
                    .disabled(vm.selectedSourceUrls.isEmpty)

                    Button("停用") {
                        vm.batchSetBookSourcesEnabled(vm.selectedSourceUrls, enabled: false)
                    }
                    .font(.system(size: 12.5, weight: .medium))
                    .disabled(vm.selectedSourceUrls.isEmpty)

                    Button("校验所选") {
                        let targets = vm.bookSources.filter { vm.selectedSourceUrls.contains($0.bookSourceUrl) }
                        vm.startBatchCheckSources(targets)
                    }
                    .font(.system(size: 12.5, weight: .medium))
                    .disabled(vm.selectedSourceUrls.isEmpty)

                    Button(role: .destructive) {
                        vm.deleteBookSources(vm.selectedSourceUrls)
                        vm.isSourceBatchMode = false
                    } label: {
                        Text("删除 (\(vm.selectedSourceUrls.count))")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundColor(palette.statusError)
                    }
                    .disabled(vm.selectedSourceUrls.isEmpty)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }
            .background(palette.surfaceSubtle)
        }
    }

    // MARK: - 书源行卡片

    private func sourceCardRow(_ src: LegadoBookSource) -> some View {
        let health = vm.sourceHealthMap[src.bookSourceUrl]
        let isSelected = vm.selectedSourceUrls.contains(src.bookSourceUrl)

        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 10) {
                if vm.isSourceBatchMode {
                    Button {
                        if isSelected {
                            vm.selectedSourceUrls.remove(src.bookSourceUrl)
                        } else {
                            vm.selectedSourceUrls.insert(src.bookSourceUrl)
                        }
                    } label: {
                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                            .font(.system(size: 20))
                            .foregroundColor(isSelected ? palette.inkPrimary : palette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }

                Circle()
                    .fill(statusDotColor(health?.state))
                    .frame(width: 8, height: 8)

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(src.bookSourceName)
                            .font(.system(size: 14.5, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .lineLimit(1)
                        Text(src.mediaType.label)
                            .font(.system(size: 10, weight: .medium))
                            .foregroundColor(palette.inkSecondary)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1.5)
                            .background(palette.surfaceSubtle)
                            .clipShape(Capsule())
                    }
                    Text(src.bookSourceUrl)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundColor(palette.inkMuted)
                        .lineLimit(1)
                }

                Spacer()

                Toggle("", isOn: Binding(
                    get: { src.enabled },
                    set: { _ in vm.toggleBookSourceEnabled(src.bookSourceUrl) }
                ))
                .labelsHidden()
                .tint(palette.primaryButtonBg)
            }

            HStack(spacing: 11) {
                Text(health?.message ?? (src.enabled ? "已启用 · \(src.displayGroup)" : "已停用 · \(src.displayGroup)"))
                    .font(.system(size: 11.5))
                    .foregroundColor(statusTextColor(health?.state))
                    .lineLimit(1)

                Spacer()

                Button("测速") { vm.checkSingleSource(src) }
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .buttonStyle(.plain)

                Button("调试") { debuggingSource = src }
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .buttonStyle(.plain)

                Button("编辑") {
                    isCreatingNewSource = false
                    editingSource = src
                }
                .font(.system(size: 12, weight: .medium))
                .foregroundColor(palette.inkPrimary)
                .buttonStyle(.plain)

                Button("网页") {
                    let target = (src.loginUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
                        ? src.loginUrl!
                        : src.bookSourceUrl
                    vm.openWebAuth(
                        title: src.bookSourceName,
                        url: target,
                        desktopMode: true,
                        retrySourceUrl: src.bookSourceUrl,
                        retryTarget: .sourceCheck(src.bookSourceUrl)
                    )
                }
                .font(.system(size: 12, weight: .medium))
                .foregroundColor(palette.inkPrimary)
                .buttonStyle(.plain)

                Button("删除") { vm.deleteBookSource(src.bookSourceUrl) }
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(palette.statusError)
                    .buttonStyle(.plain)
            }
        }
        .padding(13)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
    }

    private func statusDotColor(_ state: SourceHealthState?) -> Color {
        switch state {
        case .ok: return palette.statusOk
        case .slow, .needsAuth: return palette.statusWarn
        case .failed: return palette.statusError
        default: return palette.inkMuted.opacity(0.45)
        }
    }

    private func statusTextColor(_ state: SourceHealthState?) -> Color {
        switch state {
        case .ok: return palette.statusOk
        case .slow, .needsAuth: return palette.statusWarn
        case .failed: return palette.statusError
        default: return palette.inkMuted
        }
    }

    // MARK: - 导入弹窗

    private var importUrlSheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                Text("输入 Legado 书源 JSON 订阅链接")
                    .font(.system(size: 14, weight: .semibold))
                TextField("https://example.com/sources.json", text: $importUrlText)
                    .textFieldStyle(.roundedBorder)
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)

                Button {
                    isImportingUrl = true
                    Task {
                        await vm.importBookSources(fromUrl: importUrlText)
                        isImportingUrl = false
                        importUrlText = ""
                        showImportUrlSheet = false
                    }
                } label: {
                    HStack {
                        if isImportingUrl { ProgressView().tint(palette.primaryButtonFg) }
                        Text(isImportingUrl ? "正在下载解析..." : "导入书源")
                            .font(.system(size: 15, weight: .semibold))
                    }
                    .foregroundColor(palette.primaryButtonFg)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(palette.primaryButtonBg)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .disabled(isImportingUrl || importUrlText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                Spacer()
            }
            .padding(16)
            .navigationTitle("网络导入书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("取消") { showImportUrlSheet = false } }
            }
        }
        .presentationDetents([.medium])
    }

    private var importPasteSheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Text("粘贴单个或多个 Legado 书源 JSON 数组")
                    .font(.system(size: 14, weight: .semibold))
                TextEditor(text: $importJsonText)
                    .font(.system(size: 12.5, design: .monospaced))
                    .frame(minHeight: 200)
                    .padding(8)
                    .background(palette.surfaceSubtle)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                Button {
                    vm.importBookSources(fromText: importJsonText)
                    importJsonText = ""
                    showImportPasteSheet = false
                } label: {
                    Text("确认导入")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(palette.primaryButtonFg)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(palette.primaryButtonBg)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .padding(16)
            .navigationTitle("粘贴 JSON 导入")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("取消") { showImportPasteSheet = false } }
            }
        }
    }
}

// MARK: - 4 步实时书源调试器（搜索/发现 → 详情 → 目录 → 正文，1:1 对齐 Android BookSourceDebugSheet）

struct BookSourceDebugSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let source: LegadoBookSource
    @Environment(\.dismiss) private var dismiss

    @State private var keyword: String = "凡人"
    @State private var isRunning: Bool = false
    @State private var steps: [SourceDebugStep] = []

    private var palette: ArchivePalette { vm.palette }

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    TextField("输入调试关键词（留空则测发现榜）", text: $keyword)
                        .font(.system(size: 13.5))
                        .padding(.horizontal, 11)
                        .padding(.vertical, 8.5)
                        .background(palette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))

                    Button {
                        runDebug()
                    } label: {
                        HStack(spacing: 5) {
                            if isRunning { ProgressView().scaleEffect(0.75).tint(palette.primaryButtonFg) }
                            Text(isRunning ? "运行中" : "开始调试")
                                .font(.system(size: 13.5, weight: .semibold))
                        }
                        .foregroundColor(palette.primaryButtonFg)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(palette.primaryButtonBg)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .disabled(isRunning)
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)

                if steps.isEmpty && !isRunning {
                    ScrollView {
                        ArchiveEmptyCard(
                            icon: "ant",
                            title: "准备调试「\(source.bookSourceName)」",
                            subtitle: "将依次实测：1) 搜索/发现列表 → 2) 书籍详情 → 3) 章节目录 → 4) 首章正文/漫画图页，并输出完整解析诊断日志。",
                            actionTitle: "立即开始 4 步诊断",
                            palette: palette,
                            action: { runDebug() }
                        )
                        .padding(16)
                    }
                } else {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 10) {
                            ForEach(steps) { step in
                                VStack(alignment: .leading, spacing: 6) {
                                    HStack(spacing: 8) {
                                        Image(systemName: step.success ? "checkmark.circle.fill" : "xmark.octagon.fill")
                                            .foregroundColor(step.success ? palette.statusOk : palette.statusError)
                                        Text(step.stage)
                                            .font(.system(size: 14, weight: .semibold))
                                            .foregroundColor(palette.inkPrimary)
                                        Spacer()
                                        Text(step.summary)
                                            .font(.system(size: 11.5, design: .monospaced))
                                            .foregroundColor(step.success ? palette.statusOk : palette.statusError)
                                    }
                                    if !step.detail.isEmpty {
                                        Text(step.detail)
                                            .font(.system(size: 11.5, design: .monospaced))
                                            .foregroundColor(palette.inkSecondary)
                                            .textSelection(.enabled)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                            .padding(8)
                                            .background(palette.surfaceSubtle)
                                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                    }
                                }
                                .padding(12)
                                .background(palette.surface)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(palette.hairline, lineWidth: 0.8))
                            }
                        }
                        .padding(16)
                    }
                }
            }
            .background(palette.background.ignoresSafeArea())
            .navigationTitle("书源调试")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                }
            }
            .onAppear {
                if let kw = source.ruleSearch?.checkKeyWord, !kw.isEmpty {
                    keyword = kw
                } else if source.mediaType == .comic {
                    keyword = "海贼王"
                }
                runDebug()
            }
        }
    }

    private func runDebug() {
        isRunning = true
        steps = []
        Task {
            let res = await vm.debugBookSource(source, keyword: keyword)
            await MainActor.run {
                self.steps = res
                self.isRunning = false
            }
        }
    }
}

// MARK: - 完整 6 标签可视化书源编辑器（基础 / 搜索 / 发现 / 详情 / 目录 / 正文 + 原始 JSON，全字段无损）

struct BookSourceEditorSheet: View {
    @EnvironmentObject var vm: ArchiveViewModel
    let source: LegadoBookSource
    var isNew: Bool = false
    let palette: ArchivePalette
    var onDebug: ((LegadoBookSource) -> Void)? = nil
    let onSave: (LegadoBookSource) -> Void
    @Environment(\.dismiss) private var dismiss

    enum EditorTab: Int, CaseIterable, Identifiable {
        case basic = 0
        case search = 1
        case explore = 2
        case info = 3
        case toc = 4
        case content = 5
        case rawJson = 6

        var id: Int { rawValue }
        var label: String {
            switch self {
            case .basic: return "基础"
            case .search: return "搜索"
            case .explore: return "发现"
            case .info: return "详情"
            case .toc: return "目录"
            case .content: return "正文"
            case .rawJson: return "JSON"
            }
        }
    }

    @State private var activeTab: EditorTab = .basic
    @State private var draft: LegadoBookSource
    @State private var rawJson: String = ""
    @State private var jsonError: String? = nil

    init(
        source: LegadoBookSource,
        isNew: Bool = false,
        palette: ArchivePalette,
        onDebug: ((LegadoBookSource) -> Void)? = nil,
        onSave: @escaping (LegadoBookSource) -> Void
    ) {
        self.source = source
        self.isNew = isNew
        self.palette = palette
        self.onDebug = onDebug
        self.onSave = onSave
        self._draft = State(initialValue: source)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(EditorTab.allCases) { tab in
                            ArchiveChip(title: tab.label, selected: activeTab == tab, palette: palette) {
                                if activeTab == .rawJson && tab != .rawJson {
                                    _ = tryApplyJsonToDraft()
                                } else if tab == .rawJson {
                                    syncDraftToJson()
                                }
                                activeTab = tab
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                }

                switch activeTab {
                case .basic: basicTabForm
                case .search: searchTabForm
                case .explore: exploreTabForm
                case .info: infoTabForm
                case .toc: tocTabForm
                case .content: contentTabForm
                case .rawJson: rawJsonEditor
                }
            }
            .navigationTitle(isNew ? "新建书源" : "编辑书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("取消") { dismiss() }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if let debugCb = onDebug {
                        Button("调试") {
                            if activeTab == .rawJson { _ = tryApplyJsonToDraft() }
                            dismiss()
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                debugCb(draft)
                            }
                        }
                    }
                    Button("保存") {
                        if activeTab == .rawJson {
                            if tryApplyJsonToDraft() {
                                onSave(draft)
                                dismiss()
                            }
                        } else {
                            onSave(draft)
                            dismiss()
                        }
                    }
                    .fontWeight(.semibold)
                }
            }
            .onAppear { syncDraftToJson() }
        }
    }

    private var basicTabForm: some View {
        Form {
            Section("标识与状态") {
                ruleField("书源名称", text: $draft.bookSourceName)
                ruleField("书源 URL", text: $draft.bookSourceUrl)
                ruleField("书源分组", text: optionalBinding(\.bookSourceGroup))
                Picker("媒介类型", selection: $draft.bookSourceType) {
                    Text("小说 (0)").tag(0)
                    Text("音频 (1)").tag(1)
                    Text("漫画 (2)").tag(2)
                    Text("文件 (3)").tag(3)
                }
                Stepper("权重 (weight)：\(draft.weight)", value: $draft.weight, in: -999...9999)
                Toggle("启用书源", isOn: $draft.enabled)
                Toggle("启用发现", isOn: $draft.enabledExplore)
            }
            Section("请求头与登录脚本") {
                ruleField("请求头 header", text: optionalBinding(\.header), multiline: true)
                ruleField("登录页 loginUrl", text: optionalBinding(\.loginUrl))
                ruleField("登录校验 loginCheckJs", text: optionalBinding(\.loginCheckJs), multiline: true)
                ruleField("并发控制 concurrentRate", text: optionalBinding(\.concurrentRate))
                ruleField("详情 URL 正则 bookUrlPattern", text: optionalBinding(\.bookUrlPattern))
                ruleField("封面解密 coverDecodeJs", text: optionalBinding(\.coverDecodeJs), multiline: true)
                ruleField("公共 JS 库 jsLib", text: optionalBinding(\.jsLib), multiline: true)
                ruleField("书源注释", text: optionalBinding(\.bookSourceComment), multiline: true)
            }
        }
    }

    private var searchTabForm: some View {
        Form {
            Section("搜索入口") {
                ruleField("搜索地址 searchUrl", text: optionalBinding(\.searchUrl), multiline: true)
                ruleField("校验关键词 checkKeyWord", text: searchBinding(\.checkKeyWord))
            }
            Section("搜索结果解析规则 (ruleSearch)") {
                ruleField("书籍列表 bookList", text: searchBinding(\.bookList))
                ruleField("书名 name", text: searchBinding(\.name))
                ruleField("作者 author", text: searchBinding(\.author))
                ruleField("分类 kind", text: searchBinding(\.kind))
                ruleField("字数 wordCount", text: searchBinding(\.wordCount))
                ruleField("最新章节 lastChapter", text: searchBinding(\.lastChapter))
                ruleField("简介 intro", text: searchBinding(\.intro))
                ruleField("封面 coverUrl", text: searchBinding(\.coverUrl))
                ruleField("详情页 bookUrl", text: searchBinding(\.bookUrl))
            }
        }
    }

    private var exploreTabForm: some View {
        Form {
            Section("发现榜单地址") {
                ruleField("发现分类 exploreUrl", text: optionalBinding(\.exploreUrl), multiline: true)
            }
            Section("发现解析规则 (ruleExplore)") {
                ruleField("书籍列表 bookList", text: exploreBinding(\.bookList))
                ruleField("书名 name", text: exploreBinding(\.name))
                ruleField("作者 author", text: exploreBinding(\.author))
                ruleField("分类 kind", text: exploreBinding(\.kind))
                ruleField("字数 wordCount", text: exploreBinding(\.wordCount))
                ruleField("最新章节 lastChapter", text: exploreBinding(\.lastChapter))
                ruleField("简介 intro", text: exploreBinding(\.intro))
                ruleField("封面 coverUrl", text: exploreBinding(\.coverUrl))
                ruleField("详情页 bookUrl", text: exploreBinding(\.bookUrl))
            }
        }
    }

    private var infoTabForm: some View {
        Form {
            Section("书籍详情页规则 (ruleBookInfo)") {
                ruleField("预处理 init", text: infoBinding(\.`init`), multiline: true)
                ruleField("书名 name", text: infoBinding(\.name))
                ruleField("作者 author", text: infoBinding(\.author))
                ruleField("分类 kind", text: infoBinding(\.kind))
                ruleField("字数 wordCount", text: infoBinding(\.wordCount))
                ruleField("最新章节 lastChapter", text: infoBinding(\.lastChapter))
                ruleField("简介 intro", text: infoBinding(\.intro), multiline: true)
                ruleField("封面 coverUrl", text: infoBinding(\.coverUrl))
                ruleField("目录页 tocUrl", text: infoBinding(\.tocUrl))
            }
        }
    }

    private var tocTabForm: some View {
        Form {
            Section("章节目录规则 (ruleToc)") {
                ruleField("前置脚本 preUpdateJs", text: tocBinding(\.preUpdateJs), multiline: true)
                ruleField("章节列表 chapterList", text: tocBinding(\.chapterList))
                ruleField("章节名 chapterName", text: tocBinding(\.chapterName))
                ruleField("章节链接 chapterUrl", text: tocBinding(\.chapterUrl))
                ruleField("分卷标识 isVolume", text: tocBinding(\.isVolume))
                ruleField("VIP 标识 isVip", text: tocBinding(\.isVip))
                ruleField("目录下一页 nextTocUrl", text: tocBinding(\.nextTocUrl))
            }
        }
    }

    private var contentTabForm: some View {
        Form {
            Section("正文与漫画图页规则 (ruleContent)") {
                ruleField("正文规则 content", text: contentBinding(\.content), multiline: true)
                ruleField("章节标题 title", text: contentBinding(\.title))
                ruleField("下一页 nextContentUrl", text: contentBinding(\.nextContentUrl))
                ruleField("净化正则 replaceRegex", text: contentBinding(\.replaceRegex), multiline: true)
                ruleField("注入脚本 webJs", text: contentBinding(\.webJs), multiline: true)
                ruleField("资源嗅探 sourceRegex", text: contentBinding(\.sourceRegex))
                ruleField("图片样式 imageStyle", text: contentBinding(\.imageStyle))
                ruleField("图片解密 imageDecode", text: contentBinding(\.imageDecode), multiline: true)
            }
        }
    }

    private var rawJsonEditor: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let err = jsonError {
                Text(err)
                    .font(.system(size: 12))
                    .foregroundColor(palette.statusError)
                    .padding(.horizontal, 16)
            }
            TextEditor(text: $rawJson)
                .font(.system(size: 12, design: .monospaced))
                .padding(10)
                .background(palette.surfaceSubtle)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
        }
    }

    private func ruleField(_ label: String, text: Binding<String>, multiline: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.system(size: 11.5, weight: .medium, design: .monospaced))
                .foregroundColor(palette.inkMuted)
            if multiline {
                TextField(label, text: text, axis: .vertical)
                    .lineLimit(2...6)
                    .font(.system(size: 13, design: .monospaced))
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
            } else {
                TextField(label, text: text)
                    .font(.system(size: 13, design: .monospaced))
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
            }
        }
    }

    private func optionalBinding(_ keyPath: WritableKeyPath<LegadoBookSource, String?>) -> Binding<String> {
        Binding(
            get: { draft[keyPath: keyPath] ?? "" },
            set: { draft[keyPath: keyPath] = $0.isEmpty ? nil : $0 }
        )
    }

    private func searchBinding(_ keyPath: WritableKeyPath<LegadoSearchRule, String?>) -> Binding<String> {
        Binding(
            get: { draft.ruleSearch?[keyPath: keyPath] ?? "" },
            set: {
                if draft.ruleSearch == nil { draft.ruleSearch = LegadoSearchRule() }
                draft.ruleSearch?[keyPath: keyPath] = $0.isEmpty ? nil : $0
            }
        )
    }

    private func exploreBinding(_ keyPath: WritableKeyPath<LegadoExploreRule, String?>) -> Binding<String> {
        Binding(
            get: { draft.ruleExplore?[keyPath: keyPath] ?? "" },
            set: {
                if draft.ruleExplore == nil { draft.ruleExplore = LegadoExploreRule() }
                draft.ruleExplore?[keyPath: keyPath] = $0.isEmpty ? nil : $0
            }
        )
    }

    private func infoBinding(_ keyPath: WritableKeyPath<LegadoBookInfoRule, String?>) -> Binding<String> {
        Binding(
            get: { draft.ruleBookInfo?[keyPath: keyPath] ?? "" },
            set: {
                if draft.ruleBookInfo == nil { draft.ruleBookInfo = LegadoBookInfoRule() }
                draft.ruleBookInfo?[keyPath: keyPath] = $0.isEmpty ? nil : $0
            }
        )
    }

    private func tocBinding(_ keyPath: WritableKeyPath<LegadoTocRule, String?>) -> Binding<String> {
        Binding(
            get: { draft.ruleToc?[keyPath: keyPath] ?? "" },
            set: {
                if draft.ruleToc == nil { draft.ruleToc = LegadoTocRule() }
                draft.ruleToc?[keyPath: keyPath] = $0.isEmpty ? nil : $0
            }
        )
    }

    private func contentBinding(_ keyPath: WritableKeyPath<LegadoContentRule, String?>) -> Binding<String> {
        Binding(
            get: { draft.ruleContent?[keyPath: keyPath] ?? "" },
            set: {
                if draft.ruleContent == nil { draft.ruleContent = LegadoContentRule() }
                draft.ruleContent?[keyPath: keyPath] = $0.isEmpty ? nil : $0
            }
        )
    }

    private func syncDraftToJson() {
        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? enc.encode(draft), let str = String(data: data, encoding: .utf8) {
            rawJson = str
            jsonError = nil
        }
    }

    @discardableResult
    private func tryApplyJsonToDraft() -> Bool {
        guard let data = rawJson.data(using: .utf8),
              let decoded = try? JSONDecoder().decode(LegadoBookSource.self, from: data) else {
            jsonError = "JSON 格式有误，请检查括号与引号"
            return false
        }
        draft = decoded
        jsonError = nil
        return true
    }
}
