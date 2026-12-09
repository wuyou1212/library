import SwiftUI
import UniformTypeIdentifiers

/// 书源管理页面（状态全程持久保存在 ViewModel 中，点「网页」返回后 100% 回到原位置并自动复测）
struct SourceManagerView: View {
    @EnvironmentObject var vm: ArchiveViewModel

    @State private var activeTab = 0 // 0=已装书源, 1=主流精品源库（对齐 Android 版）
    @State private var importingSubId: String? = nil
    @State private var showImportUrlSheet = false
    @State private var showImportPasteSheet = false
    @State private var showFileImporter = false
    @State private var importUrlText = ""
    @State private var importJsonText = ""
    @State private var isImportingUrl = false
    @State private var editingSource: LegadoBookSource? = nil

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
                                    ? "可切换上方「主流精品源库」一键导入热门书源，或通过网络链接、剪贴板粘贴、本地 .json 文件导入。"
                                    : "可清除搜索关键词或切换媒介/分组/状态筛选。",
                                actionTitle: vm.bookSources.isEmpty ? "去精品源库一键订阅" : "重置筛选",
                                palette: palette
                            ) {
                                if vm.bookSources.isEmpty {
                                    activeTab = 1
                                } else {
                                    vm.sourceSearchQuery = ""
                                    vm.sourceMediaFilter = .all
                                    vm.sourceHealthFilter = .all
                                    vm.sourceGroupFilter = "全部分组"
                                }
                            }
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
            BookSourceEditorSheet(source: src, palette: palette) { saved in
                vm.saveEditedBookSource(saved, originalUrl: src.bookSourceUrl)
            }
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

    // MARK: - 主流精品源库（对齐 Android 版一键订阅）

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
                                        Text("一键订阅")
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
                                    vm.openWebAuth(title: sub.name, url: sub.url, retrySourceUrl: nil)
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
            HStack(spacing: 10) {
                Button("全选当前(\(filtered.count))") {
                    vm.selectedSourceUrls = Set(filtered.map(\.bookSourceUrl))
                }
                .font(.system(size: 12.5, weight: .medium))

                Button("反选") {
                    let all = Set(filtered.map(\.bookSourceUrl))
                    vm.selectedSourceUrls = all.subtracting(vm.selectedSourceUrls)
                }
                .font(.system(size: 12.5, weight: .medium))

                Spacer()

                Button(role: .destructive) {
                    vm.deleteBookSources(vm.selectedSourceUrls)
                    vm.isSourceBatchMode = false
                } label: {
                    Text("删除所选 (\(vm.selectedSourceUrls.count))")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundColor(palette.statusError)
                }
                .disabled(vm.selectedSourceUrls.isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 7)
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

            HStack(spacing: 12) {
                Text(health?.message ?? (src.enabled ? "已启用 · \(src.displayGroup)" : "已停用 · \(src.displayGroup)"))
                    .font(.system(size: 11.5))
                    .foregroundColor(statusTextColor(health?.state))
                    .lineLimit(1)

                Spacer()

                Button("测速") { vm.checkSingleSource(src) }
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .buttonStyle(.plain)

                Button("编辑") { editingSource = src }
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(palette.inkPrimary)
                    .buttonStyle(.plain)

                Button("网页") {
                    let target = (src.loginUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
                        ? src.loginUrl!
                        : src.bookSourceUrl
                    vm.openWebAuth(title: src.bookSourceName, url: target, retrySourceUrl: src.bookSourceUrl)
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

// MARK: - 可视化书源编辑器（表单 + 原始 JSON 双模式）

struct BookSourceEditorSheet: View {
    let source: LegadoBookSource
    let palette: ArchivePalette
    let onSave: (LegadoBookSource) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var editMode = 0 // 0=规则表单, 1=原始JSON
    @State private var draft: LegadoBookSource
    @State private var rawJson: String = ""
    @State private var jsonError: String? = nil

    init(source: LegadoBookSource, palette: ArchivePalette, onSave: @escaping (LegadoBookSource) -> Void) {
        self.source = source
        self.palette = palette
        self.onSave = onSave
        self._draft = State(initialValue: source)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("", selection: $editMode) {
                    Text("规则表单").tag(0)
                    Text("原始 JSON").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .onChange(of: editMode) { newMode in
                    if newMode == 1 {
                        syncDraftToJson()
                    } else {
                        tryApplyJsonToDraft()
                    }
                }

                if editMode == 0 {
                    Form {
                        Section("基本信息") {
                            TextField("书源名称", text: $draft.bookSourceName)
                            TextField("书源 URL", text: $draft.bookSourceUrl)
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                            TextField("书源分组", text: optionalBinding(\.bookSourceGroup))
                            Picker("媒介类型", selection: $draft.bookSourceType) {
                                Text("小说 (0)").tag(0)
                                Text("漫画 (2)").tag(2)
                            }
                            Toggle("启用书源", isOn: $draft.enabled)
                            Toggle("启用发现", isOn: $draft.enabledExplore)
                            TextField("登录验证 URL (loginUrl)", text: optionalBinding(\.loginUrl))
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                            TextField("请求头 JSON (header)", text: optionalBinding(\.header))
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                        }
                        Section("搜索与发现") {
                            TextField("搜索地址 (searchUrl)", text: optionalBinding(\.searchUrl))
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                            TextField("发现分类 (exploreUrl)", text: optionalBinding(\.exploreUrl), axis: .vertical)
                                .lineLimit(3...8)
                                .textInputAutocapitalization(.never)
                                .disableAutocorrection(true)
                        }
                        Section("注释说明") {
                            TextField("书源注释", text: optionalBinding(\.bookSourceComment), axis: .vertical)
                                .lineLimit(2...6)
                        }
                    }
                } else {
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
            }
            .navigationTitle("编辑书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("保存") {
                        if editMode == 1 {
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

    private func optionalBinding(_ keyPath: WritableKeyPath<LegadoBookSource, String?>) -> Binding<String> {
        Binding(
            get: { draft[keyPath: keyPath] ?? "" },
            set: { draft[keyPath: keyPath] = $0.isEmpty ? nil : $0 }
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
